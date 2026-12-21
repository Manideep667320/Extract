import re
from uuid import UUID, uuid4

from fastapi import HTTPException, status
from sqlalchemy import delete, func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import (
    AuditLog,
    CollectionEvent,
    ImportJob,
    KnowledgeSource,
    Message,
    OutboxEvent,
    Source,
    SourcePermission,
    utcnow,
)
from app.modules.sources.schemas import (
    SourceDeleteResponse,
    SourceResponse,
    SourceSyncItem,
)

BIDI_REGEX = re.compile(r"[\u200E\u200F\u202A-\u202E\u2066-\u2069]")


def normalize_source_name(name: str) -> str:
    cleaned = BIDI_REGEX.sub("", name).strip()
    return " ".join(cleaned.split()).lower()


def _to_response(src: Source, perm: SourcePermission | None) -> SourceResponse:
    return SourceResponse(
        remote_id=src.id,
        client_source_id=src.client_source_id,
        platform=src.platform,
        display_name=src.display_name,
        normalized_name=src.normalized_name,
        is_monitored=src.is_monitored,
        notification_capture_allowed=perm.notification_capture_allowed if perm else True,
        import_allowed=perm.import_allowed if perm else True,
        llm_processing_allowed=perm.llm_processing_allowed if perm else False,
        deleted_at=src.deleted_at,
        updated_at=src.updated_at,
    )


async def list_active_sources(session: AsyncSession, user_id: UUID) -> list[SourceResponse]:
    stmt = (
        select(Source, SourcePermission)
        .outerjoin(
            SourcePermission,
            (SourcePermission.source_id == Source.id) & (SourcePermission.user_id == user_id),
        )
        .where(Source.user_id == user_id, Source.deleted_at.is_(None))
        .order_by(Source.display_name.asc())
    )
    rows = (await session.execute(stmt)).all()
    return [_to_response(src, perm) for src, perm in rows]


async def _purge_source_messages_and_queue_provenance(
    session: AsyncSession,
    user_id: UUID,
    src: Source,
    outbox_refs: list[tuple[UUID, str]],
) -> int:
    affected_item_ids = list(
        (
            await session.execute(
                select(KnowledgeSource.knowledge_item_id)
                .where(KnowledgeSource.user_id == user_id, KnowledgeSource.source_id == src.id)
                .distinct()
            )
        ).scalars().all()
    )

    msg_count = (
        await session.execute(
            select(func.count()).select_from(Message).where(Message.user_id == user_id, Message.source_id == src.id)
        )
    ).scalar_one()

    await session.execute(
        delete(Message).where(Message.user_id == user_id, Message.source_id == src.id)
    )
    await session.execute(
        delete(ImportJob).where(ImportJob.user_id == user_id, ImportJob.source_id == src.id)
    )
    await session.execute(
        delete(CollectionEvent).where(CollectionEvent.user_id == user_id, CollectionEvent.source_id == src.id)
    )

    if affected_item_ids:
        ev_id = uuid4()
        ev = OutboxEvent(
            id=ev_id,
            user_id=user_id,
            aggregate_type="source_deletion",
            aggregate_id=src.id,
            event_type="RECOMPUTE_PROVENANCE_AFTER_DELETE",
            idempotency_key=f"src_del:{src.id}:{ev_id}",
            payload={"knowledge_item_ids": [str(k) for k in affected_item_ids]},
            status="PENDING",
        )
        session.add(ev)
        outbox_refs.append((ev_id, ev.event_type))

    return msg_count


