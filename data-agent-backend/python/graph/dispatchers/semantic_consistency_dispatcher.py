"""Semantic Consistency Dispatcher.

Routes based on the semantic consistency check result:
- True (check passed) -> SQL_EXECUTE_NODE
- False (check failed) -> SQL_GENERATE_NODE (regenerate)
"""

from __future__ import annotations

import logging

from graph.state import DataAgentState, SQL_EXECUTE_NODE, SQL_GENERATE_NODE

logger = logging.getLogger(__name__)


def semantic_consistency_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the semantic consistency check.

    If the SQL passed the semantic consistency check, proceed to execution.
    Otherwise, route back to SQL generation for a retry.

    Args:
        state: Current workflow state.

    Returns:
        ``SQL_EXECUTE_NODE`` if check passed, ``SQL_GENERATE_NODE`` otherwise.
    """
    validate: bool = state.get("semantic_consistency_output", False)

    logger.info("Semantic consistency check result: %s", validate)

    if validate:
        logger.info("Semantic consistency check passed, proceeding to SQL execution")
        return SQL_EXECUTE_NODE

    logger.info("Semantic consistency check failed, routing back to SQL generation")
    return SQL_GENERATE_NODE
