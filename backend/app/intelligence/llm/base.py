from __future__ import annotations

import json
import re
from abc import ABC, abstractmethod
from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from pydantic import BaseModel, ValidationError

from app.intelligence.schemas import (
    CATEGORY_SCHEMA_MAP,
    CategoryType,
    JobInternshipExtractionSchema,
)

JSON_FENCE_RE = re.compile(r"```(?:json)?\s*(.*?)\s*```", re.DOTALL | re.IGNORECASE)


class LLMExtractionResult(BaseModel):
    parsed_payload: dict[str, Any] | None = None
    raw_text: str | None = None
    provider: str
    model_id: str
    input_tokens: int = 0
    output_tokens: int = 0
    estimated_cost_usd: float = 0.0
    latency_ms: int = 0
    refusal_reason: str | None = None
    schema_valid: bool = False


class LLMProvider(ABC):
    @abstractmethod
    async def extract(
        self,
        messages: list[dict[str, Any]],
        schema: dict[str, Any],
        prompt_version: str,
        timeout_seconds: float = 30.0,
        category_hint: CategoryType = "JOB_INTERNSHIP",
    ) -> LLMExtractionResult:
        ...


def estimate_cost_usd(
    input_tokens: int,
    output_tokens: int,
    input_cost_per_1m_usd: float,
    output_cost_per_1m_usd: float,
) -> float:
    in_cost = (max(0, input_tokens) / 1_000_000.0) * max(0.0, input_cost_per_1m_usd)
    out_cost = (max(0, output_tokens) / 1_000_000.0) * max(0.0, output_cost_per_1m_usd)
    return round(in_cost + out_cost, 6)


def build_prompts(
    messages: list[dict[str, Any]],
    prompt_version: str,
    category_hint: CategoryType,
) -> tuple[str, str]:
    system_prompt = (
        f"You are Extract's structured opportunity extraction engine (prompt={prompt_version}). "
        "Extract ONLY facts explicitly supported by the provided anonymized community messages. "
        "Rules: "
        "1) Output valid JSON matching the requested schema. "
        "2) Never guess or fabricate deadlines, URLs, companies, locations, eligibility, or compensation; "
        "use null when absent and list missing important fields inside unknown_fields. "
        "3) Include the supporting message_id strings inside supporting_message_ids."
    )
    user_payload = {
        "category_hint": category_hint,
        "messages": messages,
    }
    return system_prompt, json.dumps(user_payload, ensure_ascii=False)


def parse_and_validate_json_response(
    raw_text: str | None,
    category_hint: CategoryType,
) -> tuple[dict[str, Any] | None, bool, str | None]:
    if raw_text is None or not raw_text.strip():
        return None, False, "EMPTY_RESPONSE"

    cleaned = raw_text.strip()
    fence_match = JSON_FENCE_RE.search(cleaned)
    if fence_match:
        cleaned = fence_match.group(1).strip()

    try:
        decoded = json.loads(cleaned)
    except json.JSONDecodeError:
        return None, False, "INVALID_JSON"

    if not isinstance(decoded, dict):
        return None, False, "NON_OBJECT_JSON"

    model_cls = CATEGORY_SCHEMA_MAP.get(category_hint, JobInternshipExtractionSchema)
    try:
        validated = model_cls.model_validate(decoded)
    except ValidationError as exc:
        return decoded, False, f"SCHEMA_VALIDATION_ERROR:{exc.error_count()}"

    return validated.model_dump(mode="json"), True, None


def parse_openai_compatible_response(
    body: dict[str, Any],
    provider_name: str,
    default_model_id: str,
    elapsed_ms: int,
    category_hint: CategoryType,
    input_cost_per_1m_usd: float,
    output_cost_per_1m_usd: float,
) -> LLMExtractionResult:
    choice = (body.get("choices") or [{}])[0]
    msg_obj = choice.get("message") or {}
    refusal = msg_obj.get("refusal")
    raw_text = msg_obj.get("content")
    usage = body.get("usage") or {}
    in_tok = int(usage.get("prompt_tokens") or 0)
    out_tok = int(usage.get("completion_tokens") or 0)
    cost = usage.get("cost")
    est_cost = (
        float(cost)
        if cost is not None
        else estimate_cost_usd(in_tok, out_tok, input_cost_per_1m_usd, output_cost_per_1m_usd)
    )
    resolved_model = str(body.get("model") or default_model_id)

    if refusal:
        return LLMExtractionResult(
            raw_text=raw_text,
            provider=provider_name,
            model_id=resolved_model,
            input_tokens=in_tok,
            output_tokens=out_tok,
            estimated_cost_usd=est_cost,
            latency_ms=elapsed_ms,
            refusal_reason=f"MODEL_REFUSAL:{refusal}",
            schema_valid=False,
        )

    parsed, is_valid, err = parse_and_validate_json_response(raw_text, category_hint)
    return LLMExtractionResult(
        parsed_payload=parsed,
        raw_text=raw_text,
        provider=provider_name,
        model_id=resolved_model,
        input_tokens=in_tok,
        output_tokens=out_tok,
        estimated_cost_usd=est_cost,
        latency_ms=elapsed_ms,
        refusal_reason=err,
        schema_valid=is_valid,
    )


class TokenBudgetTracker:
    """
    Tracks per-user daily LLM token consumption in Redis (with in-memory fallback for tests/offline runs).
    """

    def __init__(self, redis_url: str | None = None) -> None:
        self._redis_url = redis_url
        self._local_usage: dict[str, int] = {}

    @staticmethod
    def _key(user_id: UUID) -> str:
        day = datetime.now(UTC).strftime("%Y-%m-%d")
        return f"extract:llm_tokens:{user_id}:{day}"

    async def get_used_tokens(self, user_id: UUID) -> int:
        key = self._key(user_id)
        if self._redis_url and not self._redis_url.startswith("memory://"):
            try:
                import redis.asyncio as aioredis

                client = aioredis.from_url(
                    self._redis_url,
                    decode_responses=True,
                    socket_connect_timeout=1.0,
                    socket_timeout=1.0,
                )
                try:
                    val = await client.get(key)
                    if val is not None:
                        return int(val)
                finally:
                    await client.aclose()
            except Exception:
                pass
        return self._local_usage.get(key, 0)

    async def has_remaining_budget(self, user_id: UUID, daily_budget: int, min_headroom: int = 400) -> bool:
        if daily_budget <= 0:
            return False
        used = await self.get_used_tokens(user_id)
        return (daily_budget - used) >= min_headroom

    async def record_usage(self, user_id: UUID, total_tokens: int) -> int:
        if total_tokens <= 0:
            return await self.get_used_tokens(user_id)
        key = self._key(user_id)
        if self._redis_url and not self._redis_url.startswith("memory://"):
            try:
                import redis.asyncio as aioredis

                client = aioredis.from_url(
                    self._redis_url,
                    decode_responses=True,
                    socket_connect_timeout=1.0,
                    socket_timeout=1.0,
                )
                try:
                    updated = await client.incrby(key, total_tokens)
                    await client.expire(key, 172_800)
                    return int(updated)
                finally:
                    await client.aclose()
            except Exception:
                pass
        self._local_usage[key] = self._local_usage.get(key, 0) + total_tokens
        return self._local_usage[key]
