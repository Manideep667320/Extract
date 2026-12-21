from __future__ import annotations

import re
from datetime import datetime
from typing import Any

from app.intelligence.candidate_detector import detect_candidate
from app.intelligence.normalizer import clean_text, normalize_message, normalize_url
from app.intelligence.schemas import (
    SCHEMA_VERSION,
    CategoryType,
    ContextBundle,
    ExtractedKnowledgeDraft,
    ExtractedUrl,
    ParsedDeadline,
)

ROLE_EXTRACT_RE = re.compile(
    r"\b(?:for|hiring|role\s*[:\-]?|position\s*[:\-]?|opening\s+for)\s+"
    r"([A-Za-z0-9/+.&-]{2,40}(?:\s+[A-Za-z0-9/+.&-]{2,25}){0,4}?"
    r"\s+(?:intern(?:ship)?s?|engineer|developer|sde|analyst|scientist|researcher|fellow))\b",
    re.IGNORECASE,
)

EVENT_NAME_RE = re.compile(
    r"\b([A-Z0-9][A-Za-z0-9'.&-]{1,40}(?:\s+[A-Z0-9][A-Za-z0-9'.&-]{1,25}){0,4}\s+"
    r"(?:Hackathon|Makeathon|Ideathon|Buildathon|Summit|Conference|Workshop|Challenge|Fellowship|Scholarship))\b"
)


def _extract_title_and_role(primary_text: str, category: CategoryType, org: str | None) -> tuple[str, str | None]:
    cleaned = clean_text(primary_text)
    if category in ("JOB_INTERNSHIP", "REFERRAL_PLACEMENT"):
        m = ROLE_EXTRACT_RE.search(cleaned)
        if m:
            role = m.group(1).strip(" .:-,")
            title = f"{role} at {org}" if org and org.lower() not in role.lower() else role
            return title[:512], role
    if category in ("HACKATHON_EVENT", "SCHOLARSHIP_PROGRAM"):
        m = EVENT_NAME_RE.search(primary_text)
        if m:
            ev = clean_text(m.group(1)).strip(" .:-,")
            return ev[:512], ev

    first_sentence = re.split(r"[\n.!?]", cleaned, maxsplit=1)[0].strip()
    fallback_title = (first_sentence or cleaned or "Extracted Information")[:140]
    return fallback_title[:512], None


def _pick_best_url(urls: list[ExtractedUrl]) -> ExtractedUrl | None:
    if not urls:
        return None
    for u in urls:
        if u.is_application_domain:
            return u
    return urls[0]


def _pick_latest_deadline(deadlines: list[ParsedDeadline]) -> ParsedDeadline | None:
    if not deadlines:
        return None
    # Reverse order across chronological bundle so later update statements ("Deadline extended to ...") win
    return deadlines[-1]


def _parse_iso_dt_or_none(raw: Any) -> datetime | None:
    if not isinstance(raw, str) or not raw.strip():
        return None
    text = raw.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        return datetime.fromisoformat(text)
    except ValueError:
        return None


