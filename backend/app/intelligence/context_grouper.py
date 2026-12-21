from __future__ import annotations

import re
from collections.abc import Sequence
from datetime import timedelta
from hashlib import sha256
from statistics import median
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import KnowledgeSource, Message
from app.intelligence.candidate_detector import detect_candidate
from app.intelligence.normalizer import clean_text, ensure_utc, normalize_message
from app.intelligence.schemas import (
    PROMPT_VERSION,
    SCHEMA_VERSION,
    BundleMessageView,
    ContextBundle,
    NormalizedSignals,
)

STOPWORDS = {
    "the",
    "and",
    "for",
    "are",
    "with",
    "this",
    "that",
    "from",
    "have",
    "has",
    "will",
    "can",
    "you",
    "your",
    "please",
    "here",
    "only",
    "open",
    "opened",
    "is",
    "in",
    "on",
    "at",
    "to",
    "of",
    "a",
    "an",
}

CLARIFICATION_CUE_RE = re.compile(
    r"(?:\?|\b(?:only|yes|no|stipend|deadline|closes|extended|updated|eligibility|apply|link|form|brochure|same|above)\b)",
    re.IGNORECASE,
)


def _content_tokens(text: str) -> set[str]:
    words = re.findall(r"[a-z0-9]{3,}", clean_text(text).lower())
    return {w for w in words if w not in STOPWORDS}


def _estimate_cadence_seconds(messages: Sequence[BundleMessageView]) -> float:
    if len(messages) < 2:
        return 600.0
    timestamps = sorted(ensure_utc(m.message_timestamp) for m in messages if m.message_timestamp is not None)
    gaps = [
        (timestamps[i] - timestamps[i - 1]).total_seconds()
        for i in range(1, len(timestamps))
        if 0 <= (timestamps[i] - timestamps[i - 1]).total_seconds() <= 21_600
    ]
    if not gaps:
        return 600.0
    return float(max(120.0, min(3600.0, median(gaps) * 2.5)))


def _pair_evidence(
    anchor: BundleMessageView,
    anchor_sig: NormalizedSignals,
    anchor_tokens: set[str],
    other: BundleMessageView,
    other_sig: NormalizedSignals,
    other_tokens: set[str],
    cadence_seconds: float,
    intervening_messages: int,
) -> tuple[float, list[str]]:
    """
    Score contextual relatedness between anchor and another message in the same source.
    Combines URL/org/topic overlap, Q&A follow-up cues, and cadence-aware proximity.
    """
    if anchor.id == other.id:
        return 1.0, ["SELF"]

    evidence: list[str] = []
    score = 0.0

    anchor_urls = {u.url_host_path for u in anchor_sig.urls}
    other_urls = {u.url_host_path for u in other_sig.urls}
    if anchor_urls and (anchor_urls & other_urls):
        score += 0.70
        evidence.append("SHARED_URL")
    else:
        anchor_domains = {u.domain for u in anchor_sig.urls if u.is_application_domain}
        other_domains = {u.domain for u in other_sig.urls if u.is_application_domain}
        if anchor_domains and (anchor_domains & other_domains):
            score += 0.40
            evidence.append("SHARED_APP_DOMAIN")

    anchor_orgs = {o.lower() for o in anchor_sig.organizations}
    other_orgs = {o.lower() for o in other_sig.organizations}
    if anchor_orgs and (anchor_orgs & other_orgs):
        score += 0.50
        evidence.append("SHARED_ORGANIZATION")

    overlap = anchor_tokens & other_tokens
    union = anchor_tokens | other_tokens
    jaccard = len(overlap) / len(union) if union else 0.0
    if jaccard >= 0.22 or len(overlap) >= 3:
        score += 0.30
        evidence.append("KEYWORD_OVERLAP")

    a_ts = ensure_utc(anchor.message_timestamp)
    o_ts = ensure_utc(other.message_timestamp)
    gap_seconds = abs((o_ts - a_ts).total_seconds()) if a_ts and o_ts else 999_999.0

    # Conversational Q&A / incomplete fragment linking within group cadence.
    # Require `other` itself to carry a question/clarification/signal cue (or answer an immediate '?' question)
    # so unrelated chatter like "Happy birthday!" is never pulled into an opportunity bundle.
    other_cleaned = clean_text(other.message_text)
    other_has_opp_fragment = bool(
        other_sig.deadlines
        or other_sig.compensations
        or other_sig.eligibility_phrases
        or other_sig.urls
    )
    other_is_short_followup = (
        len(other_cleaned) <= 160
        and (bool(CLARIFICATION_CUE_RE.search(other.message_text)) or other_has_opp_fragment)
    )
    is_direct_answer_to_question = (
        "?" in anchor.message_text
        and o_ts is not None
        and a_ts is not None
        and 0 <= (o_ts - a_ts).total_seconds() <= 300
        and len(other_cleaned) <= 120
    )

    if intervening_messages <= 6 and gap_seconds <= max(cadence_seconds * 2.0, 1800.0):
        if other_is_short_followup or is_direct_answer_to_question:
            has_competing_url = bool(anchor_urls and other_urls and not (anchor_urls & other_urls))
            has_competing_org = bool(anchor_orgs and other_orgs and not (anchor_orgs & other_orgs))
            if not (has_competing_url or has_competing_org):
                score += 0.45
                evidence.append("QA_FOLLOWUP_CADENCE")

        if gap_seconds <= min(180.0, cadence_seconds) and intervening_messages <= 3:
            has_competing = bool((anchor_urls and other_urls and not (anchor_urls & other_urls)) or (anchor_orgs and other_orgs and not (anchor_orgs & other_orgs)))
            if not has_competing and other_has_opp_fragment:
                score += 0.35
                evidence.append("ADJACENT_OPPORTUNITY_FRAGMENT")

    return round(score, 3), evidence


