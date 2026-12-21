import base64
import json
import re
from datetime import UTC, datetime
from hashlib import sha256
from typing import Any
from uuid import UUID, uuid4

from pydantic import ValidationError
from sqlalchemy import and_, delete, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import (
    CollectionEvent,
    KnowledgeSource,
    Message,
    MessageFingerprint,
    OutboxEvent,
    Source,
    SourcePermission,
    UserDevice,
)
from app.modules.ingestion.schemas import (
    BatchItemResult,
    BatchMessageItem,
    CollectionEventItem,
    MessageDeletionItemResult,
    MessageDeletionRequest,
    MessageDeletionResponse,
)

WHITESPACE_RE = re.compile(r"\s+")


def derive_normalized_text(raw_text: str, provided_normalized: str) -> str:
    base = provided_normalized.strip() if provided_normalized.strip() else raw_text
    return WHITESPACE_RE.sub(" ", base).strip()


def compute_minute_bucket_hash(
    source_id: UUID,
    sender_name: str,
    normalized_text: str,
    message_timestamp: datetime,
) -> str:
    ts = message_timestamp if message_timestamp.tzinfo else message_timestamp.replace(tzinfo=UTC)
    minute_epoch = int(ts.timestamp()) // 60
    sender_norm = WHITESPACE_RE.sub(" ", sender_name).strip().lower()
    text_norm = normalized_text.lower()
    raw = f"{source_id}|{sender_norm}|{text_norm}|{minute_epoch}"
    return sha256(raw.encode("utf-8")).hexdigest()


def _extract_uuid_or_none(raw_val: Any) -> UUID | None:
    if raw_val is None:
        return None
    try:
        return UUID(str(raw_val))
    except ValueError:
        return None


