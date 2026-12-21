import json

import httpx

from app.core.config import Settings
from app.intelligence.llm.factory import get_llm_provider
from app.intelligence.llm.gemini import GeminiProvider
from app.intelligence.llm.openai_provider import OpenAIProvider
from app.intelligence.llm.openrouter import OpenRouterProvider
from app.intelligence.schemas import get_json_schema_for_category


async def test_openrouter_provider_handles_schema_fallback_and_cost():
    calls: list[dict] = []

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        calls.append(body)
        if len(calls) == 1:
            return httpx.Response(400, json={"error": "json_schema unsupported on upstream"})
        return httpx.Response(
            200,
            json={
                "model": "google/gemini-2.0-flash-001",
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "organization": "Acme",
                                    "role": "AI Intern",
                                    "employment_type": "INTERNSHIP",
                                    "eligibility": None,
                                    "skills": ["python"],
                                    "compensation": None,
                                    "location": "Remote",
                                    "application_url": "https://acme.ai/jobs",
                                    "deadline_iso": None,
                                    "summary": "AI Intern role at Acme.",
                                    "unknown_fields": ["deadline_iso"],
                                    "supporting_message_ids": ["m1"],
                                }
                            )
                        }
                    }
                ],
                "usage": {"prompt_tokens": 300, "completion_tokens": 120},
            },
        )

    provider = OpenRouterProvider(
        api_key="test-key",
        transport=httpx.MockTransport(handler),
    )
    schema = get_json_schema_for_category("JOB_INTERNSHIP")
    res = await provider.extract(
        messages=[{"message_id": "m1", "sender_alias": "Sender_1", "text": "AI Intern at Acme"}],
        schema=schema,
        prompt_version="extract-v1.0",
        category_hint="JOB_INTERNSHIP",
    )

    assert len(calls) == 2
    assert calls[0]["response_format"]["type"] == "json_schema"
    assert calls[1]["response_format"]["type"] == "json_object"
    assert res.schema_valid is True
    assert res.parsed_payload["organization"] == "Acme"
    assert res.input_tokens == 300
    assert res.output_tokens == 120
    assert res.estimated_cost_usd > 0


async def test_gemini_provider_normalizes_schema_and_parses_response():
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["headers"] = dict(request.headers)
        captured["body"] = json.loads(request.content.decode("utf-8"))
        return httpx.Response(
            200,
            json={
                "candidates": [
                    {
                        "content": {
                            "parts": [
                                {
                                    "text": json.dumps(
                                        {
                                            "event_name": "BuildFest 2026",
                                            "organizer": "GDG",
                                            "event_type": "HACKATHON",
                                            "start_date_iso": None,
                                            "end_date_iso": None,
                                            "registration_deadline_iso": "2026-12-25T23:59:00Z",
                                            "location_or_mode": "Online",
                                            "registration_url": "https://devfolio.co/buildfest",
                                            "eligibility": None,
                                            "summary": "BuildFest online hackathon",
                                            "unknown_fields": ["start_date_iso"],
                                            "supporting_message_ids": ["m2"],
                                        }
                                    )
                                }
                            ]
                        }
                    }
                ],
                "usageMetadata": {"promptTokenCount": 180, "candidatesTokenCount": 90},
            },
        )

    provider = GeminiProvider(
        api_key="gem-key",
        model_id="google/gemini-2.0-flash",
        transport=httpx.MockTransport(handler),
    )
    schema = get_json_schema_for_category("HACKATHON_EVENT")
    res = await provider.extract(
        messages=[{"message_id": "m2", "sender_alias": "Sender_1", "text": "BuildFest hackathon"}],
        schema=schema,
        prompt_version="extract-v1.0",
        category_hint="HACKATHON_EVENT",
    )

    assert captured["headers"]["x-goog-api-key"] == "gem-key"
    gen_schema = captured["body"]["generationConfig"]["responseSchema"]
    assert "additionalProperties" not in gen_schema
    assert res.schema_valid is True
    assert res.parsed_payload["event_name"] == "BuildFest 2026"


async def test_openai_provider_and_factory_selection():
    def handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "model": "gpt-4o-mini",
                "choices": [{"message": {"refusal": "Policy refusal", "content": None}}],
                "usage": {"prompt_tokens": 50, "completion_tokens": 10},
            },
        )

    provider = OpenAIProvider(api_key="oa-key", transport=httpx.MockTransport(handler))
    schema = get_json_schema_for_category("JOB_INTERNSHIP")
    assert set(schema["required"]) == set(schema["properties"].keys())
    res = await provider.extract(
        messages=[{"message_id": "m3", "sender_alias": "Sender_1", "text": "hi"}],
        schema=schema,
        prompt_version="extract-v1.0",
    )
    assert res.schema_valid is False
    assert res.refusal_reason == "MODEL_REFUSAL:Policy refusal"

    assert get_llm_provider(Settings(llm_provider="openrouter", openrouter_api_key=None)) is None
    assert isinstance(get_llm_provider(Settings(llm_provider="openrouter", openrouter_api_key="k")), OpenRouterProvider)
    assert isinstance(get_llm_provider(Settings(llm_provider="gemini", gemini_api_key="k")), GeminiProvider)
    assert isinstance(get_llm_provider(Settings(llm_provider="openai", openai_api_key="k")), OpenAIProvider)
