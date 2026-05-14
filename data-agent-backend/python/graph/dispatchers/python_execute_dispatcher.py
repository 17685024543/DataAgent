"""Python Execute Dispatcher.

Routes based on the Python execution result:
- Fallback mode (max retries exceeded on previous attempt) -> PYTHON_ANALYZE_NODE (degraded analysis)
- Execution succeeded -> PYTHON_ANALYZE_NODE
- Execution failed, retries remaining -> PYTHON_GENERATE_NODE (retry)
- Execution failed, max retries exceeded -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, PYTHON_ANALYZE_NODE, PYTHON_GENERATE_NODE

logger = logging.getLogger(__name__)


def python_execute_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the Python execution result.

    Handles three cases:
    1. Fallback mode: skip retries, go directly to analysis (degraded mode).
    2. Execution failed: retry if under the limit, otherwise END.
    3. Execution succeeded: proceed to analysis.

    Args:
        state: Current workflow state.

    Returns:
        ``PYTHON_ANALYZE_NODE`` on success or fallback,
        ``PYTHON_GENERATE_NODE`` for retry, or ``END`` on exhausted retries.
    """
    from config.settings import settings

    max_tries: int = settings.code_executor.python_max_tries_count

    # Check fallback mode (degraded: skip retries, go to analysis)
    is_fallback: bool = state.get("python_fallback_mode", False)
    if is_fallback:
        logger.warning("Python execution entered fallback mode, skipping retries to analysis node")
        return PYTHON_ANALYZE_NODE

    # Check execution success
    is_success: bool = state.get("python_is_success", False)
    if not is_success:
        message: str = state.get("python_execute_output", "")
        logger.error("Python Executor Node Error: %s", message)
        tries: int = state.get("python_tries_count", 0)
        if tries >= max_tries:
            logger.error(
                "Python execution failed and exceeded max retry attempts (%d), terminating flow",
                tries,
            )
            return END
        else:
            logger.info("Python execution failed, retrying (attempt %d/%d)", tries + 1, max_tries)
            return PYTHON_GENERATE_NODE

    # Execution succeeded, proceed to analysis
    return PYTHON_ANALYZE_NODE
