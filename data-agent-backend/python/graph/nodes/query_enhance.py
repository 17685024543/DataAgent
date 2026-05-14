"""Query Enhance Node — normalizes and expands user query with business context.

Equivalent to Java QueryEnhanceNode.  Produces a canonical query and expanded
queries by combining multi-turn history, evidence, and current time info.
"""

from __future__ import annotations

import logging
from datetime import datetime
from typing import Any

from pydantic import BaseModel, Field

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import DataAgentState, QUERY_ENHANCE_NODE
from services.llm_service import call_block
from services.output_converter import extract_json_from_response, get_format_instruction
from services.prompt_loader import render_prompt

logger = logging.getLogger(__name__)


class _QueryEnhanceOutput(BaseModel):
    """Schema for the query-enhancement LLM output."""

    canonical_query: str = Field(
        description="对用户最终意图的单一、清晰的重写，包含绝对时间和解析后的业务术语"
    )
    expanded_queries: list[str] = Field(
        description="基于完整信息的扩展问题表述",
        default_factory=list,
    )


async def query_enhance_node(state: DataAgentState) -> dict[str, Any]:
    """Normalize and expand the user query.

    1. Read ``input``, ``multi_turn_context``, and ``evidence`` from state.
    2. Build prompt using ``query-enhancement.txt`` template with current time.
    3. Call LLM and parse JSON response for ``canonical_query`` and
       ``expanded_queries``.
    4. On parse failure, fall back to ``{"canonical_query": input,
       "expanded_queries": []}``.
    5. Return ``{"query_enhance_output": <dict>}``.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(QUERY_ENHANCE_NODE, QUERY_ENHANCE_NODE),
        state,
    )

    user_input: str = state.get("input", "")
    multi_turn: str = state.get("multi_turn_context", "") or "(无)"
    evidence: str = state.get("evidence", "") or "无"

    current_time_info = datetime.now().strftime("%Y-%m-%d %H:%M:%S")

    # Build prompt
    format_instruction = get_format_instruction(_QueryEnhanceOutput)
    prompt = render_prompt(
        "query-enhancement",
        {
            "multi_turn": multi_turn,
            "latest_query": user_input,
            "evidence": evidence,
            "current_time_info": current_time_info,
            "format": format_instruction,
        },
    )
    logger.debug("Built query enhance prompt:\n%s", prompt)

    # Call LLM
    llm_response = await call_block(prompt)

    # Parse JSON response
    parsed = extract_json_from_response(llm_response)

    if parsed is None or "canonical_query" not in parsed:
        logger.warning(
            "Failed to parse query enhance JSON, using default fallback"
        )
        parsed = {
            "canonical_query": user_input,
            "expanded_queries": [],
        }

    logger.info(
        "Query enhance result: canonical_query=%s, expanded_queries=%s",
        parsed.get("canonical_query", ""),
        parsed.get("expanded_queries", []),
    )

    return {"query_enhance_output": parsed}
