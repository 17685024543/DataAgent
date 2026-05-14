"""Schema Recall Dispatcher.

Routes based on whether table documents were found:
- Non-empty table_documents -> TABLE_RELATION_NODE
- Empty or None -> END
"""

from __future__ import annotations

import logging

from langgraph.graph import END

from graph.state import DataAgentState, TABLE_RELATION_NODE

logger = logging.getLogger(__name__)


def schema_recall_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the schema recall output.

    Reads ``table_documents`` from state. If documents were found,
    proceeds to table relation analysis; otherwise ends the flow.

    Args:
        state: Current workflow state.

    Returns:
        ``TABLE_RELATION_NODE`` if table documents exist, ``END`` otherwise.
    """
    table_documents: list | None = state.get("table_documents")

    if table_documents is not None and len(table_documents) > 0:
        return TABLE_RELATION_NODE

    logger.info("No table documents found, ending conversation")
    return END
