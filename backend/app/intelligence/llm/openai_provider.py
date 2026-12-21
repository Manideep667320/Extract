from __future__ import annotations

import time
from typing import Any

import httpx

from app.intelligence.llm.base import (
    LLMExtractionResult,
    LLMProvider,
    build_prompts,
    parse_openai_compatible_response,
)
from app.intelligence.schemas import CategoryType


class OpenAIProvider(LLMProvider):
    BASE_URL = "https://api.openai.com/v1/chat/completions"

    def __init__(
        self,
        api_key: str,
        model_id: str = "gpt-4o-mini",
        input_cost_per_1m_usd: float = 0.15,
        output_cost_per_1m_usd: float = 0.60,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self.api_key = api_key
        self.model_id = model_id.removeprefix("openai/")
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
        headers = {
            "Authorization": f"Bearer {self.api_key}",
            "Content-Type": "application/json",
        }
        payload: dict[str, Any] = {
            "model": self.model_id,
            "temperature": 0,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
            "response_format": {
                "type": "json_schema",
                "json_schema": {
                    "name": "extract_knowledge_v1",
                    "strict": True,
                    "schema": schema,
                },
            },
        }

        started = time.perf_counter()
        try:
            async with httpx.AsyncClient(timeout=timeout_seconds, transport=self._transport) as client:
                resp = await client.post(self.BASE_URL, headers=headers, json=payload)
                resp.raise_for_status()
                body = resp.json()
        except Exception as exc:
            elapsed_ms = int((time.perf_counter() - started) * 1000)
            return LLMExtractionResult(
                provider="openai",
                model_id=self.model_id,
                latency_ms=elapsed_ms,
                refusal_reason=f"HTTP_ERROR:{exc.__class__.__name__}",
                schema_valid=False,
            )

        elapsed_ms = int((time.perf_counter() - started) * 1000)
        return parse_openai_compatible_response(
            body=body,
            provider_name="openai",
            default_model_id=self.model_id,
            elapsed_ms=elapsed_ms,
            category_hint=category_hint,
            input_cost_per_1m_usd=self.input_cost_per_1m_usd,
            output_cost_per_1m_usd=self.output_cost_per_1m_usd,
        )
