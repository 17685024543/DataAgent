"""SQL Execute Dispatcher.

Routes based on the SQL execution result:
- Execution failed (sql_regenerate_reason indicates failure) -> SQL_GENERATE_NODE (retry)
- Execution succeeded -> PLAN_EXECUTOR_NODE (proceed to next plan step)
"""

from __future__ import annotations

import json
import logging

from graph.state import DataAgentState, PLAN_EXECUTOR_NODE, SQL_GENERATE_NODE

logger = logging.getLogger(__name__)


def sql_execute_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the SQL execution result.

    Reads ``sql_regenerate_reason`` from state. If it contains a non-empty
    reason with ``sqlExecuteFail`` set to true, routes back to SQL generation.
    Otherwise, proceeds to the plan executor.

    The ``sql_regenerate_reason`` is a JSON string with the structure:
    ``{"reason": str, "semanticFail": bool, "sqlExecuteFail": bool}``

    On successful execution, also increments ``plan_current_step``.

    Args:
        state: Current workflow state.

    Returns:
        ``SQL_GENERATE_NODE`` on failure, ``PLAN_EXECUTOR_NODE`` on success.
    """
    raw_reason: str | None = state.get("sql_regenerate_reason")

    # Parse the regenerate reason to check for execution failure
    if raw_reason is not None and raw_reason.strip() != "":
        try:
            reason_data = json.loads(raw_reason) if isinstance(raw_reason, str) else raw_reason
        except (json.JSONDecodeError, TypeError):
            reason_data = {}

        sql_execute_fail = False
        if isinstance(reason_data, dict):
            sql_execute_fail = reason_data.get("sqlExecuteFail", False)

        if sql_execute_fail:
            logger.warning("SQL execution failed, routing back to SQL generation for retry")
            return SQL_GENERATE_NODE

    # SQL execution succeeded, move to next plan step
    logger.info("SQL execution succeeded, returning to PlanExecutorNode")
    return PLAN_EXECUTOR_NODE
