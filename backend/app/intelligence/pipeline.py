from __future__ import annotations

import logging
from datetime import UTC, datetime
from typing import Any
from uuid import UUID, uuid4

from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.db.models import KnowledgeItem, KnowledgeSource, Message, SourcePermission, User
from app.intelligence.candidate_detector import detect_candidate
from app.intelligence.context_grouper import CLARIFICATION_CUE_RE, build_context_bundle
from app.intelligence.deterministic_extractor import (
    extract_deterministic,
    merge_llm_payload_with_draft,
)
from app.intelligence.llm.base import LLMExtractionResult, LLMProvider, TokenBudgetTracker
from app.intelligence.llm.factory import get_llm_provider
from app.intelligence.normalizer import clean_text, ensure_utc, scrub_pii_for_llm
from app.intelligence.schemas import (
    PROMPT_VERSION,
    SCHEMA_VERSION,
    ContextBundle,
    ValidatedKnowledge,
    get_json_schema_for_category,
)
from app.intelligence.validator import validate_knowledge

logger = logging.getLogger(__name__)


class PipelineOutcome(BaseModel):
    status: str  # PROCESSED | STORED_NON_CANDIDATE | SKIPPED
    message_id: UUID
    knowledge_item_id: UUID | None = None
    canonical_hash: str | None = None
    validation_quality: str | None = None
    used_llm: bool = False
    llm_tokens_used: int = 0
    llm_cost_usd: float = 0.0
    action: str | None = None  # CREATED | UPDATED | MERGED


def _serialize_diff_val(val: Any) -> Any:
    if isinstance(val, datetime):
        return ensure_utc(val).isoformat()
    return val


async def extract_and_validate_bundle(
    bundle: ContextBundle,
    *,
    llm_allowed: bool = False,
    llm_provider: LLMProvider | None = None,
    budget_tracker: TokenBudgetTracker | None = None,
    daily_budget: int = 50_000,
    timeout_seconds: float = 30.0,
    reference_now: datetime | None = None,
    enable_llm: bool = True,
) -> tuple[ValidatedKnowledge, LLMExtractionResult | None]:
    """
    Shared Stage 4 + Stage 5 core used identically by the live worker pipeline
    and the offline evaluation / ablation harness.
    """
    draft = extract_deterministic(bundle)
    llm_result: LLMExtractionResult | None = None

    should_try_llm = (
        enable_llm
        and llm_allowed
        and llm_provider is not None
        and draft.needs_llm_enrichment
    )
    if should_try_llm and budget_tracker is not None:
        has_budget = await budget_tracker.has_remaining_budget(bundle.user_id, daily_budget)
        if not has_budget:
            should_try_llm = False

    if should_try_llm and llm_provider is not None:
        redacted_msgs = scrub_pii_for_llm(bundle.messages)
        schema = get_json_schema_for_category(draft.category)
        llm_result = await llm_provider.extract(
            messages=[m.model_dump() for m in redacted_msgs],
            schema=schema,
            prompt_version=PROMPT_VERSION,
            timeout_seconds=timeout_seconds,
            category_hint=draft.category,
        )
        total_toks = llm_result.input_tokens + llm_result.output_tokens
        if budget_tracker is not None and total_toks > 0:
            await budget_tracker.record_usage(bundle.user_id, total_toks)

        if llm_result.schema_valid and llm_result.parsed_payload is not None:
            draft = merge_llm_payload_with_draft(
                draft=draft,
                payload=llm_result.parsed_payload,
                provider_name=llm_result.provider,
                model_id=llm_result.model_id,
                prompt_version=PROMPT_VERSION,
            )

    validated = validate_knowledge(draft, bundle, reference_now=reference_now)
    return validated, llm_result


