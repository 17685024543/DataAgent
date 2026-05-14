"""Plan Executor Node -- validates execution plans and routes to the next node.

Validates plan JSON structure, checks step legality, determines next execution
node based on toolToUse, and handles human review gating.

Equivalent to Java PlanExecutorNode.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from langgraph.graph import END

from graph.nodes.node_logging import log_node_entry
from graph.state import (
    HUMAN_FEEDBACK_NODE,
    HUMAN_REVIEW_ENABLED,
    IS_ONLY_NL2SQL,
    PLAN_CURRENT_STEP,
    PLAN_NEXT_NODE,
    PLAN_REPAIR_COUNT,
    PLAN_VALIDATION_ERROR,
    PLAN_VALIDATION_STATUS,
    PLANNER_OUTPUT,
    PYTHON_GENERATE_NODE,
    REPORT_GENERATOR_NODE,
    SQL_GENERATE_NODE,
    DataAgentState,
)

logger = logging.getLogger(__name__)

# ── Valid tool types for plan steps (mirrors Java SUPPORTED_NODES) ──
SUPPORTED_NODES = {SQL_GENERATE_NODE, PYTHON_GENERATE_NODE, REPORT_GENERATOR_NODE}


async def plan_executor_node(state: DataAgentState) -> dict[str, Any]:
    """Validate the execution plan and determine the next routing node.

    Equivalent to Java PlanExecutorNode.apply().
    """
    log_node_entry("PlanExecutorNode", state)

    # 1. Parse and validate plan JSON
    plan = _parse_plan(state)
    if plan is None:
        return _build_validation_result(
            state, False,
            "Validation failed: The plan is not a valid JSON structure.",
        )

    # 2. Validate plan structure (non-empty executionPlan list)
    execution_plan = plan.get("execution_plan")
    if not execution_plan or not isinstance(execution_plan, list) or len(execution_plan) == 0:
        return _build_validation_result(
            state, False,
            "Validation failed: The generated plan is empty or has no execution steps.",
        )

    # 3. Validate each step
    for step in execution_plan:
        error = _validate_step(step)
        if error:
            return _build_validation_result(state, False, error)

    logger.info("Plan validation successful.")

    # 4. Check human review enabled
    human_review_enabled = state.get(HUMAN_REVIEW_ENABLED, False)
    if human_review_enabled:
        logger.info("Human review enabled: routing to human_feedback node")
        return {
            PLAN_VALIDATION_STATUS: True,
            PLAN_NEXT_NODE: HUMAN_FEEDBACK_NODE,
        }

    # 5. Get current step and plan mode
    current_step = state.get(PLAN_CURRENT_STEP, 1)
    is_only_nl2sql = state.get(IS_ONLY_NL2SQL, False)

    # 6. Check if plan is complete (current_step > total steps)
    if current_step > len(execution_plan):
        logger.info(
            "Plan completed, current step: %d, total steps: %d",
            current_step, len(execution_plan),
        )
        return {
            PLAN_CURRENT_STEP: 1,
            PLAN_NEXT_NODE: END if is_only_nl2sql else REPORT_GENERATOR_NODE,
            PLAN_VALIDATION_STATUS: True,
        }

    # 7. Get current step's toolToUse and route to it
    current_step_data = execution_plan[current_step - 1]
    tool_to_use = current_step_data.get("tool_to_use", "")

    return _determine_next_node(tool_to_use)


def _parse_plan(state: DataAgentState) -> dict | None:
    """Parse plan JSON from planner_output state key."""
    plan_str = state.get(PLANNER_OUTPUT, "")
    if not plan_str:
        return None
    try:
        return json.loads(plan_str)
    except (json.JSONDecodeError, TypeError):
        return None


def _validate_step(step: dict) -> str | None:
    """Validate a single execution step. Returns error message or None.

    Mirrors Java PlanExecutorNode.validateExecutionStep().
    """
    tool_to_use = step.get("tool_to_use")
    step_num = step.get("step", "?")

    if not tool_to_use or tool_to_use not in SUPPORTED_NODES:
        return (
            f"Validation failed: Plan contains an invalid tool name: "
            f"'{tool_to_use}' in step {step_num}"
        )

    tool_params = step.get("tool_parameters")
    if not tool_params or not isinstance(tool_params, dict):
        return f"Validation failed: Tool parameters are missing for step {step_num}"

    if tool_to_use == SQL_GENERATE_NODE:
        if not tool_params.get("instruction"):
            return f"Validation failed: SQL generation node is missing description in step {step_num}"

    if tool_to_use == PYTHON_GENERATE_NODE:
        if not tool_params.get("instruction"):
            return f"Validation failed: Python generation node is missing instruction in step {step_num}"

    if tool_to_use == REPORT_GENERATOR_NODE:
        if not tool_params.get("summary_and_recommendations"):
            return (
                f"Validation failed: Report generation node is missing "
                f"summary_and_recommendations in step {step_num}"
            )

    return None


def _determine_next_node(tool_to_use: str) -> dict[str, Any]:
    """Determine the next node based on tool_to_use.

    Mirrors Java PlanExecutorNode.determineNextNode().
    """
    if tool_to_use in SUPPORTED_NODES:
        logger.info("Determined next execution node: %s", tool_to_use)
        return {PLAN_NEXT_NODE: tool_to_use, PLAN_VALIDATION_STATUS: True}

    if tool_to_use == HUMAN_FEEDBACK_NODE:
        logger.info("Determined next execution node: %s", tool_to_use)
        return {PLAN_NEXT_NODE: tool_to_use, PLAN_VALIDATION_STATUS: True}

    return {
        PLAN_VALIDATION_STATUS: False,
        PLAN_VALIDATION_ERROR: f"Unsupported node type: {tool_to_use}",
    }


def _build_validation_result(
    state: DataAgentState,
    is_valid: bool,
    error_message: str,
) -> dict[str, Any]:
    """Build validation result dict, mirroring Java buildValidationResult()."""
    if is_valid:
        return {PLAN_VALIDATION_STATUS: True}

    repair_count = state.get(PLAN_REPAIR_COUNT, 0)
    return {
        PLAN_VALIDATION_STATUS: False,
        PLAN_VALIDATION_ERROR: error_message,
        PLAN_REPAIR_COUNT: repair_count + 1,
    }
