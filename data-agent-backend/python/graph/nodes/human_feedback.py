"""Human Feedback Node.

Implements the Human-in-the-Loop workflow: routes to plan execution on
approval, or back to the planner for re-planning on rejection.  Maps 1:1
to Java HumanFeedbackNode.
"""

from __future__ import annotations

import logging
from typing import Any

from config.settings import settings
from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import (
    DataAgentState,
    HUMAN_FEEDBACK_NODE,
)
from services.multi_turn_context import multi_turn_context_manager

logger = logging.getLogger(__name__)

# Sentinel used by the dispatcher to signal that the graph should wait
# for the user to submit feedback before proceeding.
WAIT_FOR_FEEDBACK = "WAIT_FOR_FEEDBACK"


async def human_feedback_node(state: DataAgentState) -> dict[str, Any]:
    """Process human feedback and decide the next workflow step.

    Routing logic:
    * **No feedback yet** -- ``human_next_node`` is set to
      ``WAIT_FOR_FEEDBACK`` so the dispatcher pauses the graph.
    * **Approved** (``feedback=true``) -- route to ``PLAN_EXECUTOR_NODE``.
    * **Rejected** (``feedback=false``) -- route to ``PLANNER_NODE`` for
      re-planning, increment ``plan_repair_count``, and restart the last
      multi-turn context entry.  If the maximum number of repair attempts
      is exceeded the graph is routed to ``END``.

    Returns:
        A dict with keys ``human_next_node``, ``plan_validation_error``,
        ``plan_current_step``, and ``plan_repair_count``.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(HUMAN_FEEDBACK_NODE, HUMAN_FEEDBACK_NODE),
        state,
    )

    from langgraph.graph import END

    from graph.state import PLAN_EXECUTOR_NODE, PLANNER_NODE

    thread_id: str = state.get("trace_thread_id", "unknown")
    repair_count: int = state.get("plan_repair_count", 0)
    max_repairs: int = settings.max_plan_repair_attempts

    # ── Guard: max repair attempts exceeded ─────────────────────────
    if repair_count >= max_repairs:
        logger.warning(
            "Max repair attempts (%d) exceeded, ending process", max_repairs
        )
        return {
            "human_next_node": END,
            "plan_validation_error": "",
            "plan_current_step": 1,
            "plan_repair_count": repair_count,
        }

    # ── No feedback yet ────────────────────────────────────────────
    feedback_data: dict[str, Any] | None = state.get("human_feedback_data")
    if not feedback_data:
        return {
            "human_next_node": WAIT_FOR_FEEDBACK,
            "plan_validation_error": "",
            "plan_current_step": state.get("plan_current_step", 1),
            "plan_repair_count": repair_count,
        }

    # ── Parse approval flag ────────────────────────────────────────
    raw_approved = feedback_data.get("feedback", True)
    if isinstance(raw_approved, bool):
        approved = raw_approved
    else:
        approved = str(raw_approved).lower() in ("true", "1", "yes")

    # ── Approved → continue execution ──────────────────────────────
    if approved:
        logger.info("Plan approved -> execution")
        return {
            "human_next_node": PLAN_EXECUTOR_NODE,
            "human_review_enabled": False,
            "plan_validation_error": "",
            "plan_current_step": 1,
            "plan_repair_count": repair_count,
        }

    # ── Rejected → re-plan ─────────────────────────────────────────
    new_repair_count = repair_count + 1
    logger.info(
        "Plan rejected -> regeneration (attempt %d)", new_repair_count
    )

    feedback_content: str = feedback_data.get("feedback_content", "")
    if not feedback_content.strip():
        feedback_content = "Plan rejected by user"

    # Restore the previous turn so the planner can regenerate with feedback.
    multi_turn_context_manager.restart_last_turn(thread_id)

    return {
        "human_next_node": PLANNER_NODE,
        "human_review_enabled": True,
        "plan_validation_error": feedback_content,
        "plan_current_step": 1,
        "plan_repair_count": new_repair_count,
        "planner_output": "",
    }
