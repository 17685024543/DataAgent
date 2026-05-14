"""SQL Generate Dispatcher.

Routes based on the SQL generation output:
- Output is "__END__" sentinel -> END
- Output is empty/None -> END (safety fallback)
- Valid SQL output -> SEMANTIC_CONSISTENCY_NODE
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, SEMANTIC_CONSISTENCY_NODE

logger = logging.getLogger(__name__)


def sql_generate_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the SQL generation output.

    Checks for the END sentinel value, empty output, or valid generated SQL.

    Args:
        state: Current workflow state.

    Returns:
        ``SEMANTIC_CONSISTENCY_NODE`` on valid output, ``END`` otherwise.
    """
    sql_output: str | None = state.get("sql_generate_output")

    if sql_output is None or (isinstance(sql_output, str) and sql_output.strip() == ""):
        logger.warning("SQL generation produced no output, ending flow")
        return END

    if sql_output == "__END__":
        logger.info("Detected END sentinel from SQL generation, ending flow")
        return END

    logger.info("SQL generation succeeded, proceeding to semantic consistency check")
    return SEMANTIC_CONSISTENCY_NODE
