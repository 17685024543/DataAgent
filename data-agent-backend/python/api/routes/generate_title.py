"""Title generation endpoint for chat sessions."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter

from api.schemas import GenerateTitleRequest
from services.llm_service import call_block

logger = logging.getLogger(__name__)
router = APIRouter()


@router.post("/agent/generate-title")
async def generate_title(body: GenerateTitleRequest) -> dict[str, Any]:
    """Generate a short title for a chat session based on the first query."""
    prompt = (
        f"请根据以下用户问题生成一个简短的对话标题（不超过20个字）：\n\n"
        f"用户问题：{body.query}\n\n"
        f"只需要返回标题文本，不需要其他内容。"
    )

    try:
        title = await call_block(prompt)
        title = title.strip().strip('"').strip("'")
        if len(title) > 50:
            title = title[:50]
        return {"title": title}
    except Exception as e:
        logger.error("Failed to generate title: %s", e)
        return {"title": body.query[:20]}