async def ingest_message_batch(
    session: AsyncSession,
    user_id: UUID,
    device: UserDevice,
    raw_items: list[dict[str, Any]],
) -> tuple[list[BatchItemResult], list[tuple[UUID, str]]]:
    results: list[BatchItemResult] = []
    outbox_refs: list[tuple[UUID, str]] = []

    parsed_items: list[tuple[int, BatchMessageItem | None, UUID | None]] = []
    client_source_ids: set[UUID] = set()
    client_message_ids: set[UUID] = set()

    for idx, raw in enumerate(raw_items):
        candidate_msg_id = _extract_uuid_or_none(raw.get("client_message_id"))
        try:
            validated = BatchMessageItem.model_validate(raw)
            parsed_items.append((idx, validated, validated.client_message_id))
            client_source_ids.add(validated.client_source_id)
            client_message_ids.add(validated.client_message_id)
        except ValidationError:
            parsed_items.append((idx, None, candidate_msg_id))

    sources_by_client_id: dict[UUID, Source] = {}
    perms_by_source_id: dict[UUID, SourcePermission] = {}
    if client_source_ids:
        src_rows = (
            await session.execute(
                select(Source).where(
                    Source.user_id == user_id,
                    Source.client_source_id.in_(client_source_ids),
                )
            )
        ).scalars().all()
        sources_by_client_id = {s.client_source_id: s for s in src_rows}

        if src_rows:
            perm_rows = (
                await session.execute(
                    select(SourcePermission).where(
                        SourcePermission.user_id == user_id,
                        SourcePermission.source_id.in_([s.id for s in src_rows]),
                    )
                )
            ).scalars().all()
            perms_by_source_id = {p.source_id: p for p in perm_rows}

    existing_by_client_msg_id: dict[UUID, UUID] = {}
    if client_message_ids:
        msg_rows = (
            await session.execute(
                select(Message.client_message_id, Message.id).where(
                    Message.user_id == user_id,
                    Message.client_message_id.in_(client_message_ids),
                )
            )
        ).all()
        existing_by_client_msg_id = {cm_id: msg_id for cm_id, msg_id in msg_rows}

    # Preload exact & cross-source minute-bucket hashes for referenced sources
    exact_fps_in_db: dict[tuple[UUID, str], UUID] = {}
    minute_fps_in_db: dict[tuple[UUID, str], list[tuple[str, UUID]]] = {}
    valid_source_ids = [s.id for s in sources_by_client_id.values() if s.deleted_at is None]

    if valid_source_ids:
        candidate_exact_fps: set[str] = set()
        candidate_minute_hashes: set[str] = set()
        for _, item, _ in parsed_items:
            if item is None:
                continue
            src = sources_by_client_id.get(item.client_source_id)
            if src is None or src.deleted_at is not None:
                continue
            norm_text = derive_normalized_text(item.message_text, item.normalized_text)
            candidate_exact_fps.add(item.client_fingerprint)
            if norm_text:
                candidate_minute_hashes.add(
                    compute_minute_bucket_hash(src.id, item.sender_name, norm_text, item.message_timestamp)
                )

        if candidate_exact_fps:
            fp_rows = (
                await session.execute(
                    select(MessageFingerprint).where(
                        MessageFingerprint.user_id == user_id,
                        MessageFingerprint.source_id.in_(valid_source_ids),
                        MessageFingerprint.fingerprint_type == "EXACT_CLIENT",
                        MessageFingerprint.fingerprint_hash.in_(candidate_exact_fps),
                    )
                )
            ).scalars().all()
            for fp in fp_rows:
                exact_fps_in_db[(fp.source_id, fp.fingerprint_hash)] = fp.message_id

        if candidate_minute_hashes:
            mb_rows = (
                await session.execute(
                    select(MessageFingerprint).where(
                        MessageFingerprint.user_id == user_id,
                        MessageFingerprint.source_id.in_(valid_source_ids),
                        MessageFingerprint.fingerprint_type == "MINUTE_BUCKET",
                        MessageFingerprint.fingerprint_hash.in_(candidate_minute_hashes),
                    )
                )
            ).scalars().all()
            for fp in mb_rows:
                minute_fps_in_db.setdefault((fp.source_id, fp.fingerprint_hash), []).append(
                    (fp.source_type, fp.message_id)
                )

    for _, item, raw_client_msg_id in parsed_items:
        if item is None:
            results.append(
                BatchItemResult(
                    client_message_id=raw_client_msg_id,
                    status="VALIDATION_ERROR",
                    error_code="INVALID_PAYLOAD",
                )
            )
            continue

        src = sources_by_client_id.get(item.client_source_id)
        if src is None:
            results.append(
                BatchItemResult(
                    client_message_id=item.client_message_id,
                    status="REJECTED_UNAUTHORIZED_SOURCE",
                    error_code="SOURCE_NOT_FOUND",
                )
            )
            continue

        if src.deleted_at is not None:
            results.append(
                BatchItemResult(
                    client_message_id=item.client_message_id,
                    status="REJECTED_SOURCE_DELETED",
                    error_code="SOURCE_DELETED",
                )
            )
            continue

        perm = perms_by_source_id.get(src.id)
        if perm is not None:
            if item.source_type == "NOTIFICATION" and not perm.notification_capture_allowed:
                results.append(
                    BatchItemResult(
                        client_message_id=item.client_message_id,
                        status="REJECTED_UNAUTHORIZED_SOURCE",
                        error_code="NOTIFICATION_CAPTURE_REVOKED",
                    )
                )
                continue
            if item.source_type in ("CHAT_EXPORT", "SHARED") and not perm.import_allowed:
                results.append(
                    BatchItemResult(
                        client_message_id=item.client_message_id,
                        status="REJECTED_UNAUTHORIZED_SOURCE",
                        error_code="IMPORT_REVOKED",
                    )
                )
                continue

        # 1. HTTP Retry Idempotency check
        existing_id = existing_by_client_msg_id.get(item.client_message_id)
        if existing_id is not None:
            results.append(
                BatchItemResult(
                    client_message_id=item.client_message_id,
                    status="DUPLICATE",
                    remote_id=existing_id,
                )
            )
            continue

        # 2. Exact client fingerprint check
        exact_match_id = exact_fps_in_db.get((src.id, item.client_fingerprint))
        if exact_match_id is not None:
            results.append(
                BatchItemResult(
                    client_message_id=item.client_message_id,
                    status="DUPLICATE",
                    remote_id=exact_match_id,
                )
            )
            continue

        # 3. Cross-source minute-bucket reconciliation (only across different source_types)
        norm_text = derive_normalized_text(item.message_text, item.normalized_text)
        minute_hash = compute_minute_bucket_hash(src.id, item.sender_name, norm_text, item.message_timestamp)
        cross_match_id: UUID | None = None
        if norm_text:
            for existing_src_type, msg_id in minute_fps_in_db.get((src.id, minute_hash), []):
                if existing_src_type != item.source_type:
                    cross_match_id = msg_id
                    break
        if cross_match_id is not None:
            results.append(
                BatchItemResult(
                    client_message_id=item.client_message_id,
                    status="DUPLICATE",
                    remote_id=cross_match_id,
                )
            )
            continue

        # 4. Atomic insert: Message + Fingerprints + Transactional OutboxEvent
        new_msg_id = uuid4()
        msg = Message(
            id=new_msg_id,
            user_id=user_id,
            source_id=src.id,
            device_id=device.id,
            client_message_id=item.client_message_id,
            sender_name=item.sender_name.strip(),
            message_text=item.message_text,
            normalized_text=norm_text,
            source_type=item.source_type,
            source_package=item.source_package,
            is_low_importance_channel=item.is_low_importance_channel,
            message_timestamp=item.message_timestamp,
            captured_at=item.captured_at,
            client_fingerprint=item.client_fingerprint,
            minute_bucket_hash=minute_hash,
            processing_status="PENDING",
        )
        session.add(msg)

        session.add(
            MessageFingerprint(
                user_id=user_id,
                source_id=src.id,
                message_id=new_msg_id,
                fingerprint_type="EXACT_CLIENT",
                fingerprint_hash=item.client_fingerprint,
                source_type=item.source_type,
            )
        )
        session.add(
            MessageFingerprint(
                user_id=user_id,
                source_id=src.id,
                message_id=new_msg_id,
                fingerprint_type="MINUTE_BUCKET",
                fingerprint_hash=minute_hash,
                source_type=item.source_type,
            )
        )

        outbox_id = uuid4()
        outbox = OutboxEvent(
            id=outbox_id,
            user_id=user_id,
            aggregate_type="message",
            aggregate_id=new_msg_id,
            event_type="MESSAGE_INGESTED",
            idempotency_key=f"msg_ingest:{new_msg_id}",
            payload={"message_id": str(new_msg_id), "source_id": str(src.id)},
            status="PENDING",
        )
        session.add(outbox)

        # Update intra-batch dedup maps
        existing_by_client_msg_id[item.client_message_id] = new_msg_id
        exact_fps_in_db[(src.id, item.client_fingerprint)] = new_msg_id
        minute_fps_in_db.setdefault((src.id, minute_hash), []).append((item.source_type, new_msg_id))
        outbox_refs.append((outbox_id, outbox.event_type))

        results.append(
            BatchItemResult(
                client_message_id=item.client_message_id,
                status="CREATED",
                remote_id=new_msg_id,
            )
        )

    await session.flush()
    return results, outbox_refs