def compute_bundle_content_hash(messages: Sequence[BundleMessageView]) -> str:
    ordered = sorted(messages, key=lambda m: (ensure_utc(m.message_timestamp), str(m.id)))
    parts = [f"{SCHEMA_VERSION}|{PROMPT_VERSION}"]
    for m in ordered:
        norm = m.normalized_text.strip() or clean_text(m.message_text)
        parts.append(f"{m.id}:{norm}")
    return sha256("|".join(parts).encode("utf-8")).hexdigest()


def group_messages_in_memory(
    user_id: UUID,
    source_id: UUID,
    trigger_message_id: UUID,
    window_messages: Sequence[BundleMessageView],
    existing_knowledge_item_id: UUID | None = None,
) -> ContextBundle:
    """
    Pure evidence-based context grouping across chronological messages in one source.
    Promotes the richest/earliest opportunity anchor inside the cluster as primary_message_id.
    """
    ordered = sorted(
        window_messages,
        key=lambda m: (ensure_utc(m.message_timestamp), ensure_utc(m.captured_at), str(m.id)),
    )
    if not ordered:
        raise ValueError("Cannot build ContextBundle from empty window_messages")

    idx_by_id = {m.id: i for i, m in enumerate(ordered)}
    anchor_idx = idx_by_id[trigger_message_id]
    anchor_msg = ordered[anchor_idx]

    sig_cache = {m.id: normalize_message(m.message_text, m.message_timestamp) for m in ordered}
    cand_cache = {m.id: detect_candidate(m.message_text, m.message_timestamp, m.normalized_text) for m in ordered}
    tok_cache = {m.id: _content_tokens(m.message_text) for m in ordered}
    cadence = _estimate_cadence_seconds(ordered)

    # If the triggering message itself looks like a follow-up/update fragment, check backward for a stronger anchor first
    anchor_cand = cand_cache[anchor_msg.id]
    if anchor_cand.is_followup_fragment or not anchor_cand.is_candidate:
        best_parent_idx: int | None = None
        best_parent_score = 0.0
        for i in range(anchor_idx - 1, -1, -1):
            candidate_parent = ordered[i]
            parent_cand = cand_cache[candidate_parent.id]
            if not parent_cand.is_candidate or (parent_cand.is_followup_fragment and not sig_cache[candidate_parent.id].urls and not parent_cand.signals.organizations):
                continue
            sc, _ = _pair_evidence(
                anchor=candidate_parent,
                anchor_sig=sig_cache[candidate_parent.id],
                anchor_tokens=tok_cache[candidate_parent.id],
                other=anchor_msg,
                other_sig=sig_cache[anchor_msg.id],
                other_tokens=tok_cache[anchor_msg.id],
                cadence_seconds=cadence,
                intervening_messages=abs(anchor_idx - i) - 1,
            )
            if sc >= 0.45 and sc > best_parent_score:
                best_parent_score = sc
                best_parent_idx = i
        if best_parent_idx is not None:
            anchor_idx = best_parent_idx
            anchor_msg = ordered[anchor_idx]

    anchor_sig = sig_cache[anchor_msg.id]
    anchor_toks = tok_cache[anchor_msg.id]
    anchor_urls = {u.url_host_path for u in anchor_sig.urls}
    anchor_orgs = {o.lower() for o in anchor_sig.organizations}

    selected_indices: set[int] = {anchor_idx}
    evidence_links: list[str] = []

    def _scan_direction(indices: range) -> None:
        topic_shifted = False
        for i in indices:
            other = ordered[i]
            o_sig = sig_cache[other.id]
            o_urls = {u.url_host_path for u in o_sig.urls}
            o_orgs = {o.lower() for o in o_sig.organizations}

            has_explicit_link = bool((anchor_urls and (anchor_urls & o_urls)) or (anchor_orgs and (anchor_orgs & o_orgs)))
            competing_opportunity = bool(
                (anchor_urls and o_urls and not (anchor_urls & o_urls))
                or (anchor_orgs and o_orgs and not (anchor_orgs & o_orgs))
            )
            if competing_opportunity:
                topic_shifted = True
                continue
            if topic_shifted and not has_explicit_link:
                break

            intervening = abs(i - anchor_idx) - 1
            sc, reasons = _pair_evidence(
                anchor=anchor_msg,
                anchor_sig=anchor_sig,
                anchor_tokens=anchor_toks,
                other=other,
                other_sig=o_sig,
                other_tokens=tok_cache[other.id],
                cadence_seconds=cadence,
                intervening_messages=intervening,
            )
            if sc >= 0.45:
                selected_indices.add(i)
                for r in reasons:
                    if r not in evidence_links:
                        evidence_links.append(r)

    _scan_direction(range(anchor_idx - 1, -1, -1))
    _scan_direction(range(anchor_idx + 1, len(ordered)))

    # Transitive chain pass for multi-turn Q&A replies inside the cluster (e.g. Q -> A after anchor)
    changed = True
    while changed:
        changed = False
        current_members = sorted(selected_indices)
        for idx in range(len(ordered)):
            if idx in selected_indices:
                continue
            other = ordered[idx]
            o_sig = sig_cache[other.id]
            if (anchor_urls and o_sig.urls and not (anchor_urls & {u.url_host_path for u in o_sig.urls})):
                continue
            for mem_idx in current_members:
                if abs(idx - mem_idx) > 2:
                    continue
                mem = ordered[mem_idx]
                sc, reasons = _pair_evidence(
                    anchor=mem,
                    anchor_sig=sig_cache[mem.id],
                    anchor_tokens=tok_cache[mem.id],
                    other=other,
                    other_sig=o_sig,
                    other_tokens=tok_cache[other.id],
                    cadence_seconds=cadence,
                    intervening_messages=abs(idx - mem_idx) - 1,
                )
                if sc >= 0.45:
                    selected_indices.add(idx)
                    changed = True
                    for r in reasons:
                        if r not in evidence_links:
                            evidence_links.append(r)
                    break

    bundle_msgs = [ordered[i] for i in sorted(selected_indices)]

    # Choose the earliest strong opportunity message as primary_message_id
    primary_msg = anchor_msg
    best_rank = (-1.0, ensure_utc(anchor_msg.message_timestamp))
    for m in bundle_msgs:
        c = cand_cache[m.id]
        if c.is_candidate and not c.is_followup_fragment:
            primary_msg = m
            break
        if c.signal_score > best_rank[0]:
            best_rank = (c.signal_score, ensure_utc(m.message_timestamp))
            primary_msg = m

    return ContextBundle(
        user_id=user_id,
        source_id=source_id,
        primary_message_id=primary_msg.id,
        supporting_message_ids=[m.id for m in bundle_msgs],
        messages=bundle_msgs,
        evidence_links=evidence_links,
        existing_knowledge_item_id=existing_knowledge_item_id,
        content_hash=compute_bundle_content_hash(bundle_msgs),
    )


