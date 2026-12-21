from __future__ import annotations

import re
from datetime import UTC, datetime, timedelta
from urllib.parse import parse_qsl, urlencode, urlparse, urlunparse

from app.intelligence.schemas import (
    BundleMessageView,
    ExtractedUrl,
    NormalizedSignals,
    ParsedDeadline,
    RedactedBundleMessage,
)

BIDI_REGEX = re.compile(r"[\u200E\u200F\u202A-\u202E\u2066-\u2069]")
WHITESPACE_REGEX = re.compile(r"\s+")
URL_REGEX = re.compile(r"https?://[^\s<>\"'\]\)]+", re.IGNORECASE)
EMAIL_REGEX = re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")
PHONE_CANDIDATE_REGEX = re.compile(r"(?<![/\w-])(?:\+?\d[\d\s().-]{8,16}\d)(?![/\w-])")

TRACKING_QUERY_PARAMS = {
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "utm_term",
    "utm_content",
    "fbclid",
    "gclid",
    "ref",
    "si",
}

APPLICATION_DOMAIN_HINTS = (
    "forms.gle",
    "docs.google.com",
    "unstop.com",
    "devfolio.co",
    "greenhouse.io",
    "lever.co",
    "ashbyhq.com",
    "workday",
    "wellfound.com",
    "linkedin.com/jobs",
    "internshala.com",
    "naukri.com",
    "hackerearth.com",
    "mlh.io",
    "dorahacks.io",
    "lu.ma",
    "github.com",
)

COMPENSATION_REGEXES = [
    re.compile(
        r"(?:₹|rs\.?|inr|\$)\s*\d[\d,]*(?:\.\d+)?\s*(?:k|lpa|lac|lakh|lakhs|cr|crore)?(?:\s*(?:/|per\s+)(?:month|mo|annum|year|yr|hr|hour|week))?",
        re.IGNORECASE,
    ),
    re.compile(
        r"\b\d+(?:\.\d+)?\s*(?:lpa|k/month|k/mo|k\s*per\s*month|lakh\s*per\s*annum)\b",
        re.IGNORECASE,
    ),
    re.compile(
        r"\bstipend\s*(?:is|of|:|=)?\s*(?:around\s*)?(?:₹|rs\.?|inr|\$)?\s*\d[\d,]*(?:\.\d+)?\s*(?:k|per\s*month|/month|/mo)?",
        re.IGNORECASE,
    ),
]

ELIGIBILITY_REGEX = re.compile(
    r"\b(?:only\s+)?(?:"
    r"final[\s-]*year(?:\s+students?)?|"
    r"(?:1st|2nd|3rd|4th|first|second|third|fourth)[\s-]*year(?:\s+students?)?|"
    r"202[4-9]\s*(?:batch|passout|pass-outs?|grads?|graduates?)|"
    r"freshers?|fresh\s+graduates?|"
    r"b\.?\s*tech|b\.?\s*e\.?|m\.?\s*tech|mca|bca|phd|"
    r"cgpa\s*(?:>=|>|above|at\s*least)?\s*\d(?:\.\d+)?|"
    r"undergrad(?:uate)?s?|postgrad(?:uate)?s?|students?\s+only"
    r")\b",
    re.IGNORECASE,
)

SKILL_VOCAB = (
    "python",
    "java",
    "kotlin",
    "typescript",
    "javascript",
    "react",
    "fastapi",
    "django",
    "postgresql",
    "sql",
    "docker",
    "kubernetes",
    "aws",
    "gcp",
    "machine learning",
    "deep learning",
    "ai/ml",
    "nlp",
    "rag",
    "llm",
    "computer vision",
    "android",
    "flutter",
    "go",
    "golang",
    "rust",
    "c++",
)

LOCATION_REGEX = re.compile(
    r"\b(?:remote|hybrid|on[\s-]*site|work\s+from\s+home|wfh|bengaluru|bangalore|hyderabad|pune|mumbai|delhi|ncr|chennai|noida|gurgaon|gurugram)\b",
    re.IGNORECASE,
)

