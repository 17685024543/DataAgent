"""Python code execution node — runs generated Python code and tracks retries.

Corresponds to Java PythonExecuteNode.  Delegates execution to the
code executor service, manages retry counting, and activates fallback
mode when max retries are exceeded.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from config.settings import settings
from graph.state import DataAgentState
from services.code_executor import execute

logger = logging.getLogger(__name__)


async def python_execute_node(state: DataAgentState) -> dict[str, Any]:
    """Execute the generated Python code and return the result.

    Returns a dict with keys:
    - ``python_execute_output``: stdout or error message
    - ``python_is_success``: whether execution succeeded
    - ``python_tries_count``: updated retry counter
    - ``python_fallback_mode``: true when max retries exceeded
    """
    code = state.get("python_generate_output", "")
    tries_count = state.get("python_tries_count", 0)
    code_executor_cfg = settings.code_executor
    max_retries = code_executor_cfg.python_max_tries_count

    # Provide SQL result data as stdin input for the Python script
    sql_results = state.get("sql_result_list_memory", [])
    input_data = json.dumps(sql_results, ensure_ascii=False, default=str)

    # Execute the code
    result = execute(
        code=code,
        input_data=input_data,
        mode=code_executor_cfg.mode,
    )

    if result.is_success:
        stdout = result.stdout.strip()

        # Try to normalize JSON output
        try:
            parsed = json.loads(stdout)
            stdout = json.dumps(parsed, ensure_ascii=False, default=str)
        except (json.JSONDecodeError, TypeError):
            pass

        logger.info("Python Execute Success! StdOut: %s", stdout[:200])
        return {
            "python_execute_output": stdout,
            "python_is_success": True,
            "python_tries_count": tries_count,
            "python_fallback_mode": False,
        }

    # Execution failed
    error_msg = (
        f"Python Execute Failed!\n"
        f"StdOut: {result.stdout}\n"
        f"StdErr: {result.stderr}\n"
        f"ExceptionMsg: {result.exception_msg}"
    )
    logger.error(error_msg)

    # Check if retries are exhausted
    if tries_count >= max_retries:
        logger.error(
            "Python execution failed and max retries exceeded (attempts: %d). "
            "Activating fallback mode. Error: %s",
            tries_count,
            error_msg,
        )
        return {
            "python_execute_output": "{}",
            "python_is_success": False,
            "python_tries_count": tries_count,
            "python_fallback_mode": True,
        }

    # Retries remaining — return error so dispatcher routes back to python_generate
    return {
        "python_execute_output": error_msg,
        "python_is_success": False,
        "python_tries_count": tries_count,
        "python_fallback_mode": False,
    }
