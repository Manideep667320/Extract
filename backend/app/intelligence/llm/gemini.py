from __future__ import annotations

import time
from typing import Any

import httpx

from app.intelligence.llm.base import (
    LLMExtractionResult,
    LLMProvider,
    build_prompts,
    estimate_cost_usd,
    parse_and_validate_json_response,
)
from app.intelligence.schemas import CategoryType


def _to_gemini_response_schema(schema: dict[str, Any]) -> dict[str, Any]:
    """Strip Pydantic JSON schema keys not accepted by Gemini's responseSchema subset."""
    disallowed = {"$defs", "$schema", "additionalProperties", "title", "default"}

    def _clean(node: Any) -> Any:
        if isinstance(node, dict):
            if "anyOf" in node and isinstance(node["anyOf"], list):
                non_null = [item for item in node["anyOf"] if item.get("type") != "null"]
                if len(non_null) == 1:
                    merged = _clean(non_null[0])
                    merged["nullable"] = True
                    return merged
            out = {}
            for k, v in node.items():
                if k in disallowed:
                    continue
                out[k] = _clean(v)
            return out
        if isinstance(node, list):
            return [_clean(i) for i in node]
        return node

    return _clean(schema)


class GeminiProvider(LLMProvider):
    ENDPOINT_TMPL = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"

    def __init__(
        self,
        api_key: str,
        model_id: str = "gemini-2.0-flash",
        input_cost_per_1m_usd: float = 0.10,
        output_cost_per_1m_usd: float = 0.40,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self.api_key = api_key
        # Normalize OpenRouter prefix if caller left google/ prefix
        self.model_id = model_id.removeprefix("google/")
        self.input_cost_per_1m_usd = input_cost_per_1m_usd
        self.output_cost_per_1m_usd = output_cost_per_1m_usd
        self._transport = transport

    async def extract(
        self,
        messages: list[dict[str, Any]],
        schema: dict[str, Any],
        prompt_version: str,
        timeout_seconds: float = 30.0,
        category_hint: CategoryType = "JOB_INTERNSHIP",
    ) -> LLMExtractionResult:
        system_prompt, user_prompt = build_prompts(messages, prompt_version, category_hint)
        url = self.ENDPOINT_TMPL.format(model=self.model_id)
        headers = {
            "x-goog-api-key": self.api_key,
            "Content-Type": "application/json",
        }
        payload: dict[str, Any] = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [{"role": "user", "parts": [{"text": user_prompt}]}],
            "generationConfig": {
                "temperature": 0.0,
                "responseMimeType": "application/json",
                "responseSchema": _to_gemini_response_schema(schema),
            },
        }

        started = time.perf_counter()
        try:
            async with httpx.AsyncClient(timeout=timeout_seconds, transport=self._transport) as client:
                resp = await client.post(url, headers=headers, json=payload)
                resp.raise_for_status()
                body = resp.json()
        except Exception as exc:
            elapsed_ms = int((time.perf_counter() - started) * 1000)
            return LLMExtractionResult(
                provider="gemini",
                model_id=self.model_id,
                latency_ms=elapsed_ms,
                refusal_reason=f"HTTP_ERROR:{exc.__class__.__name__}",
                schema_valid=False,
            )

        elapsed_ms = int((time.perf_counter() - started) * 1000)
        usage = body.get("usageMetadata") or {}
        in_tok = int(usage.get("promptTokenCount") or 0)
        out_tok = int(usage.get("candidatesTokenCount") or 0)
        est_cost = estimate_cost_usd(in_tok, out_tok, self.input_cost_per_1m_usd, self.output_cost_per_1m_usd)

        candidates = body.get("candidates") or []
        if not candidates:
            block_reason = (body.get("promptFeedback") or {}).get("blockReason") or "NO_CANDIDATES"
            return LLMExtractionResult(
                provider="gemini",
                model_id=self.model_id,
                input_tokens=in_tok,
                output_tokens=out_tok,
                estimated_cost_usd=est_cost,
                latency_ms=elapsed_ms,
                refusal_reason=f"GEMINI_BLOCKED:{block_reason}",
                schema_valid=False,
            )

        parts = (candidates[0].get("content") or {}).get("parts") or []
        raw_text = "".join(p.get("text", "") for p in parts if isinstance(p, dict))
        parsed, is_valid, err = parse_and_validate_json_response(raw_text, category_hint)
        return LLMExtractionResult(
            parsed_payload=parsed,
            raw_text=raw_text,
            provider="gemini",
            model_id=self.model_id,
            input_tokens=in_tok,
            output_tokens=out_tok,
            estimated_cost_usd=est_cost,
            latency_ms=elapsed_ms,
            refusal_reason=err,
            schema_valid=is_valid,
        )
