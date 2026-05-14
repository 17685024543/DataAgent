"""SQL Generate Node -- generates SQL from natural language via LLM.

Equivalent to Java SqlGenerateNode.  Supports retry with error context
when previous SQL execution or semantic consistency check failed.
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any

from config.settings import settings
from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import (
    SQL_GENERATE_NODE,
    DataAgentState,
)
from services.llm_service import call_stream
from services.prompt_loader import load_prompt

logger = logging.getLogger(__name__)


def _render(template: str, variables: dict[str, Any]) -> str:
    """Render a prompt template with ``{variable}`` single-brace substitution.

    The project prompt templates use single-brace ``{variable}`` syntax
    (inherited from Java StringTemplate).  This helper performs direct
    substitution, replacing each ``{key}`` with the corresponding value.
    """
    def _replacer(match: re.Match) -> str:
        key = match.group(1).strip()
        value = variables.get(key, "")
        return str(value) if value is not None else ""

    return re.sub(r"\{(\w+)\}", _replacer, template)


async def sql_generate_node(state: DataAgentState) -> dict[str, Any]:
    """Generate SQL for the current execution plan step.

    1. Check retry count; if max retries exceeded, return END.
    2. Get current step instruction from the plan.
    3. If retrying (sql_execute_fail or semantic_fail), use error-fixer prompt
       with previous SQL and error context.
    4. Otherwise, use the standard sql-generate prompt.
    5. Call LLM via streaming, strip markdown markers from output.

    Returns:
        On success: ``{"sql_generate_output": <cleaned_sql>, "sql_generate_count": N, "sql_regenerate_reason": ""}``
        On max retries exceeded: ``{"sql_generate_output": "__END__", "sql_generate_count": 0}``
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(SQL_GENERATE_NODE, SQL_GENERATE_NODE),
        state,
    )

    max_retries: int = settings.max_sql_retry_count
    count: int = state.get("sql_generate_count", 0)

    # ── Max retries exceeded ──────────────────────────────────────────
    if count >= max_retries:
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
            pass

        error_msg = (
            f"SQL generation retry limit reached for step {current_step}. "
            f"Max retries: {max_retries}, attempted: {count}. "
            f"Step instruction: {step_instruction}"
        )
        logger.error("SQL generation failed: %s", error_msg)
        return {
            "sql_generate_output": "__END__",
            "sql_generate_count": 0,
        }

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

    prompt_vars: dict[str, Any] = {
        "dialect": state.get("db_dialect_type", "MySQL"),
        "schema_info": state.get("table_relation_output", ""),
        "evidence": state.get("evidence", ""),
        "question": _get_canonical_query(state),
        "execution_description": step_instruction,
    }

    # Check for retry context
    raw_reason = state.get("sql_regenerate_reason", "")
    retry_reason: dict[str, Any] = {}
    if raw_reason:
        try:
            retry_reason = json.loads(raw_reason) if isinstance(raw_reason, str) else raw_reason
        except (json.JSONDecodeError, TypeError):
            retry_reason = {}

    is_retry = retry_reason.get("sqlExecuteFail", False) or retry_reason.get("semanticFail", False)

    if is_retry:
        logger.info(
            "SQL retry triggered (execute_fail=%s, semantic_fail=%s), reason: %s",
            retry_reason.get("sqlExecuteFail", False),
            retry_reason.get("semanticFail", False),
            retry_reason.get("reason", ""),
        )
        prompt_vars["error_sql"] = state.get("sql_generate_output", "")
        prompt_vars["error_message"] = retry_reason.get("reason", "")
        template = load_prompt("sql-error-fixer")
    else:
        logger.info("Generating SQL for step %d (attempt %d)", current_step, count + 1)
        template = load_prompt("new-sql-generate")

    prompt = _render(template, prompt_vars)

    # ── Call LLM (stream mode) ────────────────────────────────────────
    sql_chunks: list[str] = []
    async for chunk in call_stream(user_prompt=prompt):
        sql_chunks.append(chunk)
    raw_sql = "".join(sql_chunks)

    # Strip markdown SQL markers: ```sql ... ``` or ``` ... ```
    cleaned_sql = re.sub(r"```(?:sql)?\s*(.*?)\s*```", r"\1", raw_sql, flags=re.DOTALL).strip()
    logger.info("Generated SQL (step %d): %s", current_step, cleaned_sql[:200])

    return {
        "sql_generate_output": cleaned_sql,
        "sql_generate_count": count + 1,
        "sql_regenerate_reason": "",
    }


def _get_canonical_query(state: DataAgentState) -> str:
    """Extract canonical query from query_enhance_output or fall back to raw input."""
    query_enhance_output = state.get("query_enhance_output")
    if query_enhance_output and isinstance(query_enhance_output, dict):
        return query_enhance_output.get("canonical_query", state.get("input", ""))
    return state.get("input", "")
