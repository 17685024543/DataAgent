"""SQL Execute Node -- executes generated SQL against the configured datasource.

Equivalent to Java SqlExecuteNode.  Runs the SQL query, formats the result
as a table string, and accumulates results keyed by step number.  On failure,
sets ``sql_regenerate_reason`` so the sql_generate node can retry.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import (
    SQL_EXECUTE_NODE,
    DataAgentState,
)
from services import datasource_connector

logger = logging.getLogger(__name__)


async def sql_execute_node(state: DataAgentState) -> dict[str, Any]:
    """Execute the generated SQL query and store the result.

    1. Get SQL from ``sql_generate_output`` and agent ID from state.
    2. Look up the active datasource config for this agent.
    3. Execute SQL via ``datasource_connector.execute_sql``.
    4. Format result as a readable string (column headers + rows).
    5. Accumulate the result in ``sql_execute_output`` keyed by ``step_N``.
    6. Append raw row data to ``sql_result_list_memory``.

    On SQL execution error, sets ``sql_regenerate_reason`` with the error
    message so that the sql_generate node can retry with error context.

    Returns:
        On success:
        ``{"sql_execute_output": {step_N: result_str}, "sql_result_list_memory": [...], "sql_regenerate_reason": "", "plan_current_step": N+1, "sql_generate_count": 0}``

        On failure:
        ``{"sql_regenerate_reason": "<json_string_with_error>"}``
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(SQL_EXECUTE_NODE, SQL_EXECUTE_NODE),
        state,
    )

    sql_query: str = state.get("sql_generate_output", "")
    current_step: int = state.get("plan_current_step", 1)
    agent_id_raw: str = state.get("agent_id", "")

    logger.info("Executing SQL for step %d: %s", current_step, sql_query[:200])

    if not agent_id_raw:
        error_msg = "Agent ID is missing from state, cannot execute SQL."
        logger.error(error_msg)
        return {
            "sql_regenerate_reason": json.dumps(
                {"reason": error_msg, "sqlExecuteFail": True, "semanticFail": False},
                ensure_ascii=False,
            ),
        }

    agent_id = int(agent_id_raw)

    # ── Get datasource config ─────────────────────────────────────────
    config = datasource_connector.get_agent_datasource_config(agent_id)
    if config is None:
        error_msg = f"No active datasource configured for agent {agent_id}."
        logger.error(error_msg)
        return {
            "sql_regenerate_reason": json.dumps(
                {"reason": error_msg, "sqlExecuteFail": True, "semanticFail": False},
                ensure_ascii=False,
            ),
        }

    # ── Execute SQL ───────────────────────────────────────────────────
    try:
        result = datasource_connector.execute_sql(config, sql_query)
    except Exception as exc:
        error_msg = f"SQL execution raised an exception: {exc}"
        logger.error("SQL execution failed for step %d: %s", current_step, exc)
        return {
            "sql_regenerate_reason": json.dumps(
                {"reason": error_msg, "sqlExecuteFail": True, "semanticFail": False},
                ensure_ascii=False,
            ),
        }

    # ── Handle execution errors returned in result dict ───────────────
    if result.get("error"):
        error_msg = result["error"]
        logger.error("SQL execution error for step %d: %s", current_step, error_msg)
        return {
            "sql_regenerate_reason": json.dumps(
                {"reason": error_msg, "sqlExecuteFail": True, "semanticFail": False},
                ensure_ascii=False,
            ),
        }

    # ── Format result as readable string ──────────────────────────────
    columns: list[str] = result.get("columns", [])
    data: list[dict[str, Any]] = result.get("data", [])
    truncated: bool = result.get("truncated", False)

    result_str = _format_result_as_string(columns, data, truncated)
    logger.info(
        "SQL execution successful for step %d: %d rows returned (truncated=%s)",
        current_step,
        len(data),
        truncated,
    )

    # ── Accumulate results ────────────────────────────────────────────
    existing_results: dict[str, str] = state.get("sql_execute_output", {})
    updated_results = dict(existing_results)
    updated_results[f"step_{current_step}"] = result_str

    existing_memory: list[dict[str, Any]] = state.get("sql_result_list_memory", [])
    updated_memory = list(existing_memory)
    updated_memory.extend(data)

    return {
        "sql_execute_output": updated_results,
        "sql_result_list_memory": updated_memory,
        "sql_regenerate_reason": "",
        "plan_current_step": current_step + 1,
        "sql_generate_count": 0,
    }


def _format_result_as_string(
    columns: list[str],
    data: list[dict[str, Any]],
    truncated: bool,
) -> str:
    """Format SQL query result as a readable table string.

    Produces a Markdown-style table with column headers and row data,
    similar to how a CLI SQL client would display results.
    """
    if not columns:
        return "(empty result set)"

    # Header row
    header = " | ".join(columns)
    separator = " | ".join("---" for _ in columns)
    lines = [header, separator]

    # Data rows
    for row in data:
        values = [str(row.get(col, "")) for col in columns]
        lines.append(" | ".join(values))

    if truncated:
        lines.append(f"\n(result truncated, showing first {len(data)} rows)")

    return "\n".join(lines)
