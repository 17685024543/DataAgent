"""Python code generation node — generates Python analysis code via LLM.

Corresponds to Java PythonGenerateNode.  Parses the current plan step,
builds a prompt from the python-generator template, and calls the LLM
to produce executable Python code.
"""

from __future__ import annotations

import json
import logging
from collections import defaultdict
from typing import Any

from config.settings import settings
from graph.state import DataAgentState
from services.llm_service import call_stream
from services.prompt_loader import load_prompt

logger = logging.getLogger(__name__)

_SAMPLE_DATA_ROWS = 5
_PYTHON_MARKER_START = "$$python"
_PYTHON_MARKER_END = "$$/python"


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


def _get_step_instruction(state: DataAgentState) -> str:
    """Extract the instruction for the current plan step."""
    plan_raw = state.get("planner_output", "{}")
    try:
        plan = json.loads(plan_raw)
    except (json.JSONDecodeError, TypeError):
        logger.warning("Failed to parse planner_output JSON")
        return ""

    execution_plan = plan.get("executionPlan", [])
    step_idx = state.get("plan_current_step", 1) - 1

    if step_idx < 0 or step_idx >= len(execution_plan):
        logger.warning("Plan step index out of range: %d (plan has %d steps)", step_idx, len(execution_plan))
        return ""

    step = execution_plan[step_idx]
    tool_params = step.get("toolParameters", {})
    return tool_params.get("instruction", "") if tool_params else ""


def _build_user_prompt(state: DataAgentState) -> str:
    """Build the user prompt, including retry context when applicable."""
    canonical_query = state.get("input", "")
    code_run_success = state.get("python_is_success", True)
    user_prompt = canonical_query

    if not code_run_success:
        last_code = state.get("python_generate_output", "")
        last_error = state.get("python_execute_output", "")
        user_prompt += (
            "\n上次尝试生成的Python代码运行失败，请你重新生成符合要求的Python代码。\n"
            "【上次生成代码】\n"
            f"```python\n{last_code}\n```\n"
            "【运行错误信息】\n"
            f"```\n{last_error}\n```\n"
        )

    return user_prompt


def _get_sample_data(state: DataAgentState) -> str:
    """Return the first N rows of SQL execution results as a JSON string."""
    sql_output = state.get("sql_execute_output", {})
    if not sql_output:
        return "[]"

    # Flatten all step results and take sample rows
    all_rows: list[dict[str, Any]] = []
    for value in sql_output.values():
        if isinstance(value, str):
            try:
                parsed = json.loads(value)
                if isinstance(parsed, list):
                    all_rows.extend(parsed)
                elif isinstance(parsed, dict):
                    all_rows.append(parsed)
            except (json.JSONDecodeError, TypeError):
                continue
        elif isinstance(value, list):
            all_rows.extend(value)

    return json.dumps(all_rows[:_SAMPLE_DATA_ROWS], ensure_ascii=False, default=str)


async def python_generate_node(state: DataAgentState) -> dict[str, Any]:
    """Generate Python code for data analysis based on the current plan step.

    Returns ``{"python_generate_output": <code>}`` where *code* is the
    LLM-generated Python script with marker tags stripped.
    """
    code_executor_cfg = settings.code_executor

    # Build system prompt from template
    template = load_prompt("python-generator")
    step_instruction = _get_step_instruction(state)

    system_prompt = _render_template(template, {
        "python_memory": str(code_executor_cfg.max_memory_mb),
        "python_timeout": str(code_executor_cfg.timeout_seconds),
        "database_schema": state.get("table_relation_output", ""),
        "sample_input": _get_sample_data(state),
        "plan_description": step_instruction,
    })

    # Build user prompt (includes retry context if applicable)
    user_prompt = _build_user_prompt(state)

    # Stream LLM response and collect full output
    chunks: list[str] = []
    async for chunk in call_stream(user_prompt=user_prompt, system_prompt=system_prompt):
        chunks.append(chunk)
    raw_output = "".join(chunks)

    # Strip $$python / $$/python markers
    code = raw_output
    if _PYTHON_MARKER_START in code:
        code = code.split(_PYTHON_MARKER_START, 1)[-1]
    if _PYTHON_MARKER_END in code:
        code = code.split(_PYTHON_MARKER_END, 1)[0]
    code = code.strip()

    logger.info("Python Generate Code (length=%d)", len(code))

    # Increment tries count
    tries_count = state.get("python_tries_count", 0) + 1

    return {
        "python_generate_output": code,
        "python_tries_count": tries_count,
    }
