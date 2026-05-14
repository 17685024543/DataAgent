"""Intent Recognition Node — classifies user input as chat or data analysis request.

Equivalent to Java IntentRecognitionNode.  This is the first node in the workflow.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from pydantic import BaseModel, Field

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import DataAgentState, INTENT_RECOGNITION_NODE
from services.llm_service import call_block
from services.output_converter import extract_json_from_response, get_format_instruction
from services.prompt_loader import render_prompt

logger = logging.getLogger(__name__)


class _IntentRecognitionOutput(BaseModel):
    """Schema used only to generate the JSON format instruction for the LLM."""

    classification: str = Field(
        description="意图分类结果，值为：《闲聊或无关指令》或《可能的数据分析请求》"
    )


async def intent_recognition_node(state: DataAgentState) -> dict[str, Any]:
    """Classify user intent as chat or data analysis request.

    Reads ``input`` and ``multi_turn_context`` from state, calls the LLM with
    the ``intent-recognition`` prompt template, parses the JSON response, and
    returns the result as a JSON string stored under
    ``intent_recognition_output``.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(INTENT_RECOGNITION_NODE, INTENT_RECOGNITION_NODE),
        state,
    )

    user_input: str = state.get("input", "")
    multi_turn: str = state.get("multi_turn_context", "") or "(无)"

    # Build prompt
    format_instruction = get_format_instruction(_IntentRecognitionOutput)
    prompt = render_prompt(
        "intent-recognition",
        {
            "multi_turn": multi_turn,
            "latest_query": user_input,
            "format": format_instruction,
        },
    )
    logger.debug("Built intent recognition prompt:\n%s", prompt)

    # Call LLM (block mode)
    llm_response = await call_block(prompt)

    # Parse JSON from response
    parsed = extract_json_from_response(llm_response)
    if parsed is None:
        logger.warning(
            "Failed to parse intent recognition JSON from LLM response, "
            "defaulting to data analysis request"
        )
        parsed = {"classification": "《可能的数据分析请求》"}

    result_json = json.dumps(parsed, ensure_ascii=False)
    logger.info("Intent recognition result: %s", result_json)

    return {"intent_recognition_output": result_json}
