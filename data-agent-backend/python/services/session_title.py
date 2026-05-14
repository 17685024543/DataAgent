"""Async session title generation service.

Generates a short title from the user's first message via LLM,
with a 15-second timeout and fallback to the first 20 characters.
Equivalent to Java SessionTitleService.
"""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from services.llm_service import call_block

logger = logging.getLogger(__name__)

_DEFAULT_TITLE = "新会话"
_TIMEOUT_SECONDS = 15
_TITLE_MAX_LENGTH = 20

_SYSTEM_PROMPT = (
    "你是一名对话助手，请根据用户的第一条输入生成不超过20个字的会话标题。\n"
    "使用中文输出，避免使用标点或引号，仅保留核心主题。"
)

# Track in-progress generations per session to avoid duplicates
_running_tasks: set[str] = set()
_running_lock = asyncio.Lock()


def _normalize_title(raw: str | None) -> str | None:
    """Strip newlines, quotes, and truncate to ``_TITLE_MAX_LENGTH`` chars."""
    if not raw:
        return None
    sanitized = raw.replace("\r", " ").replace("\n", " ").replace('"', "").replace('"', "").replace('"', "")
    sanitized = sanitized.strip()
    if len(sanitized) > _TITLE_MAX_LENGTH:
        sanitized = sanitized[:_TITLE_MAX_LENGTH]
    return sanitized or None


def _fallback_title(user_message: str) -> str:
    """Build a fallback title from the first 20 characters of the user message."""
    text = " ".join(user_message.split()).strip()
    if len(text) > _TITLE_MAX_LENGTH:
        text = text[:_TITLE_MAX_LENGTH]
    return text if text else _DEFAULT_TITLE


async def _request_summary(user_message: str) -> str | None:
    """Call the LLM to generate a short title.

    Returns ``None`` if the call fails or times out.
    """
    user_prompt = f"用户输入：{user_message}"
    try:
        result = await asyncio.wait_for(
            call_block(user_prompt, system_prompt=_SYSTEM_PROMPT),
            timeout=_TIMEOUT_SECONDS,
        )
        return result
    except asyncio.TimeoutError:
        logger.warning("LLM title generation timed out after %ds", _TIMEOUT_SECONDS)
    except Exception:
        logger.warning("LLM title generation failed", exc_info=True)
    return None


async def generate_session_title(
    session_id: str,
    user_message: str,
    *,
    session_updater: Any | None = None,
    event_publisher: Any | None = None,
    agent_id: int | None = None,
) -> str:
    """Generate a session title and optionally persist it.

    Parameters
    ----------
    session_id:
        The session identifier.
    user_message:
        The user's first message.
    session_updater:
        Optional callable ``session_updater(session_id, title)`` to persist the
        title in the database.
    event_publisher:
        Optional callable ``event_publisher(agent_id, session_id, title)`` to
        push a title-update SSE event.
    agent_id:
        Agent identifier, forwarded to the event publisher.

    Returns
    -------
    str
        The generated (or fallback) title.
    """
    if not session_id or not user_message:
        return _DEFAULT_TITLE

    # Concurrency guard: skip if another generation is already running
    async with _running_lock:
        if session_id in _running_tasks:
            logger.debug("Title generation already in progress for session %s", session_id)
            return _DEFAULT_TITLE
        _running_tasks.add(session_id)

    try:
        raw = await _request_summary(user_message)
        title = _normalize_title(raw)
        if title is None:
            title = _fallback_title(user_message)

        # Persist if a updater is provided
        if session_updater is not None:
            try:
                result = session_updater(session_id, title)
                if asyncio.iscoroutine(result):
                    await result
            except Exception:
                logger.warning("Failed to persist title for session %s", session_id, exc_info=True)

        # Push SSE event if a publisher is provided
        if event_publisher is not None and agent_id is not None:
            try:
                result = event_publisher(agent_id, session_id, title)
                if asyncio.iscoroutine(result):
                    await result
            except Exception:
                logger.warning("Failed to publish title event for session %s", session_id, exc_info=True)

        logger.info("Generated session title '%s' for session %s", title, session_id)
        return title
    except Exception:
        logger.error("Unexpected error generating title for session %s", session_id, exc_info=True)
        return _fallback_title(user_message)
    finally:
        async with _running_lock:
            _running_tasks.discard(session_id)