def extract_deterministic(bundle: ContextBundle) -> ExtractedKnowledgeDraft:
    """
    Stage 4 baseline: Pure deterministic extraction producing structured knowledge drafts
    (including PARTIAL drafts when llm_processing_allowed == False).
    """
    ordered_msgs = bundle.messages
    primary_msg = next((m for m in ordered_msgs if m.id == bundle.primary_message_id), ordered_msgs[0])

    combined_text = "\n".join(m.message_text for m in ordered_msgs if m.message_text.strip())
    cand = detect_candidate(combined_text, primary_msg.message_timestamp, primary_msg.normalized_text)
    primary_cand = detect_candidate(primary_msg.message_text, primary_msg.message_timestamp, primary_msg.normalized_text)
    category = primary_cand.predicted_category if primary_cand.predicted_category != "OTHER" else cand.predicted_category

    all_urls: list[ExtractedUrl] = []
    seen_url_norm: set[str] = set()
    all_deadlines: list[ParsedDeadline] = []
    all_orgs: list[str] = []
    all_comps: list[str] = []
    all_elig: list[str] = []
    all_locs: list[str] = []
    all_skills: list[str] = []

    for m in ordered_msgs:
        sig = normalize_message(m.message_text, m.message_timestamp)
        for u in sig.urls:
            if u.normalized_url not in seen_url_norm:
                seen_url_norm.add(u.normalized_url)
                all_urls.append(u)
        all_deadlines.extend(sig.deadlines)
        for o in sig.organizations:
            if o.lower() not in {x.lower() for x in all_orgs}:
                all_orgs.append(o)
        for c in sig.compensations:
            if c not in all_comps:
                all_comps.append(c)
        for e in sig.eligibility_phrases:
            if e.lower() not in {x.lower() for x in all_elig}:
                all_elig.append(e)
        for loc in sig.locations:
            if loc.lower() not in {x.lower() for x in all_locs}:
                all_locs.append(loc)
        for sk in sig.skills:
            if sk not in all_skills:
                all_skills.append(sk)

    org = all_orgs[0] if all_orgs else None
    best_url = _pick_best_url(all_urls)
    best_deadline = _pick_latest_deadline(all_deadlines)
    compensation = all_comps[-1] if all_comps else None
    eligibility = "; ".join(all_elig) if all_elig else None
    location = all_locs[0] if all_locs else None

    title, extracted_role_or_event = _extract_title_and_role(primary_msg.message_text, category, org)
    summary_parts = [clean_text(m.message_text) for m in ordered_msgs[:4] if clean_text(m.message_text)]
    summary = " | ".join(summary_parts)[:1000]

    unknown_fields: list[str] = []
    attrs: dict[str, Any] = {}
    subcategory: str | None = None

    if category in ("JOB_INTERNSHIP", "REFERRAL_PLACEMENT"):
        lower_all = combined_text.lower()
        emp_type = "UNKNOWN"
        if category == "REFERRAL_PLACEMENT" or "referral" in lower_all:
            emp_type = "REFERRAL"
        elif "intern" in lower_all:
            emp_type = "INTERNSHIP"
        elif "part-time" in lower_all or "part time" in lower_all:
            emp_type = "PART_TIME"
        elif "full-time" in lower_all or "full time" in lower_all or "fresher" in lower_all:
            emp_type = "FULL_TIME"

        subcategory = emp_type if emp_type != "UNKNOWN" else None
        attrs = {
            "role": extracted_role_or_event,
            "employment_type": emp_type,
            "eligibility": eligibility,
            "skills": all_skills,
            "compensation": compensation,
        }
        if not org:
            unknown_fields.append("organization")
        if not extracted_role_or_event:
            unknown_fields.append("role")
        if not best_url:
            unknown_fields.append("application_url")
        if not best_deadline:
            unknown_fields.append("deadline")
        if not compensation:
            unknown_fields.append("compensation")
        if not eligibility:
            unknown_fields.append("eligibility")

    elif category in ("HACKATHON_EVENT", "SCHOLARSHIP_PROGRAM"):
        lower_all = combined_text.lower()
        ev_type = "UNKNOWN"
        for kw, val in (
            ("hackathon", "HACKATHON"),
            ("scholarship", "SCHOLARSHIP"),
            ("workshop", "WORKSHOP"),
            ("conference", "CONFERENCE"),
            ("competition", "COMPETITION"),
        ):
            if kw in lower_all:
                ev_type = val
                break
        subcategory = ev_type if ev_type != "UNKNOWN" else None
        attrs = {
            "event_name": extracted_role_or_event or title,
            "event_type": ev_type,
            "eligibility": eligibility,
        }
        if not org:
            unknown_fields.append("organizer")
        if not best_url:
            unknown_fields.append("registration_url")
        if not best_deadline:
            unknown_fields.append("registration_deadline")

    elif category == "LEARNING_RESOURCE":
        lower_all = combined_text.lower()
        res_type = "UNKNOWN"
        if "github.com" in (best_url.domain if best_url else "") or "repo" in lower_all:
            res_type = "REPO"
        elif "course" in lower_all:
            res_type = "COURSE"
        elif "tutorial" in lower_all:
            res_type = "TUTORIAL"
        elif "documentation" in lower_all or "docs" in lower_all:
            res_type = "DOCS"
        subcategory = res_type if res_type != "UNKNOWN" else None
        attrs = {
            "resource_type": res_type,
            "skills": all_skills,
            "cost": "Free" if "free" in lower_all else None,
        }
        if not best_url:
            unknown_fields.append("url")

    elif category == "TECH_KNOWLEDGE":
        attrs = {
            "links": [u.normalized_url for u in all_urls],
            "skills": all_skills,
        }

    # Selective LLM trigger: only invoke LLM when rules left critical ambiguities/gaps
    critical_gaps = [f for f in unknown_fields if f in ("organization", "organizer", "role", "application_url", "registration_url", "deadline", "registration_deadline")]
    needs_llm = bool(
        (len(critical_gaps) >= 2)
        or (len(ordered_msgs) > 1 and critical_gaps)
        or (category == "OTHER")
    )

    return ExtractedKnowledgeDraft(
        category=category,
        subcategory=subcategory,
        title=title,
        summary=summary,
        organization=org,
        location=location,
        deadline_at=best_deadline.deadline_utc if best_deadline else None,
        url=best_url.normalized_url if best_url else None,
        url_host_path=best_url.url_host_path if best_url else None,
        category_attributes=attrs,
        unknown_fields=unknown_fields,
        supporting_message_ids=[str(mid) for mid in bundle.supporting_message_ids],
        extraction_version="rules-v1",
        schema_version=SCHEMA_VERSION,
        prompt_version="none",
        needs_llm_enrichment=needs_llm,
    )


