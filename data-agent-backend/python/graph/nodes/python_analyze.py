"""Python analysis node — summarizes Python execution results via LLM.

Corresponds to Java PythonAnalyzeNode.  When in fallback mode (max retries
exceeded), returns a fixed fallback message.  Otherwise calls the LLM with
the python-analyze template to produce a natural-language summary of the
Python analysis output.
"""

from __future__ import annotations

import json
import logging
from collections import defaultdict
from typing import Any

from graph.state import DataAgentState
from services.llm_service import call_block
from services.prompt_loader import load_prompt

logger = logging.getLogger(__name__)


def _render_template(template: str, variables: dict[str, Any]) -> str:
    """Render a template using {variable} syntax (single braces).

    Missing variables are replaced with empty strings, matching Java's
    PromptTemplate.render() behaviour.
    """
    safe_vars = defaultdict(str, {k: str(v) if v is not None else "" for k, v in variables.items()})

    class _SafeDict(dict):
        def __missing__(self, key: str) -> str:
            return ""

    return template.format_map(_SafeDict(safe_vars))


async def python_analyze_node(state: DataAgentState) -> dict[str, Any]:
    """Analyze Python execution results and produce a natural-language summary.

    Returns a dict with keys:
    - ``python_analysis_output``: the LLM-generated analysis text
    - ``sql_execute_output``: updated with ``step_{N}_analysis`` entry
    """
    is_fallback = state.get("python_fallback_mode", False)

    # Current plan step (1-based) for naming the analysis entry
    current_step = state.get("plan_current_step", 1)

    # Existing SQL execute results (to append analysis into)
    sql_execute_output: dict[str, str] = state.get("sql_execute_output", {})
    if not isinstance(sql_execute_output, dict):
        sql_execute_output = {}

    # ── Fallback mode: skip LLM analysis ──
    if is_fallback:
        fallback_message = "Python 高级分析功能暂时不可用，出现错误"
        logger.warning("Python analyze node detected fallback mode, returning fixed message")

        updated_sql_output = dict(sql_execute_output)
        updated_sql_output[f"step_{current_step}_analysis"] = fallback_message

        return {
            "python_analysis_output": fallback_message,
            "sql_execute_output": updated_sql_output,
        }

    # ── Normal mode: call LLM to analyze results ──
    python_output = state.get("python_execute_output", "")
    user_query = state.get("input", "")

    # Choose prompt template based on whether there is a chart-type hint
    # in the step parameters (data-view steps use data-view-analyze.txt).
    step_params = _get_step_tool_params(state)
    chart_type = step_params.get("chartType", "") if step_params else ""

    if chart_type:
        template = load_prompt("data-view-analyze")
        system_prompt = _render_template(template, {
            "format": "",  # format instruction not needed for analysis summary
        })
    else:
        template = load_prompt("python-analyze")
        system_prompt = _render_template(template, {
            "python_output": python_output,
            "user_query": user_query,
        })

    # The python-analyze template places variables in the system prompt;
    # the user prompt carries the actual data for analysis.
    analysis = await call_block(
        user_prompt=f"用户查询: {user_query}\n\nPython执行结果:\n{python_output}",
        system_prompt=system_prompt,
    )

    logger.info("Python analyze result: %s", analysis[:200])

    # Store analysis as a step result
    updated_sql_output = dict(sql_execute_output)
    updated_sql_output[f"step_{current_step}_analysis"] = analysis

    return {
        "python_analysis_output": analysis,
        "sql_execute_output": updated_sql_output,
    }


def _get_step_tool_params(state: DataAgentState) -> dict[str, Any]:
    """Extract toolParameters for the current plan step (best-effort)."""
    plan_raw = state.get("planner_output", "{}")
    try:
        plan = json.loads(plan_raw)
    except (json.JSONDecodeError, TypeError):
        return {}

    execution_plan = plan.get("executionPlan", [])
    step_idx = state.get("plan_current_step", 1) - 1

    if step_idx < 0 or step_idx >= len(execution_plan):
        return {}

    return execution_plan[step_idx].get("toolParameters", {})