async def process_message_deletions(
    session: AsyncSession,
    user_id: UUID,
    payload: MessageDeletionRequest,
) -> tuple[MessageDeletionResponse, list[tuple[UUID, str]]]:
    target_msg_ids: set[UUID] = set()
    item_results: list[MessageDeletionItemResult] = []
    outbox_refs: list[tuple[UUID, str]] = []

    if payload.message_ids:
        found = (
            await session.execute(
                select(Message.client_message_id, Message.id).where(
                    Message.user_id == user_id,
                    Message.client_message_id.in_(payload.message_ids),
                )
            )
        ).all()
        found_map = {cm_id: m_id for cm_id, m_id in found}
        for cm_id in payload.message_ids:
            m_id = found_map.get(cm_id)
            if m_id is not None:
                target_msg_ids.add(m_id)
                item_results.append(MessageDeletionItemResult(client_message_id=cm_id, status="DELETED"))
            else:
                item_results.append(MessageDeletionItemResult(client_message_id=cm_id, status="NOT_FOUND"))

    if payload.source_wipes:
        src_ids = list(
            (
                await session.execute(
                    select(Source.id).where(
                        Source.user_id == user_id,
                        Source.client_source_id.in_(payload.source_wipes),
                    )
                )
            ).scalars().all()
        )
        if src_ids:
            msg_ids = list(
                (
                    await session.execute(
                        select(Message.id).where(
                            Message.user_id == user_id,
                            Message.source_id.in_(src_ids),
                        )
                    )
                ).scalars().all()
            )
            target_msg_ids.update(msg_ids)

    if payload.wipe_all_before is not None:
        wipe_ts = (
            payload.wipe_all_before
            if payload.wipe_all_before.tzinfo is not None
            else payload.wipe_all_before.replace(tzinfo=UTC)
        )
        wipe_msg_ids = list(
            (
                await session.execute(
                    select(Message.id).where(
                        Message.user_id == user_id,
                        Message.captured_at <= wipe_ts,
                    )
                )
            ).scalars().all()
        )
        target_msg_ids.update(wipe_msg_ids)

    if target_msg_ids:
        affected_ki_ids = list(
            (
                await session.execute(
                    select(KnowledgeSource.knowledge_item_id)
                    .where(
                        KnowledgeSource.user_id == user_id,
                        KnowledgeSource.message_id.in_(target_msg_ids),
                    )
                    .distinct()
                )
            ).scalars().all()
        )

        await session.execute(
            delete(Message).where(Message.user_id == user_id, Message.id.in_(target_msg_ids))
        )

        if affected_ki_ids:
            ev_id = uuid4()
            ev = OutboxEvent(
                id=ev_id,
                user_id=user_id,
                aggregate_type="message_deletion",
                aggregate_id=ev_id,
                event_type="RECOMPUTE_PROVENANCE_AFTER_DELETE",
                idempotency_key=f"msg_del:{ev_id}",
                payload={"knowledge_item_ids": [str(k) for k in affected_ki_ids]},
                status="PENDING",
            )
            session.add(ev)
            outbox_refs.append((ev_id, ev.event_type))

        await session.flush()

    return (
        MessageDeletionResponse(
            results=item_results,
            deleted_count=len(target_msg_ids),
            provenance_recompute_queued=len(outbox_refs) > 0,
        ),
        outbox_refs,
    )


