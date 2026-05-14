"""Human Feedback Dispatcher.

Routes based on the human feedback state:
- Waiting for feedback ("WAIT_FOR_FEEDBACK") -> END (interrupt/pause)
- Next node is PLANNER_NODE -> PLANNER_NODE
- Next node is PLAN_EXECUTOR_NODE -> PLAN_EXECUTOR_NODE
- Otherwise -> the specified next node, or END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, PLAN_EXECUTOR_NODE, PLANNER_NODE

logger = logging.getLogger(__name__)

WAIT_FOR_FEEDBACK = "WAIT_FOR_FEEDBACK"


def human_feedback_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the human feedback state.

    When the workflow is waiting for human feedback, returns END to pause
    the graph execution. Once feedback is received, routes to the node
    specified in ``human_next_node``.

    Args:
        state: Current workflow state.

    Returns:
        ``END`` if waiting for feedback, otherwise the specified next node.
    """
    next_node: str = state.get("human_next_node", END)

    if next_node == WAIT_FOR_FEEDBACK:
        logger.info("Waiting for human feedback, pausing flow")
        return END

    if next_node in (PLANNER_NODE, PLAN_EXECUTOR_NODE):
        logger.info("Human feedback received, routing to %s", next_node)
        return next_node

    logger.info("Human feedback next node: %s", next_node)
    return next_node