class IntelligencePipeline:
    """Six-stage intelligence orchestration executing within a tenant-scoped DB session."""

    def __init__(
        self,
        settings: Settings | None = None,
        llm_provider: LLMProvider | None = None,
        budget_tracker: TokenBudgetTracker | None = None,
        reference_now: datetime | None = None,
    ) -> None:
        self.settings = settings or get_settings()
        self.llm_provider = llm_provider if llm_provider is not None else get_llm_provider(self.settings)
        self.budget_tracker = budget_tracker or TokenBudgetTracker(self.settings.redis_url)
        self.reference_now = reference_now

    async def process_message(
        self,
        session: AsyncSession,
        user_id: UUID,
        message: Message,
    ) -> PipelineOutcome:
        if message.deleted_at is not None:
            return PipelineOutcome(status="SKIPPED", message_id=message.id)

        # Stage 1 & 2: Deterministic candidate detection
        candidate = detect_candidate(
            message_text=message.message_text,
            message_timestamp=ensure_utc(message.message_timestamp),
            normalized_text=message.normalized_text,
        )
        message.candidate_reasons = candidate.candidate_reasons

        # Short conversational follow-ups / clarifications may lack standalone signals unless grouped with a recent anchor
        may_be_followup = candidate.is_followup_fragment or (
            len(clean_text(message.message_text)) <= 160
            and bool(CLARIFICATION_CUE_RE.search(message.message_text))
        )
        if not candidate.is_candidate and not may_be_followup:
            message.processing_status = "STORED_NON_CANDIDATE"
            await session.flush()
            return PipelineOutcome(status="STORED_NON_CANDIDATE", message_id=message.id)

        # Stage 3: Evidence-based context grouping
        bundle = await build_context_bundle(session, user_id, message)
        if not candidate.is_candidate and len(bundle.messages) == 1 and bundle.existing_knowledge_item_id is None:
            message.processing_status = "STORED_NON_CANDIDATE"
            await session.flush()
            return PipelineOutcome(status="STORED_NON_CANDIDATE", message_id=message.id)

        # Re-check permissions & user LLM quota
        perm = (
            await session.execute(
                select(SourcePermission).where(
                    SourcePermission.user_id == user_id,
                    SourcePermission.source_id == message.source_id,
                )
            )
        ).scalar_one_or_none()
        user_row = (
            await session.execute(select(User).where(User.id == user_id))
        ).scalar_one_or_none()

        llm_allowed = bool(perm.llm_processing_allowed) if perm is not None else False
        daily_budget = user_row.daily_llm_token_budget if user_row is not None else 50_000

        # Skip redundant inference if an existing item already covers these exact messages at current schema
        if bundle.existing_knowledge_item_id is not None:
            existing_ki = (
                await session.execute(
                    select(KnowledgeItem).where(
                        KnowledgeItem.id == bundle.existing_knowledge_item_id,
                        KnowledgeItem.user_id == user_id,
                    )
                )
            ).scalar_one_or_none()
            if existing_ki is not None and existing_ki.schema_version == SCHEMA_VERSION:
                linked_ids = set(
                    (
                        await session.execute(
                            select(KnowledgeSource.message_id).where(
                                KnowledgeSource.knowledge_item_id == existing_ki.id,
                                KnowledgeSource.user_id == user_id,
                            )
                        )
                    ).scalars().all()
                )
                if message.id in linked_ids and set(bundle.supporting_message_ids).issubset(linked_ids):
                    message.processing_status = "PROCESSED"
                    await session.flush()
                    return PipelineOutcome(
                        status="PROCESSED",
                        message_id=message.id,
                        knowledge_item_id=existing_ki.id,
                        canonical_hash=existing_ki.canonical_hash,
                        validation_quality=existing_ki.validation_quality,
                        used_llm=False,
                        action="SKIPPED_ALREADY_COVERED",
                    )

        message.processing_status = "CANDIDATE_QUEUED"
        await session.flush()

        # Stage 4 & 5: Extraction + validation
        validated, llm_res = await extract_and_validate_bundle(
            bundle,
            llm_allowed=llm_allowed,
            llm_provider=self.llm_provider,
            budget_tracker=self.budget_tracker,
            daily_budget=daily_budget,
            timeout_seconds=self.settings.llm_timeout_seconds,
            reference_now=self.reference_now,
            enable_llm=True,
        )

        # Stage 6: Canonical duplicate / update resolution + provenance tracking
        target_item: KnowledgeItem | None = None
        if bundle.existing_knowledge_item_id is not None:
            target_item = (
                await session.execute(
                    select(KnowledgeItem).where(
                        KnowledgeItem.id == bundle.existing_knowledge_item_id,
                        KnowledgeItem.user_id == user_id,
                    )
                )
            ).scalar_one_or_none()

        if target_item is None:
            target_item = (
                await session.execute(
                    select(KnowledgeItem)
                    .where(
                        KnowledgeItem.user_id == user_id,
                        KnowledgeItem.canonical_hash == validated.canonical_hash,
                    )
                    .order_by(KnowledgeItem.updated_at.desc())
                    .limit(1)
                )
            ).scalar_one_or_none()

        now = datetime.now(UTC)
        action = "CREATED"

        if target_item is None:
            ki_id = uuid4()
            target_item = KnowledgeItem(
                id=ki_id,
                user_id=user_id,
                category=validated.category,
                subcategory=validated.subcategory,
                title=validated.title,
                summary=validated.summary,
                organization=validated.organization,
                location=validated.location,
                deadline_at=validated.deadline_at,
                url=validated.url,
                status=validated.status,
                validation_quality=validated.validation_quality,
                category_attributes=validated.category_attributes,
                unknown_fields=validated.unknown_fields,
                extraction_version=validated.extraction_version,
                schema_version=validated.schema_version,
                prompt_version=validated.prompt_version,
                llm_provider=validated.llm_provider,
                llm_model=validated.llm_model,
                canonical_hash=validated.canonical_hash,
                update_history=[],
            )
            session.add(target_item)
            await session.flush()

            for msg_view in bundle.messages:
                contrib = "PRIMARY" if msg_view.id == bundle.primary_message_id else "CONTEXT_REPLY"
                session.add(
                    KnowledgeSource(
                        knowledge_item_id=ki_id,
                        message_id=msg_view.id,
                        user_id=user_id,
                        source_id=msg_view.source_id,
                        contribution_type=contrib,
                    )
                )
        else:
            existing_sources = list(
                (
                    await session.execute(
                        select(KnowledgeSource).where(
                            KnowledgeSource.knowledge_item_id == target_item.id,
                            KnowledgeSource.user_id == user_id,
                        )
                    )
                ).scalars().all()
            )
            existing_msg_ids = {s.message_id for s in existing_sources}
            existing_source_ids = {s.source_id for s in existing_sources}

            history = list(target_item.update_history or [])
            diffs: list[dict[str, Any]] = []

            def _apply_if_enriched(field_name: str, new_val: Any, allow_overwrite: bool = False) -> None:
                old_val = getattr(target_item, field_name)
                if new_val is not None and (old_val is None or (allow_overwrite and old_val != new_val)):
                    setattr(target_item, field_name, new_val)
                    diffs.append(
                        {
                            "changed_at": now.isoformat(),
                            "field": field_name,
                            "old_value": _serialize_diff_val(old_val),
                            "new_value": _serialize_diff_val(new_val),
                            "message_id": str(message.id),
                        }
                    )

            _apply_if_enriched("organization", validated.organization, allow_overwrite=False)
            _apply_if_enriched("location", validated.location, allow_overwrite=False)
            _apply_if_enriched("url", validated.url, allow_overwrite=False)
            _apply_if_enriched("deadline_at", validated.deadline_at, allow_overwrite=True)
            _apply_if_enriched("subcategory", validated.subcategory, allow_overwrite=False)

            # Merge category_attributes safely without discarding grounded old attributes
            merged_attrs = dict(target_item.category_attributes or {})
            attrs_changed = False
            for k, v in validated.category_attributes.items():
                if (
                    v not in (None, [], "UNKNOWN")
                    and merged_attrs.get(k) != v
                    and (merged_attrs.get(k) in (None, [], "UNKNOWN") or k in ("compensation", "eligibility"))
                ):
                    merged_attrs[k] = v
                    attrs_changed = True
            if attrs_changed:
                target_item.category_attributes = merged_attrs
                diffs.append(
                    {
                        "changed_at": now.isoformat(),
                        "field": "category_attributes",
                        "old_value": "partial",
                        "new_value": "updated",
                        "message_id": str(message.id),
                    }
                )

            if validated.summary and len(validated.summary) > len(target_item.summary):
                _apply_if_enriched("summary", validated.summary, allow_overwrite=True)

            if validated.validation_quality == "VERIFIED" or (
                target_item.validation_quality == "UNVERIFIED" and validated.validation_quality == "PARTIAL"
            ):
                target_item.validation_quality = validated.validation_quality
            if validated.status == "EXPIRED":
                target_item.status = "EXPIRED"
            target_item.unknown_fields = validated.unknown_fields
            target_item.extraction_version = validated.extraction_version
            if validated.llm_provider:
                target_item.llm_provider = validated.llm_provider
                target_item.llm_model = validated.llm_model
                target_item.prompt_version = validated.prompt_version

            if diffs:
                history.extend(diffs)
                target_item.update_history = history
                action = "UPDATED"
            else:
                action = "MERGED"
            target_item.updated_at = now

            for msg_view in bundle.messages:
                if msg_view.id in existing_msg_ids:
                    continue
                if msg_view.source_id not in existing_source_ids:
                    contrib_type = "DUPLICATE_MERGE"
                elif diffs:
                    contrib_type = "UPDATE"
                else:
                    contrib_type = "CONTEXT_REPLY"
                session.add(
                    KnowledgeSource(
                        knowledge_item_id=target_item.id,
                        message_id=msg_view.id,
                        user_id=user_id,
                        source_id=msg_view.source_id,
                        contribution_type=contrib_type,
                    )
                )

        # Mark trigger + bundle messages processed
        bundle_msg_ids = [m.id for m in bundle.messages]
        db_msgs = (
            await session.execute(
                select(Message).where(Message.user_id == user_id, Message.id.in_(bundle_msg_ids))
            )
        ).scalars().all()
        for row in db_msgs:
            row.processing_status = "PROCESSED"

        await session.flush()
        total_tok = (llm_res.input_tokens + llm_res.output_tokens) if llm_res else 0
        return PipelineOutcome(
            status="PROCESSED",
            message_id=message.id,
            knowledge_item_id=target_item.id,
            canonical_hash=validated.canonical_hash,
            validation_quality=validated.validation_quality,
            used_llm=bool(llm_res and llm_res.schema_valid),
            llm_tokens_used=total_tok,
            llm_cost_usd=llm_res.estimated_cost_usd if llm_res else 0.0,
            action=action,
        )
