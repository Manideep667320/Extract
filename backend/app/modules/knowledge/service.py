from __future__ import annotations

import base64
import json
from collections import defaultdict
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import UUID

from fastapi import HTTPException, status
from sqlalchemy import and_, delete, or_, select, text, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import (
    KnowledgeItem,
    KnowledgeSource,
    Message,
    Notification,
    SavedItem,
    Source,
    UserFeedback,
    utcnow,
)
from app.intelligence.normalizer import ensure_utc
from app.modules.knowledge.schemas import (
    FeedbackEntryResponse,
    FeedbackRequest,
    KnowledgeDetailResponse,
    KnowledgeSummaryResponse,
    MatchingMessageSnippetResponse,
    ProvenanceReferenceResponse,
    SavedItemResponse,
    SaveItemRequest,
)


def encode_cursor(ts: datetime, item_id: UUID) -> str:
    payload = json.dumps({"ts": ensure_utc(ts).isoformat(), "id": str(item_id)})
    return base64.urlsafe_b64encode(payload.encode("utf-8")).decode("ascii")


def decode_cursor(cursor: str) -> tuple[datetime, UUID] | None:
    try:
        raw = base64.urlsafe_b64decode(cursor.encode("ascii")).decode("utf-8")
        data = json.loads(raw)
        return ensure_utc(datetime.fromisoformat(data["ts"])), UUID(data["id"])
    except Exception:
        return None


async def _load_provenance_and_saved_maps(
    session: AsyncSession,
    user_id: UUID,
    item_ids: list[UUID],
) -> tuple[dict[UUID, tuple[int, list[str]]], dict[UUID, SavedItem]]:
    if not item_ids:
        return {}, {}

    src_rows = (
        await session.execute(
            select(KnowledgeSource.knowledge_item_id, Source.display_name)
            .join(
                Source,
                and_(
                    Source.id == KnowledgeSource.source_id,
                    Source.user_id == KnowledgeSource.user_id,
                ),
            )
            .where(
                KnowledgeSource.user_id == user_id,
                KnowledgeSource.knowledge_item_id.in_(item_ids),
            )
            .order_by(KnowledgeSource.created_at.asc())
        )
    ).all()

    names_by_item: dict[UUID, list[str]] = defaultdict(list)
    counts_by_item: dict[UUID, int] = defaultdict(int)
    for ki_id, src_name in src_rows:
        counts_by_item[ki_id] += 1
        if src_name not in names_by_item[ki_id]:
            names_by_item[ki_id].append(src_name)

    saved_rows = (
        await session.execute(
            select(SavedItem).where(
                SavedItem.user_id == user_id,
                SavedItem.knowledge_item_id.in_(item_ids),
            )
        )
    ).scalars().all()
    saved_by_item = {s.knowledge_item_id: s for s in saved_rows}
    return {ki: (counts_by_item[ki], names_by_item[ki]) for ki in item_ids}, saved_by_item  # type: ignore[return-value]


def _to_summary(
    ki: KnowledgeItem,
    prov_info: tuple[int, list[str]],
    saved: SavedItem | None,
) -> KnowledgeSummaryResponse:
    src_count, src_names = prov_info
    return KnowledgeSummaryResponse(
        id=ki.id,
        category=ki.category,
        subcategory=ki.subcategory,
        title=ki.title,
        summary=ki.summary,
        organization=ki.organization,
        location=ki.location,
        deadline_at=ki.deadline_at,
        url=ki.url,
        status=ki.status,
        validation_quality=ki.validation_quality,
        category_attributes=dict(ki.category_attributes or {}),
        unknown_fields=list(ki.unknown_fields or []),
        extraction_version=ki.extraction_version,
        source_count=src_count,
        source_names=src_names,
        is_saved=saved is not None,
        saved_notes=saved.notes if saved else None,
        reminder_at=saved.reminder_at if saved else None,
        created_at=ki.created_at,
        updated_at=ki.updated_at,
    )


async def _resolve_source_filter_ids(session: AsyncSession, user_id: UUID, source_ref: UUID) -> list[UUID]:
    rows = list(
        (
            await session.execute(
                select(Source.id).where(
                    Source.user_id == user_id,
                    or_(Source.id == source_ref, Source.client_source_id == source_ref),
                )
            )
        ).scalars().all()
    )
    return rows