ORG_PATTERNS = [
    re.compile(r"\bat\s+([A-Z][A-Za-z0-9&.\-]{1,40}(?:\s+[A-Z][A-Za-z0-9&.\-]{1,30}){0,3})"),
    re.compile(r"\bcompany\s*[:\-]\s*([A-Za-z0-9&.\- ]{2,50}?)(?:\n|,|\.|$)", re.IGNORECASE),
    re.compile(r"\borganizer\s*[:\-]\s*([A-Za-z0-9&.\- ]{2,50}?)(?:\n|,|\.|$)", re.IGNORECASE),
    re.compile(r"\bby\s+([A-Z][A-Za-z0-9&.\-]{2,40}(?:\s+[A-Z][A-Za-z0-9&.\-]{1,30}){0,2})"),
]

MONTH_MAP = {
    "jan": 1,
    "january": 1,
    "feb": 2,
    "february": 2,
    "mar": 3,
    "march": 3,
    "apr": 4,
    "april": 4,
    "may": 5,
    "jun": 6,
    "june": 6,
    "jul": 7,
    "july": 7,
    "aug": 8,
    "august": 8,
    "sep": 9,
    "sept": 9,
    "september": 9,
    "oct": 10,
    "october": 10,
    "nov": 11,
    "november": 11,
    "dec": 12,
    "december": 12,
}

WEEKDAY_MAP = {
    "monday": 0,
    "mon": 0,
    "tuesday": 1,
    "tue": 1,
    "tues": 1,
    "wednesday": 2,
    "wed": 2,
    "thursday": 3,
    "thu": 3,
    "thur": 3,
    "thurs": 3,
    "friday": 4,
    "fri": 4,
    "saturday": 5,
    "sat": 5,
    "sunday": 6,
    "sun": 6,
}

ISO_DATE_RE = re.compile(r"\b(20\d{2})-(\d{1,2})-(\d{1,2})(?:[T ](\d{1,2}):(\d{2}))?\b")
SLASH_DATE_RE = re.compile(r"\b(\d{1,2})[/-](\d{1,2})[/-](20\d{2})\b")
DAY_MONTH_RE = re.compile(
    r"\b(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]{3,9})(?:\s*,?\s*(20\d{2}))?\b",
    re.IGNORECASE,
)
MONTH_DAY_RE = re.compile(
    r"\b([A-Za-z]{3,9})\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s*,?\s*(20\d{2}))?\b",
    re.IGNORECASE,
)
RELATIVE_WEEKDAY_RE = re.compile(
    r"\b(next|this|by|before|on)\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)\b",
    re.IGNORECASE,
)
RELATIVE_DAY_RE = re.compile(r"\b(today|tomorrow|eod|tonight)\b", re.IGNORECASE)


def ensure_utc(dt: datetime | None) -> datetime | None:
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=UTC)
    return dt.astimezone(UTC)


def clean_text(raw_text: str) -> str:
    no_bidi = BIDI_REGEX.sub("", raw_text)
    return WHITESPACE_REGEX.sub(" ", no_bidi).strip()


def normalize_url(raw_url: str) -> ExtractedUrl | None:
    stripped = raw_url.rstrip(".,;:!?)\"]'")
    parsed = urlparse(stripped)
    if parsed.scheme.lower() not in ("http", "https") or not parsed.netloc:
        return None

    filtered_qs = [
        (k, v)
        for k, v in parse_qsl(parsed.query, keep_blank_values=True)
        if k.lower() not in TRACKING_QUERY_PARAMS
    ]
    clean_path = parsed.path.rstrip("/") or "/"
    normalized = urlunparse(
        (
            parsed.scheme.lower(),
            parsed.netloc.lower(),
            clean_path,
            "",
            urlencode(filtered_qs),
            "",
        )
    )
    domain = parsed.netloc.lower()
    if domain.startswith("www."):
        domain = domain[4:]
    host_path = f"{domain}{clean_path}".lower()
    is_app_domain = any(hint in host_path for hint in APPLICATION_DOMAIN_HINTS)
    return ExtractedUrl(
        raw_url=stripped,
        normalized_url=normalized,
        domain=domain,
        url_host_path=host_path,
        is_application_domain=is_app_domain,
    )


