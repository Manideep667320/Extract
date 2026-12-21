from __future__ import annotations

import re
from datetime import datetime

from app.intelligence.normalizer import normalize_message
from app.intelligence.schemas import CandidateResult, CategoryType, NormalizedSignals

CATEGORY_KEYWORD_PATTERNS: dict[CategoryType, re.Pattern[str]] = {
    "JOB_INTERNSHIP": re.compile(
        r"\b(?:intern(?:ship)?s?|hiring|job\s+opening|openings?|role|software\s+engineer|developer|"
        r"sde|analyst|fresher\s+hiring|full[\s-]*time|part[\s-]*time|stipend|ctc|lpa|campus\s+drive|"
        r"placement\s+drive|bharti|naukri)\b|ఇంటర్న్‌షిప్|ఉద్యోగ|इंटर्नशिप|नौकरी",
        re.IGNORECASE,
    ),
    "REFERRAL_PLACEMENT": re.compile(
        r"\b(?:referral|refer\s+(?:me|you|eligible)|ping\s+for\s+referral|dm\s+(?:for|your)\s+resume|"
        r"placement\s+cell|shortlisted|off[\s-]*campus\s+drive)\b",
        re.IGNORECASE,
    ),
    "HACKATHON_EVENT": re.compile(
        r"\b(?:hackathon|makeathon|ideathon|buildathon|workshop|webinar|conference|summit|"
        r"tech\s+talk|bootcamp|coding\s+contest|competition|challenge|prize\s+pool)\b|హ్యాకథాన్|हैकाथॉन",
        re.IGNORECASE,
    ),
    "SCHOLARSHIP_PROGRAM": re.compile(
        r"\b(?:scholarship|fellowship|grant|mentorship\s+program|research\s+program|exchange\s+program|"
        r"financial\s+aid|stipend\s+program)\b|స్కాలర్‌షిప్|छात्रवृत्ति",
        re.IGNORECASE,
    ),
    "LEARNING_RESOURCE": re.compile(
        r"\b(?:free\s+course|course|tutorial|roadmap|certification|playlist|cheat\s*sheet|"
        r"documentation|study\s+material|notes|e-?book|open[\s-]*source\s+repo)\b",
        re.IGNORECASE,
    ),
    "TECH_KNOWLEDGE": re.compile(
        r"\b(?:how\s+to\s+fix|workaround|solution|root\s+cause|debug|bug\s+fix|resolved\s+by|"
        r"command\s+to|snippet|migration\s+issue|architecture\s+tip)\b",
        re.IGNORECASE,
    ),
}

ACTION_PHRASE_REGEX = re.compile(
    r"\b(?:apply(?:\s+now|\s+here|\s+before|\s+by)?|register(?:\s+now|\s+here|\s+before)?|"
    r"fill\s+(?:out\s+)?(?:the\s+)?form|submit(?:\s+your)?|last\s+date|deadline|closes?\s+(?:on|by|next|soon)|"
    r"open\s+now|applications?\s+(?:are\s+)?open|opened\s+applications?|enroll\s+now|dm\s+for|"
    r"send\s+(?:your\s+)?(?:resume|cv))\b",
    re.IGNORECASE,
)

DEADLINE_CUE_REGEX = re.compile(
    r"\b(?:deadline|last\s+date|due\s+(?:on|by)|closes?\s+(?:on|by|next|this)|before\s+\w+|eod|tomorrow)\b",
    re.IGNORECASE,
)

FOLLOWUP_FRAGMENT_REGEX = re.compile(
    r"\b(?:only\s+(?:final|third|3rd|2nd|4th)[\s-]*year|can\s+(?:\w+\s+){0,3}apply|"
    r"is\s+it\s+paid|stipend\s+is|link\s+please|deadline\s+(?:is|extended)|"
    r"registration\s+closes|last\s+date\s+(?:is|extended)|what\s+is\s+the\s+eligibility)\b",
    re.IGNORECASE,
)

URL_TITLE_CUES: dict[str, CategoryType] = {
    "devfolio.co": "HACKATHON_EVENT",
    "unstop.com": "HACKATHON_EVENT",
    "mlh.io": "HACKATHON_EVENT",
    "dorahacks.io": "HACKATHON_EVENT",
    "hackerearth.com": "HACKATHON_EVENT",
    "lu.ma": "HACKATHON_EVENT",
    "greenhouse.io": "JOB_INTERNSHIP",
    "lever.co": "JOB_INTERNSHIP",
    "ashbyhq.com": "JOB_INTERNSHIP",
    "internshala.com": "JOB_INTERNSHIP",
    "naukri.com": "JOB_INTERNSHIP",
    "linkedin.com": "JOB_INTERNSHIP",
    "github.com": "LEARNING_RESOURCE",
}