async def list_knowledge_feed(
    session: AsyncSession,
    user_id: UUID,
    *,
    limit: int = 20,
    cursor: str | None = None,
    category: str | None = None,
    status_filter: str | None = "ACTIVE",
    source_id: UUID | None = None,
    deadline_within_days: int | None = None,
) -> tuple[list[KnowledgeSummaryResponse], str | None]:
    stmt = select(KnowledgeItem).where(KnowledgeItem.user_id == user_id)

    if category and category != "ALL":
        stmt = stmt.where(KnowledgeItem.category == category)

    if status_filter and status_filter != "ALL":
        stmt = stmt.where(KnowledgeItem.status == status_filter)

    if source_id is not None:
        matched_src_ids = await _resolve_source_filter_ids(session, user_id, source_id)
        if not matched_src_ids:
            return [], None
        stmt = stmt.where(
            KnowledgeItem.id.in_(
                select(KnowledgeSource.knowledge_item_id).where(
                    KnowledgeSource.user_id == user_id,
                    KnowledgeSource.source_id.in_(matched_src_ids),
                )
            )
        )

    if deadline_within_days is not None:
        now = datetime.now(UTC)
        upper = now + timedelta(days=deadline_within_days)
        stmt = stmt.where(
            KnowledgeItem.deadline_at.is_not(None),
            KnowledgeItem.deadline_at >= now,
            KnowledgeItem.deadline_at <= upper,
        )

    if cursor:
        decoded = decode_cursor(cursor)
        if decoded is not None:
            c_ts, c_id = decoded
            stmt = stmt.where(
                or_(
                    KnowledgeItem.updated_at < c_ts,
                    and_(KnowledgeItem.updated_at == c_ts, KnowledgeItem.id < c_id),
                )
            )

    stmt = stmt.order_by(KnowledgeItem.updated_at.desc(), KnowledgeItem.id.desc()).limit(limit + 1)
    rows = list((await session.execute(stmt)).scalars().all())
    next_cursor = None
    if len(rows) > limit:
        rows = rows[:limit]
        last = rows[-1]
        next_cursor = encode_cursor(last.updated_at, last.id)

    prov_map, saved_map = await _load_provenance_and_saved_maps(session, user_id, [r.id for r in rows])
    items = [_to_summary(r, prov_map.get(r.id, (0, [])), saved_map.get(r.id)) for r in rows]
    return items, next_cursor


