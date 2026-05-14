"""Report Generator Node.

Aggregates all SQL/Python execution results and generates a structured
Markdown report via LLM streaming.  Maps 1:1 to Java ReportGeneratorNode.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import (
    DataAgentState,
    REPORT_GENERATOR_NODE,
)
from services.llm_service import call_stream
from services.multi_turn_context import multi_turn_context_manager
from services.prompt_loader import render_prompt

logger = logging.getLogger(__name__)

_REPORT_PROMPT_NAME = "report-generator-plain"


async def report_generator_node(state: DataAgentState) -> dict[str, Any]:
    """Generate the final analysis report from all step results.

    1. Parse the planner output to obtain the execution plan.
    2. Aggregate every ``step_N`` / ``step_N_analysis`` entry from
       ``sql_execute_output``.
    3. Extract ``summary_and_recommendations`` from the last executed step.
    4. Render the ``report-generator-plain`` prompt template and stream the
       LLM response.
    5. Finalise the multi-turn context for this thread.

    Returns:
        ``{"result": <report_text>}``
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(REPORT_GENERATOR_NODE, REPORT_GENERATOR_NODE),
        state,
    )

    thread_id: str = state.get("trace_thread_id", "unknown")
    user_input: str = state.get("input", "")
    planner_output: str = state.get("planner_output", "")
    current_step: int = state.get("plan_current_step", 1)
    execution_results: dict[str, str] = state.get("sql_execute_output", {})

    # ── Parse plan ──────────────────────────────────────────────────
    plan: dict[str, Any] = {}
    execution_plan: list[dict[str, Any]] = []
    if planner_output:
        try:
            plan = json.loads(planner_output)
            execution_plan = plan.get("executionPlan", [])
        except (json.JSONDecodeError, TypeError):
            logger.warning("Failed to parse planner_output as JSON")

    # ── Summary & recommendations from the last executed step ──────
    summary_and_recommendations = ""
    if execution_plan:
        step_index = min(current_step, len(execution_plan)) - 1
        last_step = execution_plan[step_index]
        tool_params = last_step.get("toolParameters", {})
        if tool_params:
            summary_and_recommendations = tool_params.get("summaryAndRecommendations", "")

    # ── Build prompt sections ──────────────────────────────────────
    user_requirements_and_plan = _build_user_requirements_and_plan(
        user_input, plan, execution_plan
    )
    analysis_steps_and_data = _build_analysis_steps_and_data(
        execution_plan, execution_results
    )

    # ── Render prompt ──────────────────────────────────────────────
    prompt = render_prompt(
        _REPORT_PROMPT_NAME,
        {
            "user_requirements_and_plan": user_requirements_and_plan,
            "analysis_steps_and_data": analysis_steps_and_data,
            "summary_and_recommendations": summary_and_recommendations,
            "optimization_section": "",
        },
    )

    # ── Stream LLM response ───────────────────────────────────────
    report_chunks: list[str] = []
    async for chunk in call_stream(user_prompt=prompt):
        report_chunks.append(chunk)
    report_text = "".join(report_chunks)
    logger.info("Generated report length: %d chars", len(report_text))

    # ── Finalise multi-turn context ────────────────────────────────
    multi_turn_context_manager.finish_turn(thread_id)

    return {"result": report_text}


# ── Private helpers ────────────────────────────────────────────────


def _build_user_requirements_and_plan(
    user_input: str,
    plan: dict[str, Any],
    execution_plan: list[dict[str, Any]],
) -> str:
    """Format user requirements and plan overview for the prompt."""
    parts: list[str] = []
    parts.append("## 用户原始需求")
    parts.append(user_input)
    parts.append("")

    thought_process = plan.get("thoughtProcess", "")
    parts.append("## 执行计划概述")
    parts.append(f"**思考过程**: {thought_process}")
    parts.append("")

    parts.append("## 详细执行步骤")
    for idx, step in enumerate(execution_plan, start=1):
        step_num = step.get("step", idx)
        tool = step.get("toolToUse", "")
        tool_params = step.get("toolParameters", {})
        instruction = tool_params.get("instruction", "") if tool_params else ""

        parts.append(f"### 步骤 {idx}: 步骤编号 {step_num}")
        parts.append(f"**工具**: {tool}")
        if instruction:
            parts.append(f"**参数描述**: {instruction}")
        parts.append("")

    return "\n".join(parts)


def _build_analysis_steps_and_data(
    execution_plan: list[dict[str, Any]],
    execution_results: dict[str, str],
) -> str:
    """Format analysis steps and their execution results for the prompt."""
    parts: list[str] = []
    parts.append("## 数据执行结果")

    if not execution_results:
        parts.append("暂无执行结果数据")
        return "\n".join(parts)

    for idx, step in enumerate(execution_plan, start=1):
        step_key = f"step_{idx}"
        step_result = execution_results.get(step_key, "")
        analysis_result = execution_results.get(f"{step_key}_analysis", "")

        if not step_result.strip() and not analysis_result.strip():
            continue

        step_num = step.get("step", idx)
        tool = step.get("toolToUse", "")
        tool_params = step.get("toolParameters", {})
        instruction = tool_params.get("instruction", "") if tool_params else ""
        sql_query = tool_params.get("sqlQuery", "") if tool_params else ""

        parts.append(f"### {step_key}")
        parts.append(f"**步骤编号**: {step_num}")
        parts.append(f"**使用工具**: {tool}")
        if instruction:
            parts.append(f"**参数描述**: {instruction}")
        if sql_query:
            parts.append(f"**执行SQL**: \n```sql\n{sql_query}\n```")

        if step_result.strip():
            parts.append(f"**执行结果**: \n```json\n{step_result}\n```")
        if analysis_result.strip():
            parts.append(f"**Python 分析结果**: {analysis_result}")
        parts.append("")

    return "\n".join(parts)
