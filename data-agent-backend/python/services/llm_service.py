"""LLM service abstraction supporting stream and block modes."""

from __future__ import annotations

import logging
from collections.abc import AsyncGenerator
from typing import Any

from langchain_core.messages import AIMessage, BaseMessage, HumanMessage, SystemMessage
from langchain_openai import ChatOpenAI

from services.model_registry import model_registry

logger = logging.getLogger(__name__)


def _build_messages(
    system_prompt: str | None,
    user_prompt: str,
    history: list[dict[str, str]] | None = None,
) -> list[BaseMessage]:
    messages: list[BaseMessage] = []
    if system_prompt:
        messages.append(SystemMessage(content=system_prompt))
    if history:
        for msg in history:
            role = msg.get("role", "user")
            content = msg.get("content", "")
            if role == "system":
                messages.append(SystemMessage(content=content))
            elif role == "assistant":
                messages.append(AIMessage(content=content))
            else:
                messages.append(HumanMessage(content=content))
    messages.append(HumanMessage(content=user_prompt))
    return messages


async def call_stream(
    user_prompt: str,
    system_prompt: str | None = None,
    history: list[dict[str, str]] | None = None,
) -> AsyncGenerator[str, None]:
    """Stream LLM response as an async generator of text chunks."""
    model = model_registry.get_chat_model()
    messages = _build_messages(system_prompt, user_prompt, history)
    logger.info("LLM stream call started, messages=%d", len(messages))
    logger.debug("System prompt: %s", system_prompt[:200] if system_prompt else "None")

    chunk_count = 0
    try:
        async for chunk in model.astream(messages):
            if chunk.content:
                chunk_count += 1
                yield chunk.content
    except Exception as e:
        logger.error("LLM stream call failed: %s", e, exc_info=True)
        raise
    finally:
        logger.info("LLM stream call finished, chunks=%d", chunk_count)


async def call_block(
    user_prompt: str,
    system_prompt: str | None = None,
    history: list[dict[str, str]] | None = None,
) -> str:
    """Call LLM and return the complete response as a single string."""
    model = model_registry.get_chat_model()
    messages = _build_messages(system_prompt, user_prompt, history)
    logger.info("LLM block call started, messages=%d", len(messages))
    logger.debug("System prompt: %s", system_prompt[:200] if system_prompt else "None")

    try:
        result = await model.ainvoke(messages)
        logger.info("LLM block call completed, response_length=%d", len(result.content))
        return result.content
    except Exception as e:
        logger.error("LLM block call failed: %s", e, exc_info=True)
        raise


async def call_structured(
    user_prompt: str,
    system_prompt: str | None = None,
    history: list[dict[str, str]] | None = None,
    *,
    schema: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Call LLM with structured output (JSON mode). Returns parsed dict."""
    model = model_registry.get_chat_model()
    if schema:
        model = model.with_structured_output(schema)
    messages = _build_messages(system_prompt, user_prompt, history)
    logger.info("LLM structured call started, messages=%d, has_schema=%s", len(messages), schema is not None)
    logger.debug("System prompt: %s", system_prompt[:200] if system_prompt else "None")

    try:
        result = await model.ainvoke(messages)
        if isinstance(result, dict):
            logger.info("LLM structured call completed, keys=%s", list(result.keys()))
            return result
        logger.info("LLM structured call completed, response_length=%d", len(result.content))
        return {"content": result.content}
    except Exception as e:
        logger.error("LLM structured call failed: %s", e, exc_info=True)
        raise


def get_chat_model() -> ChatOpenAI:
    """Get the current chat model instance."""
    return model_registry.get_chat_model()
