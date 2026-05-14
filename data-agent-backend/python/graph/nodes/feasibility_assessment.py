"""Feasibility Assessment Node -- evaluates whether the user query is answerable.

Equivalent to Java FeasibilityAssessmentNode. Classifies queries as:
- 数据分析 (Data Analysis) -- query is feasible
- 需要澄清 (Needs Clarification) -- missing key information
- 自由闲聊 (Free Chat) -- unrelated to data
"""

from __future__ import annotations

import json
import logging
from typing import Any

from graph.nodes.node_logging import log_node_entry
from graph.state import (
    EVIDENCE,
    FEASIBILITY_ASSESSMENT_NODE,
    FEASIBILITY_ASSESSMENT_OUTPUT,
    INPUT,
    MULTI_TURN_CONTEXT,
    QUERY_ENHANCE_OUTPUT,
    TABLE_RELATION_OUTPUT,
    DataAgentState,
)
from services.llm_service import call_block
from services.prompt_loader import render_prompt

logger = logging.getLogger(__name__)


def _get_canonical_query(state: DataAgentState) -> str:
    """Extract canonical query from state, falling back to raw input."""
    qe = state.get(QUERY_ENHANCE_OUTPUT)
    if qe and isinstance(qe, dict) and qe.get("canonical_query"):
        return qe["canonical_query"]
    return state.get(INPUT, "")


def _build_schema_prompt(schema_json: str) -> str:
    """Build a readable schema prompt from the schema JSON string (table_relation_output).

    Mirrors Java PromptHelper.buildMixMacSqlDbPrompt() output format.
    """
    if not schema_json:
        return ""

    try:
        schema = json.loads(schema_json)
    except (json.JSONDecodeError, TypeError):
        return schema_json

    parts: list[str] = []
    db_name = schema.get("name", "")
    if db_name:
        parts.append(f"【DB_ID】 {db_name}")

    for table in schema.get("table", []):
        tname = table.get("name", "")
        tdesc = table.get("description", "")
        header = f"# Table: {tname}"
        if tdesc and tdesc != tname:
            header += f", {tdesc}"
        parts.append(header)
        parts.append("[")

        col_lines: list[str] = []
        pks = set(table.get("primaryKeys", []))
        for col in table.get("column", []):
            line = "("
            line += col.get("name", "")
            col_type = (col.get("type") or "").upper()
            if col_type:
                line += f":{col_type}"
            cdesc = col.get("description", "")
            if cdesc and cdesc != col.get("name", ""):
                line += f", {cdesc}"
            if col.get("name") in pks:
                line += ", Primary Key"
            data = col.get("data", [])
            if data and col.get("name") != "id":
                examples = data[:3]
                line += f", Examples: [{','.join(str(d) for d in examples)}]"
            line += ")"
            col_lines.append(line)

        parts.append(",\n".join(col_lines))
        parts.append("]")

    fks = schema.get("foreignKeys", [])
    if fks:
        parts.append("【Foreign keys】")
        parts.append("\n".join(fks))

    return "\n".join(parts)


async def feasibility_assessment_node(state: DataAgentState) -> dict[str, Any]:
    """Feasibility assessment node: evaluate if the user query can be answered.

    Equivalent to Java FeasibilityAssessmentNode.apply().
    """
    log_node_entry("FeasibilityAssessmentNode", state)

    canonical_query = _get_canonical_query(state)
    schema_json = state.get(TABLE_RELATION_OUTPUT, "")
    evidence = state.get(EVIDENCE, "")
    multi_turn = state.get(MULTI_TURN_CONTEXT, "(无)")

    logger.info(
        "[%s] Assessing feasibility for query: %s",
        FEASIBILITY_ASSESSMENT_NODE, canonical_query[:100],
    )

    # Build the recalled schema prompt from the schema JSON
    recalled_schema = _build_schema_prompt(schema_json)

    # Render the feasibility assessment prompt template
    prompt = render_prompt("feasibility-assessment", {
        "canonical_query": canonical_query or "",
        "recalled_schema": recalled_schema,
        "evidence": evidence or "",
        "multi_turn": multi_turn or "(无)",
    })

    logger.debug("Feasibility assessment prompt built, calling LLM")

    # Call LLM
    response = await call_block(user_prompt=prompt)
    assessment_result = response.strip()

    logger.info(
        "[%s] Feasibility assessment result: %s",
        FEASIBILITY_ASSESSMENT_NODE, assessment_result[:200],
    )

    return {FEASIBILITY_ASSESSMENT_OUTPUT: assessment_result}