def _extract_phones(text: str, url_spans: list[tuple[int, int]]) -> int:
    count = 0
    for match in PHONE_CANDIDATE_REGEX.finditer(text):
        start, end = match.span()
        if any(start >= us and end <= ue for us, ue in url_spans):
            continue
        digits = re.sub(r"\D", "", match.group(0))
        if 10 <= len(digits) <= 13:
            count += 1
    return count


def _resolve_year(month: int, day: int, ref_utc: datetime) -> int:
    try:
        candidate = datetime(ref_utc.year, month, day, tzinfo=UTC)
    except ValueError:
        return ref_utc.year
    if (ref_utc - candidate).days > 180:
        return ref_utc.year + 1
    return ref_utc.year


def _end_of_day_utc(year: int, month: int, day: int, hour: int = 23, minute: int = 59) -> datetime | None:
    try:
        return datetime(year, month, day, hour, minute, 0, tzinfo=UTC)
    except ValueError:
        return None


def extract_deadlines(text: str, reference_ts: datetime) -> list[ParsedDeadline]:
    ref_utc = ensure_utc(reference_ts) or datetime.now(UTC)
    found: list[ParsedDeadline] = []
    seen_iso: set[str] = set()

    def _add(raw_expr: str, dt: datetime | None, *, is_relative: bool, is_ambiguous: bool = False) -> None:
        if dt is None:
            return
        iso_key = dt.date().isoformat()
        if iso_key in seen_iso:
            return
        seen_iso.add(iso_key)
        found.append(
            ParsedDeadline(
                raw_expression=raw_expr,
                deadline_utc=dt,
                is_relative=is_relative,
                is_ambiguous=is_ambiguous,
            )
        )

    for m in ISO_DATE_RE.finditer(text):
        yr, mo, dy = int(m.group(1)), int(m.group(2)), int(m.group(3))
        hr = int(m.group(4)) if m.group(4) else 23
        mi = int(m.group(5)) if m.group(5) else 59
        _add(m.group(0), _end_of_day_utc(yr, mo, dy, hr, mi), is_relative=False)

    for m in SLASH_DATE_RE.finditer(text):
        p1, p2, yr = int(m.group(1)), int(m.group(2)), int(m.group(3))
        if p1 <= 12 and p2 <= 12:
            # Prefer day-first while noting potential DD/MM vs MM/DD ambiguity when <= 12
            _add(m.group(0), _end_of_day_utc(yr, p2, p1), is_relative=False, is_ambiguous=True)
        elif p1 > 12:
            _add(m.group(0), _end_of_day_utc(yr, p2, p1), is_relative=False)
        else:
            _add(m.group(0), _end_of_day_utc(yr, p1, p2), is_relative=False)

    for m in DAY_MONTH_RE.finditer(text):
        mo = MONTH_MAP.get(m.group(2).lower())
        if mo is None:
            continue
        dy = int(m.group(1))
        yr = int(m.group(3)) if m.group(3) else _resolve_year(mo, dy, ref_utc)
        _add(m.group(0), _end_of_day_utc(yr, mo, dy), is_relative=False)

    for m in MONTH_DAY_RE.finditer(text):
        mo = MONTH_MAP.get(m.group(1).lower())
        if mo is None:
            continue
        dy = int(m.group(2))
        yr = int(m.group(3)) if m.group(3) else _resolve_year(mo, dy, ref_utc)
        _add(m.group(0), _end_of_day_utc(yr, mo, dy), is_relative=False)

    for m in RELATIVE_WEEKDAY_RE.finditer(text):
        prefix = m.group(1).lower()
        target_wd = WEEKDAY_MAP[m.group(2).lower()]
        days_ahead = (target_wd - ref_utc.weekday()) % 7
        if prefix == "next" or days_ahead == 0:
            days_ahead += 7
        target_date = (ref_utc + timedelta(days=days_ahead)).date()
        _add(
            m.group(0),
            _end_of_day_utc(target_date.year, target_date.month, target_date.day),
            is_relative=True,
        )

    for m in RELATIVE_DAY_RE.finditer(text):
        word = m.group(1).lower()
        delta_days = 1 if word == "tomorrow" else 0
        target_date = (ref_utc + timedelta(days=delta_days)).date()
        _add(
            m.group(0),
            _end_of_day_utc(target_date.year, target_date.month, target_date.day),
            is_relative=True,
        )

    return found