def _infer_category(text: str, signals: NormalizedSignals) -> tuple[CategoryType, list[str]]:
    hits: dict[CategoryType, int] = {}
    matched_categories: list[str] = []

    for cat, pattern in CATEGORY_KEYWORD_PATTERNS.items():
        matches = pattern.findall(text)
        if matches:
            hits[cat] = len(matches)
            matched_categories.append(cat)

    for url in signals.urls:
        for domain_hint, cat in URL_TITLE_CUES.items():
            if domain_hint in url.domain:
                hits[cat] = hits.get(cat, 0) + 1

    if not hits:
        if signals.compensations:
            return "JOB_INTERNSHIP", matched_categories
        return "OTHER", matched_categories

    # Prefer career/event specificity if tied with generic LEARNING/TECH hits
    priority: list[CategoryType] = [
        "REFERRAL_PLACEMENT",
        "JOB_INTERNSHIP",
        "HACKATHON_EVENT",
        "SCHOLARSHIP_PROGRAM",
        "LEARNING_RESOURCE",
        "TECH_KNOWLEDGE",
        "OTHER",
    ]
    best_cat = max(
        hits.keys(),
        key=lambda c: (hits[c], -priority.index(c)),
    )
    return best_cat, matched_categories


def detect_candidate(message_text: str, message_timestamp: datetime, normalized_text: str | None = None) -> CandidateResult:
    """
    Stage 1 & 2: Deterministic normalization and explainable candidate detection (zero LLM).
    Generates candidate_reasons[] explaining why a message was queued or stored as non-candidate.
    """
    text_for_signals = message_text if message_text.strip() else (normalized_text or "")
    signals = normalize_message(text_for_signals, message_timestamp)
    cleaned = signals.cleaned_text

    reasons: list[str] = []
    score = 0.0

    predicted_cat, cat_hits = _infer_category(cleaned, signals)
    if cat_hits or signals.compensations:
        reasons.append(f"OPPORTUNITY_KEYWORD:{predicted_cat}")
        score += 0.45

    if ACTION_PHRASE_REGEX.search(cleaned):
        reasons.append("ACTION_PHRASE")
        score += 0.25

    if signals.deadlines or DEADLINE_CUE_REGEX.search(cleaned):
        reasons.append("DEADLINE_EXPRESSION")
        score += 0.20

    if signals.urls:
        has_app_url = any(u.is_application_domain for u in signals.urls)
        reasons.append("APPLICATION_URL" if has_app_url else "EMBEDDED_URL")
        score += 0.30 if has_app_url else 0.15

    if signals.organizations:
        reasons.append("ORGANIZATION_HINT")
        score += 0.15

    if signals.eligibility_phrases:
        reasons.append("ELIGIBILITY_PHRASE")
        score += 0.20

    if signals.compensations and "COMPENSATION_TOKEN" not in reasons:
        reasons.append("COMPENSATION_TOKEN")
        score += 0.25

    is_followup = bool(
        FOLLOWUP_FRAGMENT_REGEX.search(cleaned)
        or (len(cleaned) <= 140 and ("DEADLINE_EXPRESSION" in reasons or "ELIGIBILITY_PHRASE" in reasons or "COMPENSATION_TOKEN" in reasons) and not signals.urls)
    )
    if is_followup:
        reasons.append("CONTEXT_FOLLOWUP_FRAGMENT")

    # Candidate decision balances explainable signal evidence instead of single-keyword noise:
    # - Any clear opportunity keyword in a career/event/scholarship/learning/tech category with >=1 supporting
    #   signal OR standalone explicit hiring/referral/hackathon/scholarship cue -> candidate
    # - Or URL + Action / Eligibility / Organization -> candidate
    has_strong_opportunity_kw = predicted_cat in (
        "JOB_INTERNSHIP",
        "REFERRAL_PLACEMENT",
        "HACKATHON_EVENT",
        "SCHOLARSHIP_PROGRAM",
    ) and any(r.startswith("OPPORTUNITY_KEYWORD:") for r in reasons)

    has_learning_or_tech = predicted_cat in ("LEARNING_RESOURCE", "TECH_KNOWLEDGE") and (
        bool(signals.urls) or score >= 0.45
    )

    is_candidate = bool(
        has_strong_opportunity_kw
        or has_learning_or_tech
        or score >= 0.50
        or (is_followup and len(reasons) >= 2)
    )

    return CandidateResult(
        is_candidate=is_candidate,
        is_followup_fragment=is_followup,
        predicted_category=predicted_cat,
        candidate_reasons=reasons,
        signal_score=round(min(score, 1.0), 3),
        signals=signals,
    )
