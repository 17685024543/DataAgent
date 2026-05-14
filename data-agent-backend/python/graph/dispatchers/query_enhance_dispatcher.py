"""Query Enhance Dispatcher.

Routes based on the query enhancement output:
- Valid output with non-empty canonical_query and expanded_queries -> SCHEMA_RECALL_NODE
- Null/empty output or missing fields -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, SCHEMA_RECALL_NODE

logger = logging.getLogger(__name__)


def query_enhance_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the query enhancement output.

    Reads ``query_enhance_output`` from state and validates that both
    ``canonical_query`` and ``expanded_queries`` are present and non-empty.

    Args:
        state: Current workflow state.

    Returns:
        ``SCHEMA_RECALL_NODE`` if output is valid, ``END`` otherwise.
    """
    output: dict | None = state.get("query_enhance_output")

    if output is None:
        logger.warning("Query enhance output is null, ending conversation")
        return END

    canonical_query: str | None = output.get("canonical_query")
    expanded_queries: list | None = output.get("expanded_queries")

    is_canonical_empty = canonical_query is None or (isinstance(canonical_query, str) and canonical_query.strip() == "")
    is_expanded_empty = expanded_queries is None or (isinstance(expanded_queries, list) and len(expanded_queries) == 0)

    if is_canonical_empty or is_expanded_empty:
        logger.warning(
            "Query enhance output contains empty fields - canonicalQuery: %s, expandedQueries: %s",
            is_canonical_empty,
            is_expanded_empty,
        )
        return END

    logger.info("Query enhance output is valid, proceeding to schema recall")
    return SCHEMA_RECALL_NODE
