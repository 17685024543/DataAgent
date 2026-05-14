"""Table Relation Dispatcher.

Routes based on the table relation analysis output:
- Exception with retryable error and retries remaining -> TABLE_RELATION_NODE (retry)
- Exception with non-retryable error or max retries exceeded -> END
- Valid output -> FEASIBILITY_ASSESSMENT_NODE
- No output and no exception -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, FEASIBILITY_ASSESSMENT_NODE, TABLE_RELATION_NODE

logger = logging.getLogger(__name__)

MAX_TABLE_RELATION_RETRY_COUNT = 3


def _is_retryable_error(error_message: str) -> bool:
    """Check if the error is retryable (prefix ``RETRYABLE:``)."""
    return error_message.startswith("RETRYABLE:")


def table_relation_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the table relation output.

    Checks for exceptions first, then validates the output. Retryable errors
    are retried up to ``MAX_TABLE_RELATION_RETRY_COUNT`` times.

    Args:
        state: Current workflow state.

    Returns:
        ``FEASIBILITY_ASSESSMENT_NODE`` on success, ``TABLE_RELATION_NODE``
        for retry, or ``END`` on failure.
    """
    error_flag: str | None = state.get("table_relation_exception_output")
    retry_count: int = state.get("table_relation_retry_count", 0)

    # If there is an exception
    if error_flag is not None and error_flag.strip() != "":
        if _is_retryable_error(error_flag) and retry_count < MAX_TABLE_RELATION_RETRY_COUNT:
            logger.info("Retryable table relation error, retrying (attempt %d/%d)", retry_count + 1, MAX_TABLE_RELATION_RETRY_COUNT)
            return TABLE_RELATION_NODE
        else:
            logger.warning("Non-retryable error or max retries exceeded, ending flow")
            return END

    # Check if valid output exists
    table_relation_output: str | None = state.get("table_relation_output")
    if table_relation_output is not None and table_relation_output.strip() != "":
        return FEASIBILITY_ASSESSMENT_NODE

    # No output, end
    logger.info("No table relation output, ending flow")
    return END
