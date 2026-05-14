"""Plan Executor Dispatcher.

Routes based on the plan validation status and next node:
- Validation passed -> route to plan_next_node (SQL_GENERATE_NODE, PYTHON_GENERATE_NODE,
  REPORT_GENERATOR_NODE, HUMAN_FEEDBACK_NODE, or END)
- Validation failed and repair attempts remaining -> PLANNER_NODE (repair)
- Validation failed and max repair attempts exceeded -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import (
    DataAgentState,
    PLANNER_NODE,
)

logger = logging.getLogger(__name__)

MAX_PLAN_REPAIR_ATTEMPTS = 2


def plan_executor_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the plan validation status.

    If the plan validation passed, routes to the node specified by
    ``plan_next_node``. If validation failed, routes back to the planner
    for repair unless the maximum repair attempts have been exceeded.

    Args:
        state: Current workflow state.

    Returns:
        The next node name based on validation and repair logic.
    """
    validation_passed: bool = state.get("plan_validation_status", False)

    if validation_passed:
        logger.info("Plan validation passed. Proceeding to next step.")
        next_node: str = state.get("plan_next_node", END)
        if next_node == "END":
            logger.info("Plan execution completed successfully.")
            return END
        return next_node
    else:
        repair_count: int = state.get("plan_repair_count", 0)

        if repair_count > MAX_PLAN_REPAIR_ATTEMPTS:
            logger.error(
                "Plan repair attempts exceeded the limit of %d. Terminating execution.",
                MAX_PLAN_REPAIR_ATTEMPTS,
            )
            return END

        logger.warning(
            "Plan validation failed. Routing back to PlannerNode for repair. Attempt count: %d.",
            repair_count,
        )
        return PLANNER_NODE
