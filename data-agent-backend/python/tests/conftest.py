"""Shared fixtures for DataAgent backend tests."""

from __future__ import annotations

import json

import pytest


@pytest.fixture
def sample_state() -> dict:
    """Return a minimal DataAgentState dict for testing.

    Populates only the keys commonly needed across nodes/dispatchers.
    """
    return {
        "input": "Show me total sales by region",
        "agent_id": "test-agent-001",
        "multi_turn_context": "",
        "is_only_nl2sql": False,
        "human_review_enabled": False,
        "human_feedback_data": None,
        "trace_thread_id": "test-thread-001",
        "intent_recognition_output": "",
        "evidence": "",
        "query_enhance_output": None,
        "table_documents": [],
        "column_documents": [],
        "table_relation_output": "",
        "table_relation_exception_output": "",
        "table_relation_retry_count": 0,
        "feasibility_assessment_output": "",
        "generated_semantic_model_prompt": "",
        "planner_output": "",
        "plan_current_step": 1,
        "plan_next_node": "",
        "plan_validation_status": False,
        "plan_validation_error": "",
        "plan_repair_count": 0,
        "sql_generate_output": "",
        "sql_generate_count": 0,
        "sql_regenerate_reason": "",
        "sql_generate_schema_missing_advice": "",
        "db_dialect_type": "MySQL",
        "semantic_consistency_output": False,
        "sql_execute_output": {},
        "sql_result_list_memory": [],
        "python_generate_output": "",
        "python_execute_output": "",
        "python_is_success": False,
        "python_tries_count": 0,
        "python_fallback_mode": False,
        "python_analysis_output": "",
        "result": "",
        "human_next_node": "",
    }


@pytest.fixture
def sample_plan() -> str:
    """Return a valid plan JSON string with two SQL steps and one report step."""
    plan = {
        "execution_plan": [
            {
                "step": 1,
                "tool_to_use": "SQL_GENERATE_NODE",
                "tool_parameters": {
                    "instruction": "Query total sales grouped by region",
                },
            },
            {
                "step": 2,
                "tool_to_use": "SQL_GENERATE_NODE",
                "tool_parameters": {
                    "instruction": "Query top 10 products by revenue",
                },
            },
            {
                "step": 3,
                "tool_to_use": "REPORT_GENERATOR_NODE",
                "tool_parameters": {
                    "summary_and_recommendations": "Summarize sales distribution across regions",
                },
            },
        ]
    }
    return json.dumps(plan)