async def build_context_bundle(
    session: AsyncSession,
    user_id: UUID,
    trigger_message: Message,
    lookback_hours: int = 24,
    window_limit: int = 40,
) -> ContextBundle:
    """
    Queries tenant-isolated sibling messages in the same source around trigger_message,
    builds an evidence-based ContextBundle, and resolves any existing linked KnowledgeItem.
    """
    trigger_ts = ensure_utc(trigger_message.message_timestamp)
    min_ts = trigger_ts - timedelta(hours=lookback_hours)
    max_ts = trigger_ts + timedelta(hours=lookback_hours)

    rows = list(
        (
            await session.execute(
                select(Message)
                .where(
                    Message.user_id == user_id,
                    Message.source_id == trigger_message.source_id,
                    Message.deleted_at.is_(None),
                    Message.message_timestamp >= min_ts,
                    Message.message_timestamp <= max_ts,
                )
                .order_by(Message.message_timestamp.asc(), Message.captured_at.asc())
                .limit(window_limit)
            )
        ).scalars().all()
    )

    if all(r.id != trigger_message.id for r in rows):
        rows.append(trigger_message)

    views = [
        BundleMessageView(
            id=r.id,
            source_id=r.source_id,
            sender_name=r.sender_name,
            message_text=r.message_text,
            normalized_text=r.normalized_text,
            message_timestamp=ensure_utc(r.message_timestamp),
            captured_at=ensure_utc(r.captured_at),
            processing_status=r.processing_status,
            candidate_reasons=list(r.candidate_reasons or []),
        )
        for r in rows
    ]

    bundle = group_messages_in_memory(
        user_id=user_id,
        source_id=trigger_message.source_id,
        trigger_message_id=trigger_message.id,
        window_messages=views,
    )

    if bundle.supporting_message_ids:
        existing_ki = (
            await session.execute(
                select(KnowledgeSource.knowledge_item_id)
                .where(
                    KnowledgeSource.user_id == user_id,
                    KnowledgeSource.message_id.in_(bundle.supporting_message_ids),
                )
                .limit(1)
            )
        ).scalar_one_or_none()
        bundle.existing_knowledge_item_id = existing_ki

    return bundle