async def search_knowledge(
    session: AsyncSession,
    user_id: UUID,
    *,
    q: str | None = None,
    category: str | None = None,
    status_filter: str | None = None,
    source_id: UUID | None = None,
    deadline_within_days: int | None = None,
    include_messages: bool = False,
    limit: int = 20,
    cursor: str | None = None,
) -> tuple[list[KnowledgeSummaryResponse], list[MatchingMessageSnippetResponse], str | None]:
    stmt = select(KnowledgeItem).where(KnowledgeItem.user_id == user_id)

    if category and category != "ALL":
        stmt = stmt.where(KnowledgeItem.category == category)
    if status_filter and status_filter != "ALL":
        stmt = stmt.where(KnowledgeItem.status == status_filter)
    if source_id is not None:
        matched_src_ids = await _resolve_source_filter_ids(session, user_id, source_id)
        if not matched_src_ids:
            return [], [], None
        stmt = stmt.where(
            KnowledgeItem.id.in_(
                select(KnowledgeSource.knowledge_item_id).where(
                    KnowledgeSource.user_id == user_id,
                    KnowledgeSource.source_id.in_(matched_src_ids),
                )
            )
        )
    if deadline_within_days is not None:
        now = datetime.now(UTC)
        upper = now + timedelta(days=deadline_within_days)
        stmt = stmt.where(
            KnowledgeItem.deadline_at.is_not(None),
            KnowledgeItem.deadline_at >= now,
            KnowledgeItem.deadline_at <= upper,
        )

    cleaned_q = (q or "").strip()
    bind = session.get_bind()
    is_postgres = bind is not None and bind.dialect.name == "postgresql"

    if cleaned_q:
        tokens = [t for t in cleaned_q.split() if t]
        if is_postgres:
            token_clauses = [
                or_(
                    KnowledgeItem.title.ilike(f"%{token}%"),
                    KnowledgeItem.summary.ilike(f"%{token}%"),
                    KnowledgeItem.organization.ilike(f"%{token}%"),
                    KnowledgeItem.location.ilike(f"%{token}%"),
                    KnowledgeItem.category.ilike(f"%{token}%"),
                    KnowledgeItem.subcategory.ilike(f"%{token}%"),
                )
                for token in tokens
            ]
            stmt = stmt.where(
                or_(
                    text("knowledge_items.search_tsv @@ plainto_tsquery('english', :fts_q)"),
                    and_(*token_clauses),
                )
            ).params(fts_q=cleaned_q)
        else:
            for token in tokens:
                like_pat = f"%{token}%"
                stmt = stmt.where(
                    or_(
                        KnowledgeItem.title.ilike(like_pat),
                        KnowledgeItem.summary.ilike(like_pat),
                        KnowledgeItem.organization.ilike(like_pat),
                        KnowledgeItem.location.ilike(like_pat),
                        KnowledgeItem.category.ilike(like_pat),
                        KnowledgeItem.subcategory.ilike(like_pat),
                    )
                )

    if cursor:
        decoded = decode_cursor(cursor)
        if decoded is not None:
            c_ts, c_id = decoded
            stmt = stmt.where(
                or_(
                    KnowledgeItem.updated_at < c_ts,
                    and_(KnowledgeItem.updated_at == c_ts, KnowledgeItem.id < c_id),
                )
            )

    stmt = stmt.order_by(KnowledgeItem.updated_at.desc(), KnowledgeItem.id.desc()).limit(limit + 1)
    rows = list((await session.execute(stmt)).scalars().all())
    next_cursor = None
    if len(rows) > limit:
        rows = rows[:limit]
        last = rows[-1]
        next_cursor = encode_cursor(last.updated_at, last.id)

    prov_map, saved_map = await _load_provenance_and_saved_maps(session, user_id, [r.id for r in rows])
    items = [_to_summary(r, prov_map.get(r.id, (0, [])), saved_map.get(r.id)) for r in rows]

    matching_messages: list[MatchingMessageSnippetResponse] = []
    if include_messages and cleaned_q:
        msg_stmt = (
            select(Message, Source.display_name)
            .join(
                Source,
                and_(Source.id == Message.source_id, Source.user_id == Message.user_id),
            )
            .where(
                Message.user_id == user_id,
                Message.deleted_at.is_(None),
            )
        )
        for token in [t for t in cleaned_q.split() if t]:
            pat = f"%{token}%"
            msg_stmt = msg_stmt.where(
                or_(Message.message_text.ilike(pat), Message.sender_name.ilike(pat))
            )
        msg_stmt = msg_stmt.order_by(Message.message_timestamp.desc()).limit(10)
        msg_rows = (await session.execute(msg_stmt)).all()
        matching_messages = [
            MatchingMessageSnippetResponse(
                message_id=m.id,
                source_id=m.source_id,
                source_name=src_name,
                sender_name=m.sender_name,
                message_text=m.message_text[:300],
                message_timestamp=m.message_timestamp,
            )
            for m, src_name in msg_rows
        ]

    return items, matching_messages, next_cursor