def normalize_message(raw_text: str, message_timestamp: datetime) -> NormalizedSignals:
    cleaned = clean_text(raw_text)
    urls: list[ExtractedUrl] = []
    url_spans: list[tuple[int, int]] = []
    seen_urls: set[str] = set()

    for match in URL_REGEX.finditer(raw_text):
        url_spans.append(match.span())
        parsed = normalize_url(match.group(0))
        if parsed and parsed.normalized_url not in seen_urls:
            seen_urls.add(parsed.normalized_url)
            urls.append(parsed)

    emails = sorted({m.group(0).lower() for m in EMAIL_REGEX.finditer(raw_text)})
    phones_found = _extract_phones(raw_text, url_spans)

    compensations: list[str] = []
    for regex in COMPENSATION_REGEXES:
        for match in regex.finditer(cleaned):
            val = match.group(0).strip()
            if val not in compensations:
                compensations.append(val)

    eligibility = []
    for match in ELIGIBILITY_REGEX.finditer(cleaned):
        val = match.group(0).strip()
        if val.lower() not in {e.lower() for e in eligibility}:
            eligibility.append(val)

    locations = []
    for match in LOCATION_REGEX.finditer(cleaned):
        val = match.group(0).strip()
        if val.lower() not in {loc.lower() for loc in locations}:
            locations.append(val)

    organizations: list[str] = []
    stop_org_words = {
        "Apply",
        "Register",
        "Remote",
        "Hybrid",
        "Online",
        "Tomorrow",
        "Today",
        "Monday",
        "Tuesday",
        "Wednesday",
        "Thursday",
        "Friday",
        "Saturday",
        "Sunday",
    }
    for pat in ORG_PATTERNS:
        for match in pat.finditer(raw_text):
            candidate_org = clean_text(match.group(1)).strip(".,:-")
            if (
                2 <= len(candidate_org) <= 45
                and candidate_org.split()[0] not in stop_org_words
                and candidate_org.lower() not in {o.lower() for o in organizations}
            ):
                organizations.append(candidate_org)

    lowered = cleaned.lower()
    skills = [
        skill
        for skill in SKILL_VOCAB
        if re.search(rf"(?<![a-z0-9]){re.escape(skill)}(?![a-z0-9])", lowered)
    ]

    deadlines = extract_deadlines(cleaned, message_timestamp)

    return NormalizedSignals(
        cleaned_text=cleaned,
        urls=urls,
        emails=emails,
        phones_found=phones_found,
        compensations=compensations,
        eligibility_phrases=eligibility,
        locations=locations,
        organizations=organizations,
        deadlines=deadlines,
        skills=skills,
    )


def redact_phone_numbers(text: str) -> str:
    url_spans = [m.span() for m in URL_REGEX.finditer(text)]

    def _replace(match: re.Match[str]) -> str:
        start, end = match.span()
        if any(start >= us and end <= ue for us, ue in url_spans):
            return match.group(0)
        digits = re.sub(r"\D", "", match.group(0))
        if 10 <= len(digits) <= 13:
            return "[PHONE_REDACTED]"
        return match.group(0)

    return PHONE_CANDIDATE_REGEX.sub(_replace, text)


def scrub_pii_for_llm(messages: list[BundleMessageView]) -> list[RedactedBundleMessage]:
    """
    Replace sender display names/phone numbers with deterministic thread aliases (Sender_1, Sender_2...)
    and scrub personal phone numbers from body text before constructing external LLM prompts.
    """
    alias_map: dict[str, str] = {}
    redacted: list[RedactedBundleMessage] = []
    for msg in messages:
        sender_key = msg.sender_name.strip().lower() or "unknown"
        if sender_key not in alias_map:
            alias_map[sender_key] = f"Sender_{len(alias_map) + 1}"
        ts = ensure_utc(msg.message_timestamp) or datetime.now(UTC)
        redacted.append(
            RedactedBundleMessage(
                message_id=str(msg.id),
                sender_alias=alias_map[sender_key],
                timestamp_iso=ts.isoformat(),
                text=redact_phone_numbers(msg.message_text),
            )
        )
    return redacted
