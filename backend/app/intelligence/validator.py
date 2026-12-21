from __future__ import annotations

import re
from datetime import UTC, datetime
from hashlib import sha256
from urllib.parse import urlparse

from app.intelligence.normalizer import clean_text, ensure_utc, normalize_url
from app.intelligence.schemas import (
    ContextBundle,
    ExtractedKnowledgeDraft,
    KnowledgeStatusType,
    ValidatedKnowledge,
    ValidationQualityType,
)

GENERIC_ORG_STOPWORDS = {"inc", "ltd", "pvt", "llc", "corp", "co", "technologies", "labs", "the", "team"}


def _is_token_grounded(value: str, corpus_lower: str) -> bool:
    tokens = [
        t
        for t in re.findall(r"[a-z0-9]{2,}", value.lower())
        if t not in GENERIC_ORG_STOPWORDS
    ]
    if not tokens:
        return value.strip().lower() in corpus_lower
    return any(tok in corpus_lower for tok in tokens)


def compute_canonical_hash(
    category: str,
    organization: str | None,
    title: str,
    url_host_path: str | None,
    source_id: str | None = None,
) -> str:
    org_part = clean_text(organization or "").lower()
    url_part = (url_host_path or "").strip().lower()
    title_part = re.sub(r"\s+at\s+.+$", "", clean_text(title).lower()).strip()

    if org_part or url_part:
        key = f"{category}|{org_part}|{title_part}|{url_part}"
    else:
        key = f"{category}|{source_id or ''}|{title_part}"
    return sha256(key.encode("utf-8")).hexdigest()


def validate_knowledge(
    draft: ExtractedKnowledgeDraft,
    bundle: ContextBundle,
    reference_now: datetime | None = None,
) -> ValidatedKnowledge:
    """
    Stage 5: Deterministic factual validation.
    Rejects ungrounded hallucinations, checks URL/date validity, assigns status and validation_quality.
    """
    corpus_text = "\n".join(m.message_text for m in bundle.messages)
    corpus_lower = corpus_text.lower()

    unknowns = list(dict.fromkeys(draft.unknown_fields))
    rejections: list[str] = []

    # 1. URL syntax + grounding validation
    validated_url = draft.url
    validated_host_path = draft.url_host_path
    if validated_url:
        parsed_u = normalize_url(validated_url)
        if parsed_u is None or "." not in urlparse(parsed_u.normalized_url).netloc:
            validated_url = None
            validated_host_path = None
            rejections.append("invalid_url_syntax")
            if "url" not in unknowns:
                unknowns.append("url")
        else:
            # Ground against raw corpus links/domains
            if parsed_u.domain not in corpus_lower and parsed_u.raw_url.lower() not in corpus_lower:
                validated_url = None
                validated_host_path = None
                rejections.append("ungrounded:url")
                if "url" not in unknowns:
                    unknowns.append("url")
            else:
                validated_url = parsed_u.normalized_url
                validated_host_path = parsed_u.url_host_path

    # 2. Organization grounding
    validated_org = draft.organization
    if validated_org and not _is_token_grounded(validated_org, corpus_lower):
        validated_org = None
        rejections.append("ungrounded:organization")
        if "organization" not in unknowns:
            unknowns.append("organization")

    # 3. Compensation grounding (if extracted)
    attrs = dict(draft.category_attributes)
    comp = attrs.get("compensation")
    if isinstance(comp, str) and comp.strip():
        digits = re.findall(r"\d+", comp.replace(",", ""))
        corpus_digits = corpus_text.replace(",", "")
        if not digits or not any(d in corpus_digits for d in digits):
            attrs["compensation"] = None
            rejections.append("ungrounded:compensation")
            if "compensation" not in unknowns:
                unknowns.append("compensation")

    # 4. Deadline validity & lifecycle status
    validated_deadline = ensure_utc(draft.deadline_at)
    latest_msg_ts = max(ensure_utc(m.message_timestamp) for m in bundle.messages)
    eval_now = ensure_utc(reference_now) or datetime.now(UTC)

    status: KnowledgeStatusType = "ACTIVE"
    if validated_deadline is not None:
        if validated_deadline < latest_msg_ts:
            rejections.append("deadline_precedes_message")
            status = "EXPIRED"
        elif draft.category not in ("LEARNING_RESOURCE", "TECH_KNOWLEDGE") and validated_deadline < eval_now:
            status = "EXPIRED"

    # 5. Compute validation quality separately from LLM confidence
    populated_core = 0
    if validated_url:
        populated_core += 1
    if validated_deadline:
        populated_core += 1
    if validated_org:
        populated_core += 1
    if attrs.get("role") or attrs.get("event_name") or attrs.get("solution") or attrs.get("topic"):
        populated_core += 1
    if attrs.get("eligibility") or attrs.get("compensation"):
        populated_core += 1

    if rejections and populated_core <= 1:
        quality: ValidationQualityType = "UNVERIFIED"
        if status == "ACTIVE":
            status = "UNVERIFIED"
    elif populated_core >= 3 and (validated_url is not None or validated_deadline is not None) and not rejections:
        quality = "VERIFIED"
    elif populated_core >= 1:
        quality = "PARTIAL"
    else:
        quality = "UNVERIFIED"
        if status == "ACTIVE":
            status = "UNVERIFIED"

    valid_msg_ids = {str(m.id) for m in bundle.messages}
    supporting_ids = [mid for mid in draft.supporting_message_ids if mid in valid_msg_ids] or [
        str(m.id) for m in bundle.messages
    ]

    canonical_hash = compute_canonical_hash(
        category=draft.category,
        organization=validated_org,
        title=draft.title,
        url_host_path=validated_host_path,
        source_id=str(bundle.source_id),
    )

    return ValidatedKnowledge(
        category=draft.category,
        subcategory=draft.subcategory,
        title=draft.title[:512],
        summary=draft.summary,
        organization=validated_org,
        location=draft.location,
        deadline_at=validated_deadline,
        url=validated_url,
        url_host_path=validated_host_path,
        status=status,
        validation_quality=quality,
        category_attributes=attrs,
        unknown_fields=unknowns,
        supporting_message_ids=supporting_ids,
        extraction_version=draft.extraction_version,
        schema_version=draft.schema_version,
        prompt_version=draft.prompt_version,
        llm_provider=draft.llm_provider,
        llm_model=draft.llm_model,
        canonical_hash=canonical_hash,
        grounding_rejections=rejections,
    )
