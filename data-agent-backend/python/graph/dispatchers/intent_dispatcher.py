"""Intent Recognition Dispatcher.

Routes based on the intent classification result:
- Chat/irrelevant intent ("闲聊或无关指令") -> END
- Data analysis intent -> EVIDENCE_RECALL_NODE
- Null/empty result -> END (safety fallback)
"""

from __future__ import annotations

import json
import logging

from langgraph.graph import END

from graph.state import DataAgentState, EVIDENCE_RECALL_NODE

logger = logging.getLogger(__name__)


def intent_dispatcher(state: DataAgentState) -> str:
    """Decide the next node based on the intent recognition output.

    Reads ``intent_recognition_output`` from state, parses the JSON to extract
    the ``classification`` field, and routes accordingly.

    Args:
        state: Current workflow state.

    Returns:
        ``EVIDENCE_RECALL_NODE`` if intent is data-analysis related,
        ``END`` otherwise.
    """
    # When IS_ONLY_NL2SQL is True, skip intent recognition and go to evidence recall
    if state.get("is_only_nl2sql"):
        logger.info("NL2SQL-only mode, skipping intent recognition")
        return EVIDENCE_RECALL_NODE

    raw: str | None = state.get("intent_recognition_output")

    if raw is None or (isinstance(raw, str) and raw.strip() == ""):
        logger.warning("Intent recognition result is null or empty, defaulting to END")
        return END

    try:
        intent_result = json.loads(raw) if isinstance(raw, str) else raw
    except (json.JSONDecodeError, TypeError):
        logger.warning("Failed to parse intent_recognition_output, defaulting to END")
        return END

    classification: str | None = intent_result.get("classification") if isinstance(intent_result, dict) else None

    if classification is None or classification.strip() == "":
        logger.warning("Intent classification is null or empty, defaulting to END")
        return END

    if classification == "《闲聊或无关指令》":
        logger.warning("Intent classified as chat or irrelevant, ending conversation")
        return END

    logger.info("Intent classified as potential data analysis request, proceeding to evidence recall")
    return EVIDENCE_RECALL_NODE
