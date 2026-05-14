"""Semantic Consistency Node -- validates SQL against user intent via LLM.

Equivalent to Java SemanticConsistencyNode.  Calls the LLM to check whether
the generated SQL is semantically consistent with the current execution step
instruction and the user's original query.
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import (
    SEMANTIC_CONSISTENCY_NODE,
    DataAgentState,
)
from services.llm_service import call_block
from services.prompt_loader import load_prompt

logger = logging.getLogger(__name__)


def _render(template: str, variables: dict[str, Any]) -> str:
    """Render a prompt template with ``{variable}`` single-brace substitution."""
    def _replacer(match: re.Match) -> str:
        key = match.group(1).strip()
        value = variables.get(key, "")
        return str(value) if value is not None else ""

    return re.sub(r"\{(\w+)\}", _replacer, template)


async def semantic_consistency_node(state: DataAgentState) -> dict[str, Any]:
    """Validate generated SQL against the current step instruction.

    1. Load the generated SQL from ``sql_generate_output``.
    2. Build a validation prompt from ``semantic-consistency.txt`` template.
    3. Call LLM (block mode) and check if the response starts with "不通过".
    4. On failure, populate ``sql_regenerate_reason`` for the retry loop.

    Returns:
        ``{"semantic_consistency_output": True, "sql_regenerate_reason": ""}`` if the SQL passes validation.
        ``{"semantic_consistency_output": False, "sql_regenerate_reason": "<json_string>"}``
        if validation fails.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(SEMANTIC_CONSISTENCY_NODE, SEMANTIC_CONSISTENCY_NODE),
        state,
    )

    sql: str = state.get("sql_generate_output", "")
    logger.info("Starting semantic consistency check for SQL: %s", sql[:200])

    # ── Build prompt ──────────────────────────────────────────────────
    plan_output: str = state.get("planner_output", "{}")
    current_step: int = state.get("plan_current_step", 1)

    step_instruction = ""
    try:
        plan = json.loads(plan_output)
        execution_plan = plan.get("executionPlan", [])
        if execution_plan and 0 < current_step <= len(execution_plan):
            step = execution_plan[current_step - 1]
            tool_params = step.get("toolParameters", {})
            step_instruction = tool_params.get("instruction", "") if tool_params else ""
    except (json.JSONDecodeError, TypeError, KeyError):
        logger.warning("Failed to parse planner_output for step instruction")

    template = load_prompt("semantic-consistency")
    prompt = _render(template, {
        "execution_description": step_instruction,
        "sql": sql,
        "schema_info": state.get("table_relation_output", ""),
        "user_query": _get_canonical_query(state),
        "evidence": state.get("evidence", ""),
        "dialect": state.get("db_dialect_type", "MySQL"),
    })

    # ── Call LLM (block mode) ─────────────────────────────────────────
    validation_result = await call_block(prompt)
    validation_result = validation_result.strip()
    logger.info("Semantic consistency result: %s", validation_result)

    # Check if the response starts with "不通过" (does not pass)
    is_passed = not validation_result.startswith("不通过")

    if is_passed:
        logger.info("Semantic consistency check PASSED")
        return {
            "semantic_consistency_output": True,
            "sql_regenerate_reason": "",
        }
    else:
        logger.info("Semantic consistency check FAILED: %s", validation_result)
        return {
            "semantic_consistency_output": False,
            "sql_regenerate_reason": json.dumps(
                {"reason": validation_result, "semanticFail": True, "sqlExecuteFail": False},
                ensure_ascii=False,
            ),
        }


def _get_canonical_query(state: DataAgentState) -> str:
    """Extract canonical query from query_enhance_output or fall back to raw input."""
    query_enhance_output = state.get("query_enhance_output")
    if query_enhance_output and isinstance(query_enhance_output, dict):
        return query_enhance_output.get("canonical_query", state.get("input", ""))
    return state.get("input", "")