async def record_collection_events(
    session: AsyncSession,
    user_id: UUID,
    device: UserDevice,
    events: list[CollectionEventItem],
) -> int:
    client_src_ids = {ev.client_source_id for ev in events if ev.client_source_id is not None}
    src_map: dict[UUID, UUID] = {}
    if client_src_ids:
        rows = (
            await session.execute(
                select(Source.client_source_id, Source.id).where(
                    Source.user_id == user_id,
                    Source.client_source_id.in_(client_src_ids),
                )
            )
        ).all()
        src_map = {cs_id: s_id for cs_id, s_id in rows}

    for ev in events:
        session.add(
            CollectionEvent(
                user_id=user_id,
                device_id=device.id,
                source_id=src_map.get(ev.client_source_id) if ev.client_source_id else None,
                event_type=ev.event_type,
                details_code=ev.details_code,
                metadata_json=ev.metadata,
                occurred_at=ev.occurred_at,
            )
        )
    await session.flush()
    return len(events)


def _encode_cursor(captured_at: datetime, msg_id: UUID) -> str:
    payload = json.dumps({"ts": captured_at.isoformat(), "id": str(msg_id)})
    return base64.urlsafe_b64encode(payload.encode("utf-8")).decode("ascii")


def _decode_cursor(cursor: str) -> tuple[datetime, UUID] | None:
    try:
        raw = base64.urlsafe_b64decode(cursor.encode("ascii")).decode("utf-8")
        data = json.loads(raw)
        return datetime.fromisoformat(data["ts"]), UUID(data["id"])
    except Exception:
        return None


async def list_user_messages(
    session: AsyncSession,
    user_id: UUID,
    limit: int = 20,
    cursor: str | None = None,
) -> tuple[list[Message], str | None]:
    stmt = select(Message).where(Message.user_id == user_id, Message.deleted_at.is_(None))
    if cursor:
        decoded = _decode_cursor(cursor)
        if decoded is not None:
            c_ts, c_id = decoded
            stmt = stmt.where(
                or_(
                    Message.captured_at < c_ts,
                    and_(Message.captured_at == c_ts, Message.id < c_id),
                )
            )
    stmt = stmt.order_by(Message.captured_at.desc(), Message.id.desc()).limit(limit + 1)
    rows = list((await session.execute(stmt)).scalars().all())
    next_cursor = None
    if len(rows) > limit:
        rows = rows[:limit]
        last = rows[-1]
        next_cursor = _encode_cursor(last.captured_at, last.id)
    return rows, next_cursor