async def get_knowledge_detail(
    session: AsyncSession,
    user_id: UUID,
    knowledge_item_id: UUID,
) -> KnowledgeDetailResponse:
    ki = (
        await session.execute(
            select(KnowledgeItem).where(
                KnowledgeItem.id == knowledge_item_id,
                KnowledgeItem.user_id == user_id,
            )
        )
    ).scalar_one_or_none()
    if ki is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail={"code": "KNOWLEDGE_NOT_FOUND", "message": "Knowledge item not found."},
        )

    prov_rows = (
        await session.execute(
            select(KnowledgeSource, Message, Source.display_name)
            .join(
                Message,
                and_(Message.id == KnowledgeSource.message_id, Message.user_id == KnowledgeSource.user_id),
            )
            .join(
                Source,
                and_(Source.id == KnowledgeSource.source_id, Source.user_id == KnowledgeSource.user_id),
            )
            .where(
                KnowledgeSource.user_id == user_id,
                KnowledgeSource.knowledge_item_id == ki.id,
                Message.deleted_at.is_(None),
            )
            .order_by(Message.message_timestamp.asc())
        )
    ).all()

    sources_out = [
        ProvenanceReferenceResponse(
            message_id=m.id,
            source_id=m.source_id,
            source_name=src_name,
            sender_name=m.sender_name,
            message_text=m.message_text,
            source_type=m.source_type,
            contribution_type=ks.contribution_type,
            message_timestamp=m.message_timestamp,
        )
        for ks, m, src_name in prov_rows
    ]

    saved = (
        await session.execute(
            select(SavedItem).where(
                SavedItem.user_id == user_id,
                SavedItem.knowledge_item_id == ki.id,
            )
        )
    ).scalar_one_or_none()

    fb_rows = (
        await session.execute(
            select(UserFeedback)
            .where(
                UserFeedback.user_id == user_id,
                UserFeedback.knowledge_item_id == ki.id,
            )
            .order_by(UserFeedback.created_at.desc())
        )
    ).scalars().all()

    src_names = list(dict.fromkeys(s.source_name for s in sources_out))
    return KnowledgeDetailResponse(
        id=ki.id,
        category=ki.category,
        subcategory=ki.subcategory,
        title=ki.title,
        summary=ki.summary,
        organization=ki.organization,
        location=ki.location,
        deadline_at=ki.deadline_at,
        url=ki.url,
        status=ki.status,
        validation_quality=ki.validation_quality,
        category_attributes=dict(ki.category_attributes or {}),
        unknown_fields=list(ki.unknown_fields or []),
        extraction_version=ki.extraction_version,
        source_count=len(sources_out),
        source_names=src_names,
        is_saved=saved is not None,
        saved_notes=saved.notes if saved else None,
        reminder_at=saved.reminder_at if saved else None,
        created_at=ki.created_at,
        updated_at=ki.updated_at,
        llm_provider=ki.llm_provider,
        llm_model=ki.llm_model,
        schema_version=ki.schema_version,
        prompt_version=ki.prompt_version,
        update_history=list(ki.update_history or []),
        sources=sources_out,
        user_feedback=[
            FeedbackEntryResponse(
                id=fb.id,
                feedback_type=fb.feedback_type,
                details=dict(fb.details or {}),
                created_at=fb.created_at,
            )
            for fb in fb_rows
        ],
    )


async def list_saved_items(
    session: AsyncSession,
    user_id: UUID,
    *,
    limit: int = 20,
    cursor: str | None = None,
) -> tuple[list[SavedItemResponse], str | None]:
    stmt = (
        select(SavedItem, KnowledgeItem)
        .join(
            KnowledgeItem,
            and_(
                KnowledgeItem.id == SavedItem.knowledge_item_id,
                KnowledgeItem.user_id == SavedItem.user_id,
            ),
        )
        .where(SavedItem.user_id == user_id)
    )
    if cursor:
        decoded = decode_cursor(cursor)
        if decoded is not None:
            c_ts, c_id = decoded
            stmt = stmt.where(
                or_(
                    SavedItem.created_at < c_ts,
                    and_(SavedItem.created_at == c_ts, SavedItem.knowledge_item_id < c_id),
                )
            )
    stmt = stmt.order_by(SavedItem.created_at.desc(), SavedItem.knowledge_item_id.desc()).limit(limit + 1)
    rows = (await session.execute(stmt)).all()
    next_cursor = None
    if len(rows) > limit:
        rows = rows[:limit]
        last_saved, _ = rows[-1]
        next_cursor = encode_cursor(last_saved.created_at, last_saved.knowledge_item_id)

    ki_ids = [ki.id for _, ki in rows]
    prov_map, _ = await _load_provenance_and_saved_maps(session, user_id, ki_ids)

    items = [
        SavedItemResponse(
            knowledge_item_id=saved.knowledge_item_id,
            notes=saved.notes,
            reminder_at=saved.reminder_at,
            saved_at=saved.created_at,
            item=_to_summary(ki, prov_map.get(ki.id, (0, [])), saved),
        )
        for saved, ki in rows
    ]
    return items, next_cursor


