"""Tests for the Plan Executor node."""

from __future__ import annotations

import json

import pytest
from langgraph.graph import END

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
)
from graph.nodes.plan_executor import plan_executor_node


@pytest.mark.asyncio
async def test_valid_plan_routes_to_first_step(sample_state, sample_plan):
    """A valid plan routes to the tool specified in step 1."""
    sample_state[PLANNER_OUTPUT] = sample_plan
    sample_state[PLAN_CURRENT_STEP] = 1

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == SQL_GENERATE_NODE


@pytest.mark.asyncio
async def test_invalid_plan_json_returns_validation_error(sample_state):
    """Malformed JSON plan returns a validation error."""
    sample_state[PLANNER_OUTPUT] = "{not valid json"

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "not a valid JSON" in result[PLAN_VALIDATION_ERROR]
    assert result[PLAN_REPAIR_COUNT] == 1


@pytest.mark.asyncio
async def test_empty_execution_plan_returns_validation_error(sample_state):
    """Plan with empty execution_plan list returns a validation error."""
    sample_state[PLANNER_OUTPUT] = json.dumps({"execution_plan": []})

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "empty" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_missing_execution_plan_returns_validation_error(sample_state):
    """Plan with no execution_plan key returns a validation error."""
    sample_state[PLANNER_OUTPUT] = json.dumps({"other_key": []})

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "empty" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_human_review_enabled_routes_to_human_feedback(sample_state, sample_plan):
    """When human_review_enabled=True, routes to HUMAN_FEEDBACK_NODE."""
    sample_state[PLANNER_OUTPUT] = sample_plan
    sample_state[PLAN_CURRENT_STEP] = 1
    sample_state[HUMAN_REVIEW_ENABLED] = True

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == HUMAN_FEEDBACK_NODE


@pytest.mark.asyncio
async def test_plan_complete_routes_to_report_generator(sample_state, sample_plan):
    """When current_step > total steps, routes to REPORT_GENERATOR_NODE."""
    sample_state[PLANNER_OUTPUT] = sample_plan
    # sample_plan has 3 steps, so step 4 means complete
    sample_state[PLAN_CURRENT_STEP] = 4
    sample_state[HUMAN_REVIEW_ENABLED] = False

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == REPORT_GENERATOR_NODE


@pytest.mark.asyncio
async def test_plan_complete_nl2sql_only_routes_to_end(sample_state, sample_plan):
    """When plan is complete and is_only_nl2sql=True, routes to END."""
    sample_state[PLANNER_OUTPUT] = sample_plan
    sample_state[PLAN_CURRENT_STEP] = 4
    sample_state[IS_ONLY_NL2SQL] = True
    sample_state[HUMAN_REVIEW_ENABLED] = False

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == END


@pytest.mark.asyncio
async def test_second_step_routes_correctly(sample_state, sample_plan):
    """Step 2 routes to the tool specified in the second plan step."""
    sample_state[PLANNER_OUTPUT] = sample_plan
    sample_state[PLAN_CURRENT_STEP] = 2
    sample_state[HUMAN_REVIEW_ENABLED] = False

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == SQL_GENERATE_NODE


@pytest.mark.asyncio
async def test_step_with_python_tool_routes_to_python_generate(sample_state):
    """A step with tool_to_use=PYTHON_GENERATE_NODE routes correctly."""
    plan = json.dumps({
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "PYTHON_GENERATE_NODE",
                "tool_parameters": {"instruction": "Generate a bar chart"},
            },
        ]
    })
    sample_state[PLANNER_OUTPUT] = plan
    sample_state[PLAN_CURRENT_STEP] = 1
    sample_state[HUMAN_REVIEW_ENABLED] = False

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is True
    assert result[PLAN_NEXT_NODE] == PYTHON_GENERATE_NODE


@pytest.mark.asyncio
async def test_invalid_tool_name_returns_validation_error(sample_state):
    """A step with an unsupported tool_to_use returns a validation error."""
    plan = json.dumps({
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "UNKNOWN_NODE",
                "tool_parameters": {"instruction": "Do something"},
            },
        ]
    })
    sample_state[PLANNER_OUTPUT] = plan

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "invalid tool name" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_missing_tool_parameters_returns_validation_error(sample_state):
    """A step missing tool_parameters returns a validation error."""
    plan = json.dumps({
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "SQL_GENERATE_NODE",
            },
        ]
    })
    sample_state[PLANNER_OUTPUT] = plan

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "missing" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_sql_step_missing_instruction_returns_validation_error(sample_state):
    """SQL_GENERATE_NODE step without 'instruction' returns a validation error."""
    plan = json.dumps({
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "SQL_GENERATE_NODE",
                "tool_parameters": {},
            },
        ]
    })
    sample_state[PLANNER_OUTPUT] = plan

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "description" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_report_step_missing_summary_returns_validation_error(sample_state):
    """REPORT_GENERATOR_NODE step without 'summary_and_recommendations' returns error."""
    plan = json.dumps({
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "REPORT_GENERATOR_NODE",
                "tool_parameters": {},
            },
        ]
    })
    sample_state[PLANNER_OUTPUT] = plan

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
    assert "summary_and_recommendations" in result[PLAN_VALIDATION_ERROR].lower()


@pytest.mark.asyncio
async def test_validation_error_increments_repair_count(sample_state):
    """Each validation failure increments plan_repair_count."""
    sample_state[PLANNER_OUTPUT] = "not-json"
    sample_state[PLAN_REPAIR_COUNT] = 2

    result = await plan_executor_node(sample_state)

    assert result[PLAN_REPAIR_COUNT] == 3


@pytest.mark.asyncio
async def test_empty_planner_output_returns_validation_error(sample_state):
    """Empty planner_output returns a validation error."""
    sample_state[PLANNER_OUTPUT] = ""

    result = await plan_executor_node(sample_state)

    assert result[PLAN_VALIDATION_STATUS] is False
