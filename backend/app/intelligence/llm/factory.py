from __future__ import annotations

from app.core.config import Settings, get_settings
from app.intelligence.llm.base import LLMProvider
from app.intelligence.llm.gemini import GeminiProvider
from app.intelligence.llm.openai_provider import OpenAIProvider
from app.intelligence.llm.openrouter import OpenRouterProvider


def get_llm_provider(settings: Settings | None = None) -> LLMProvider | None:
    cfg = settings or get_settings()
    provider_name = cfg.llm_provider.strip().lower()

    if provider_name == "openrouter" and cfg.openrouter_api_key:
        return OpenRouterProvider(
            api_key=cfg.openrouter_api_key,
            model_id=cfg.llm_model_id,
            site_url=cfg.openrouter_site_url,
            app_name=cfg.openrouter_app_name,
            input_cost_per_1m_usd=cfg.llm_input_cost_per_1m_usd,
            output_cost_per_1m_usd=cfg.llm_output_cost_per_1m_usd,
        )
    if provider_name == "gemini" and cfg.gemini_api_key:
        return GeminiProvider(
            api_key=cfg.gemini_api_key,
            model_id=cfg.llm_model_id,
            input_cost_per_1m_usd=cfg.llm_input_cost_per_1m_usd,
            output_cost_per_1m_usd=cfg.llm_output_cost_per_1m_usd,
        )
    if provider_name == "openai" and cfg.openai_api_key:
        return OpenAIProvider(
            api_key=cfg.openai_api_key,
            model_id=cfg.llm_model_id,
            input_cost_per_1m_usd=cfg.llm_input_cost_per_1m_usd,
            output_cost_per_1m_usd=cfg.llm_output_cost_per_1m_usd,
        )
    return None