async def upsert_saved_item(
    session: AsyncSession,
    user_id: UUID,
    knowledge_item_id: UUID,
    payload: SaveItemRequest,
) -> SavedItemResponse:
    ki = (
        await session.execute(
            select(KnowledgeItem).where(
                KnowledgeItem.id == knowledge_item_id,
                KnowledgeItem.user_id == user_id,
            )
        )
    ).scalar_one_or_none()
    if ki is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail={"code": "KNOWLEDGE_NOT_FOUND", "message": "Knowledge item not found."},
        )

    existing = (
        await session.execute(
            select(SavedItem).where(
                SavedItem.user_id == user_id,
                SavedItem.knowledge_item_id == ki.id,
            )
        )
    ).scalar_one_or_none()

    if existing is None:
        existing = SavedItem(
            user_id=user_id,
            knowledge_item_id=ki.id,
            notes=payload.notes,
            reminder_at=payload.reminder_at,
        )
        session.add(existing)
    else:
        existing.notes = payload.notes
        existing.reminder_at = payload.reminder_at

    await session.execute(
        delete(Notification).where(
            Notification.user_id == user_id,
            Notification.knowledge_item_id == ki.id,
            Notification.notification_type == "DEADLINE_REMINDER",
            Notification.delivery_status == "PENDING",
        )
    )
    if payload.reminder_at is not None:
        session.add(
            Notification(
                user_id=user_id,
                knowledge_item_id=ki.id,
                notification_type="DEADLINE_REMINDER",
                title=f"Deadline reminder: {ki.title[:200]}",
                body=ki.summary[:400],
                scheduled_for=ensure_utc(payload.reminder_at),
                delivery_status="PENDING",
            )
        )

    await session.flush()
    prov_map, _ = await _load_provenance_and_saved_maps(session, user_id, [ki.id])
    return SavedItemResponse(
        knowledge_item_id=existing.knowledge_item_id,
        notes=existing.notes,
        reminder_at=existing.reminder_at,
        saved_at=existing.created_at,
        item=_to_summary(ki, prov_map.get(ki.id, (0, [])), existing),
    )


async def remove_saved_item(
    session: AsyncSession,
    user_id: UUID,
    knowledge_item_id: UUID,
) -> dict[str, Any]:
    await session.execute(
        delete(Notification).where(
            Notification.user_id == user_id,
            Notification.knowledge_item_id == knowledge_item_id,
            Notification.notification_type == "DEADLINE_REMINDER",
            Notification.delivery_status == "PENDING",
        )
    )
    res = await session.execute(
        delete(SavedItem).where(
            SavedItem.user_id == user_id,
            SavedItem.knowledge_item_id == knowledge_item_id,
        )
    )
    await session.flush()
    return {"knowledge_item_id": str(knowledge_item_id), "removed": (res.rowcount or 0) > 0}


async def submit_feedback(
    session: AsyncSession,
    user_id: UUID,
    knowledge_item_id: UUID,
    payload: FeedbackRequest,
) -> FeedbackEntryResponse:
    ki = (
        await session.execute(
            select(KnowledgeItem).where(
                KnowledgeItem.id == knowledge_item_id,
                KnowledgeItem.user_id == user_id,
            )
        )
    ).scalar_one_or_none()
    if ki is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail={"code": "KNOWLEDGE_NOT_FOUND", "message": "Knowledge item not found."},
        )

    fb = UserFeedback(
        user_id=user_id,
        knowledge_item_id=ki.id,
        feedback_type=payload.feedback_type,
        details=payload.details,
    )
    session.add(fb)

    if payload.feedback_type == "EXPIRED" and ki.status != "EXPIRED":
        now = utcnow()
        old_status = ki.status
        ki.status = "EXPIRED"
        ki.updated_at = now
        history = list(ki.update_history or [])
        history.append(
            {
                "changed_at": now.isoformat(),
                "field": "status",
                "old_value": old_status,
                "new_value": "EXPIRED",
                "actor": "USER_FEEDBACK",
            }
        )
        ki.update_history = history

    await session.flush()
    return FeedbackEntryResponse(
        id=fb.id,
        feedback_type=fb.feedback_type,
        details=dict(fb.details or {}),
        created_at=fb.created_at,
    )


async def expire_overdue_knowledge_items(
    session: AsyncSession,
    user_id: UUID | None = None,
    reference_now: datetime | None = None,
) -> int:
    """
    Transitions ACTIVE deadline-bound knowledge items past deadline_at to EXPIRED,
    preserving LEARNING_RESOURCE and TECH_KNOWLEDGE without expiry (TDD Section 9).
    """
    now = ensure_utc(reference_now) or datetime.now(UTC)
    stmt = (
        update(KnowledgeItem)
        .where(
            KnowledgeItem.status == "ACTIVE",
            KnowledgeItem.deadline_at.is_not(None),
            KnowledgeItem.deadline_at < now,
            KnowledgeItem.category.notin_(["LEARNING_RESOURCE", "TECH_KNOWLEDGE"]),
        )
        .values(status="EXPIRED", updated_at=now)
    )
    if user_id is not None:
        stmt = stmt.where(KnowledgeItem.user_id == user_id)
    res = await session.execute(stmt)
    return int(res.rowcount or 0)
