import logging
import time
from collections import defaultdict
from typing import Protocol

import redis.asyncio as aioredis
from fastapi import HTTPException, status

from app.core.config import get_settings

logger = logging.getLogger(__name__)


class RateLimiter(Protocol):
    async def check_limit(self, key: str, limit_per_min: int) -> None:
        ...


class InMemoryRateLimiter:
    """Thread/async-local fixed-window limiter for tests or Redis-unavailable fallback."""

    def __init__(self) -> None:
        self._buckets: dict[str, tuple[int, int]] = defaultdict(lambda: (0, 0))

    async def check_limit(self, key: str, limit_per_min: int) -> None:
        window = int(time.time() // 60)
        prev_window, count = self._buckets[key]
        if prev_window != window:
            count = 0
        count += 1
        self._buckets[key] = (window, count)
        if count > limit_per_min:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                headers={"Retry-After": "60"},
                detail={"code": "RATE_LIMIT_EXCEEDED", "message": "Too many requests; retry shortly."},
            )


class RedisRateLimiter:
    """Per-user minute-bucket limiter backed by Redis with safe in-memory fallback."""

    def __init__(self, redis_url: str) -> None:
        self._redis = aioredis.from_url(
            redis_url,
            decode_responses=True,
            socket_connect_timeout=1.0,
            socket_timeout=1.0,
        )
        self._fallback = InMemoryRateLimiter()

    async def check_limit(self, key: str, limit_per_min: int) -> None:
        window = int(time.time() // 60)
        redis_key = f"rl:{key}:{window}"
        try:
            current = await self._redis.incr(redis_key)
            if current == 1:
                await self._redis.expire(redis_key, 65)
            if current > limit_per_min:
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    headers={"Retry-After": "60"},
                    detail={"code": "RATE_LIMIT_EXCEEDED", "message": "Too many requests; retry shortly."},
                )
        except HTTPException:
            raise
        except Exception as exc:
            logger.warning("Redis rate limiter fallback activated: %s", exc.__class__.__name__)
            await self._fallback.check_limit(key, limit_per_min)


_rate_limiter: RateLimiter | None = None


def get_rate_limiter() -> RateLimiter:
    global _rate_limiter
    if _rate_limiter is None:
        settings = get_settings()
        if not settings.redis_url or settings.redis_url.startswith("memory://"):
            _rate_limiter = InMemoryRateLimiter()
        else:
            _rate_limiter = RedisRateLimiter(settings.redis_url)
    return _rate_limiter
