"""Feasibility Assessment Dispatcher.

Routes based on the feasibility assessment output:
- Contains "数据分析" requirement type -> PLANNER_NODE
- Otherwise -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, PLANNER_NODE

logger = logging.getLogger(__name__)


def feasibility_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the feasibility assessment output.

    The feasibility assessment output is a structured text containing the
    requirement type. If it indicates "数据分析" (data analysis), the flow
    proceeds to the planner node.

    Args:
        state: Current workflow state.

    Returns:
        ``PLANNER_NODE`` if requirement type is data analysis, ``END`` otherwise.
    """
    value: str | None = state.get("feasibility_assessment_output")

    if value is not None and "【需求类型】：《数据分析》" in value:
        logger.info("Requirement type is data analysis, proceeding to PlannerNode")
        return PLANNER_NODE

    logger.info("Requirement type is not data analysis, returning END")
    return END