async def sync_sources(
    session: AsyncSession,
    user_id: UUID,
    items: list[SourceSyncItem],
) -> tuple[list[SourceResponse], list[tuple[UUID, str]]]:
    responses: list[SourceResponse] = []
    outbox_refs: list[tuple[UUID, str]] = []
    now = utcnow()

    for item in items:
        norm_name = normalize_source_name(item.display_name)
        if not norm_name:
            raise HTTPException(
                status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                detail={"code": "INVALID_SOURCE_NAME", "message": "Source display_name cannot be blank."},
            )

        existing = (
            await session.execute(
                select(Source).where(
                    Source.user_id == user_id,
                    Source.client_source_id == item.client_source_id,
                )
            )
        ).scalar_one_or_none()

        # If not matched by client_source_id and not a deletion, check active normalized_name
        if existing is None and item.deleted_at is None:
            existing = (
                await session.execute(
                    select(Source).where(
                        Source.user_id == user_id,
                        Source.normalized_name == norm_name,
                        Source.deleted_at.is_(None),
                    )
                )
            ).scalar_one_or_none()

        if existing is None:
            src = Source(
                user_id=user_id,
                client_source_id=item.client_source_id,
                platform=item.platform,
                display_name=item.display_name.strip(),
                normalized_name=norm_name,
                is_monitored=False if item.deleted_at else item.is_monitored,
                deleted_at=item.deleted_at,
                updated_at=now,
            )
            session.add(src)
            await session.flush()

            perm = SourcePermission(
                user_id=user_id,
                source_id=src.id,
                notification_capture_allowed=item.notification_capture_allowed,
                import_allowed=item.import_allowed,
                llm_processing_allowed=item.llm_processing_allowed,
                consent_version=item.consent_version,
                granted_at=now,
                revoked_at=now if item.deleted_at else None,
            )
            session.add(perm)
            await session.flush()
            responses.append(_to_response(src, perm))
            continue

        perm = (
            await session.execute(
                select(SourcePermission).where(
                    SourcePermission.user_id == user_id,
                    SourcePermission.source_id == existing.id,
                )
            )
        ).scalar_one_or_none()

        # Deletion dominates updates (conflict invariant)
        if existing.deleted_at is not None:
            responses.append(_to_response(existing, perm))
            continue

        if item.deleted_at is not None:
            existing.deleted_at = item.deleted_at
            existing.is_monitored = False
            existing.updated_at = now
            if perm is not None:
                perm.revoked_at = now
                perm.notification_capture_allowed = False
                perm.import_allowed = False
                perm.llm_processing_allowed = False
            await _purge_source_messages_and_queue_provenance(session, user_id, existing, outbox_refs)
            session.add(
                AuditLog(
                    user_id=user_id,
                    actor_type="USER",
                    action="SOURCE_DELETED",
                    resource_type="sources",
                    resource_id=str(existing.id),
                    metadata_json={"via": "sync"},
                )
            )
            await session.flush()
            responses.append(_to_response(existing, perm))
            continue

        # Normal update (check if norm_name collides with another active source before renaming)
        if existing.normalized_name != norm_name:
            collision = (
                await session.execute(
                    select(Source).where(
                        Source.user_id == user_id,
                        Source.normalized_name == norm_name,
                        Source.deleted_at.is_(None),
                        Source.id != existing.id,
                    )
                )
            ).scalar_one_or_none()
            if collision is None:
                existing.normalized_name = norm_name
                existing.display_name = item.display_name.strip()
        else:
            existing.display_name = item.display_name.strip()

        existing.platform = item.platform
        existing.is_monitored = item.is_monitored
        existing.updated_at = now

        if perm is None:
            perm = SourcePermission(
                user_id=user_id,
                source_id=existing.id,
                notification_capture_allowed=item.notification_capture_allowed,
                import_allowed=item.import_allowed,
                llm_processing_allowed=item.llm_processing_allowed,
                consent_version=item.consent_version,
                granted_at=now,
            )
            session.add(perm)
        else:
            perm.notification_capture_allowed = item.notification_capture_allowed
            perm.import_allowed = item.import_allowed
            perm.llm_processing_allowed = item.llm_processing_allowed
            perm.consent_version = item.consent_version

        await session.flush()
        responses.append(_to_response(existing, perm))

    return responses, outbox_refs


async def delete_source(
    session: AsyncSession,
    user_id: UUID,
    client_source_id: UUID,
) -> tuple[SourceDeleteResponse, list[tuple[UUID, str]]]:
    src = (
        await session.execute(
            select(Source).where(
                Source.user_id == user_id,
                Source.client_source_id == client_source_id,
            )
        )
    ).scalar_one_or_none()
    if src is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail={"code": "SOURCE_NOT_FOUND", "message": "Source not found."},
        )

    outbox_refs: list[tuple[UUID, str]] = []
    now = utcnow()
    deleted_msgs = 0

    if src.deleted_at is None:
        src.deleted_at = now
        src.is_monitored = False
        src.updated_at = now
        perm = (
            await session.execute(
                select(SourcePermission).where(
                    SourcePermission.user_id == user_id,
                    SourcePermission.source_id == src.id,
                )
            )
        ).scalar_one_or_none()
        if perm is not None:
            perm.revoked_at = now
            perm.notification_capture_allowed = False
            perm.import_allowed = False
            perm.llm_processing_allowed = False

        deleted_msgs = await _purge_source_messages_and_queue_provenance(session, user_id, src, outbox_refs)
        session.add(
            AuditLog(
                user_id=user_id,
                actor_type="USER",
                action="SOURCE_DELETED",
                resource_type="sources",
                resource_id=str(src.id),
                metadata_json={"deleted_messages": deleted_msgs},
            )
        )
        await session.flush()

    return (
        SourceDeleteResponse(
            client_source_id=client_source_id,
            status="DELETED",
            deleted_messages=deleted_msgs,
            provenance_recompute_queued=len(outbox_refs) > 0,
        ),
        outbox_refs,
    )