def merge_llm_payload_with_draft(
    draft: ExtractedKnowledgeDraft,
    payload: dict[str, Any],
    provider_name: str,
    model_id: str,
    prompt_version: str,
) -> ExtractedKnowledgeDraft:
    """
    Merges schema-validated LLM JSON payload over the deterministic draft,
    keeping grounded deterministic fields whenever the LLM returned null.
    """
    cat = draft.category
    merged_attrs = dict(draft.category_attributes)
    unknown = list(dict.fromkeys(payload.get("unknown_fields") or []))

    org = draft.organization
    title = draft.title
    location = draft.location
    url = draft.url
    url_host_path = draft.url_host_path
    deadline_at = draft.deadline_at
    subcategory = draft.subcategory

    raw_url = payload.get("application_url") or payload.get("registration_url") or payload.get("url")
    if isinstance(raw_url, str) and raw_url.strip():
        norm_u = normalize_url(raw_url.strip())
        if norm_u:
            url = norm_u.normalized_url
            url_host_path = norm_u.url_host_path

    raw_dl = payload.get("deadline_iso") or payload.get("registration_deadline_iso")
    parsed_dl = _parse_iso_dt_or_none(raw_dl)
    if parsed_dl is not None:
        deadline_at = parsed_dl

    if cat in ("JOB_INTERNSHIP", "REFERRAL_PLACEMENT", "OTHER"):
        if payload.get("organization"):
            org = str(payload["organization"]).strip()[:256]
        if payload.get("role"):
            role = str(payload["role"]).strip()[:256]
            merged_attrs["role"] = role
            title = f"{role} at {org}"[:512] if org and org.lower() not in role.lower() else role[:512]
        if payload.get("employment_type") and payload["employment_type"] != "UNKNOWN":
            merged_attrs["employment_type"] = payload["employment_type"]
            subcategory = payload["employment_type"]
        for key in ("eligibility", "compensation", "skills"):
            if payload.get(key):
                merged_attrs[key] = payload[key]
        if payload.get("location"):
            location = str(payload["location"]).strip()[:256]

    elif cat in ("HACKATHON_EVENT", "SCHOLARSHIP_PROGRAM"):
        if payload.get("organizer"):
            org = str(payload["organizer"]).strip()[:256]
        if payload.get("event_name"):
            ev_name = str(payload["event_name"]).strip()[:256]
            merged_attrs["event_name"] = ev_name
            title = ev_name[:512]
        if payload.get("event_type") and payload["event_type"] != "UNKNOWN":
            merged_attrs["event_type"] = payload["event_type"]
            subcategory = payload["event_type"]
        if payload.get("location_or_mode"):
            location = str(payload["location_or_mode"]).strip()[:256]
        for key in ("start_date_iso", "end_date_iso", "eligibility"):
            if payload.get(key):
                merged_attrs[key] = payload[key]

    elif cat == "LEARNING_RESOURCE":
        if payload.get("provider"):
            org = str(payload["provider"]).strip()[:256]
        if payload.get("title"):
            title = str(payload["title"]).strip()[:512]
        if payload.get("resource_type") and payload["resource_type"] != "UNKNOWN":
            merged_attrs["resource_type"] = payload["resource_type"]
            subcategory = payload["resource_type"]
        for key in ("topic", "difficulty", "cost"):
            if payload.get(key):
                merged_attrs[key] = payload[key]

    elif cat == "TECH_KNOWLEDGE":
        if payload.get("topic"):
            title = str(payload["topic"]).strip()[:512]
        for key in ("problem", "explanation", "solution", "links"):
            if payload.get(key):
                merged_attrs[key] = payload[key]

    llm_summary = payload.get("summary")
    summary = str(llm_summary).strip()[:1000] if isinstance(llm_summary, str) and llm_summary.strip() else draft.summary

    return ExtractedKnowledgeDraft(
        category=cat,
        subcategory=subcategory,
        title=title,
        summary=summary,
        organization=org,
        location=location,
        deadline_at=deadline_at,
        url=url,
        url_host_path=url_host_path,
        category_attributes=merged_attrs,
        unknown_fields=unknown,
        supporting_message_ids=draft.supporting_message_ids,
        extraction_version="hybrid-v1",
        schema_version=draft.schema_version,
        prompt_version=prompt_version,
        llm_provider=provider_name,
        llm_model=model_id,
        needs_llm_enrichment=False,
    )
