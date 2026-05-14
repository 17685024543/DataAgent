"""Evidence Recall Node — rewrites user query for retrieval and searches vector store.

Equivalent to Java EvidenceRecallNode.  Rewrites the query via LLM to produce a
standalone statement, then searches BUSINESS_TERM and AGENT_KNOWLEDGE documents.
"""

from __future__ import annotations

import logging
from typing import Any

from pydantic import BaseModel, Field

from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import DataAgentState, EVIDENCE_RECALL_NODE
from services.llm_service import call_block
from services.output_converter import extract_json_from_response, get_format_instruction
from services.prompt_loader import render_prompt
from services.vector_store import get_vector_store

logger = logging.getLogger(__name__)

# Maximum characters per evidence document text before truncation
_MAX_EVIDENCE_TEXT_LEN = 100


class _EvidenceQueryRewriteOutput(BaseModel):
    """Schema for the evidence-query-rewrite LLM output."""

    standalone_query: str = Field(description="重写后的完整句子")


async def evidence_recall_node(state: DataAgentState) -> dict[str, Any]:
    """Rewrite user query and search vector store for evidence documents.

    1. Use query_enhance_output.canonical_query if available, else raw input.
    2. Call LLM to rewrite the query for better retrieval (evidence-query-rewrite).
    3. Search vector store for BUSINESS_TERM and AGENT_KNOWLEDGE documents.
    4. Format evidence text (truncate each document to 100 chars).
    5. Return ``{"evidence": <formatted_evidence_text>}``.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(EVIDENCE_RECALL_NODE, EVIDENCE_RECALL_NODE),
        state,
    )

    agent_id_raw: str = state.get("agent_id", "")
    if not agent_id_raw:
        logger.warning("No agent_id in state, returning empty evidence")
        return {"evidence": "无"}

    agent_id = int(agent_id_raw)

    # Prefer canonical_query from query_enhance_output, fall back to raw input
    query_enhance_output = state.get("query_enhance_output")
    if query_enhance_output and isinstance(query_enhance_output, dict):
        question = query_enhance_output.get("canonical_query", state.get("input", ""))
    else:
        question = state.get("input", "")

    multi_turn: str = state.get("multi_turn_context", "") or "(无)"

    # ── Step 1: Rewrite query for retrieval ──
    logger.info("Rewriting query for evidence recall: %s", question[:80])

    format_instruction = get_format_instruction(_EvidenceQueryRewriteOutput)
    rewrite_prompt = render_prompt(
        "evidence-query-rewrite",
        {
            "multi_turn": multi_turn,
            "latest_query": question,
            "format": format_instruction,
        },
    )
    logger.debug("Built evidence-query-rewrite prompt:\n%s", rewrite_prompt)

    llm_response = await call_block(rewrite_prompt)
    parsed = extract_json_from_response(llm_response)

    standalone_query: str | None = None
    if parsed and "standalone_query" in parsed:
        standalone_query = parsed["standalone_query"]

    if not standalone_query:
        logger.warning("Failed to extract standalone_query, using original question")
        standalone_query = question

    logger.info("Using standalone query for evidence recall: %s", standalone_query)

    # ── Step 2: Search vector store ──
    store = get_vector_store()

    # Search BUSINESS_TERM documents
    business_term_results = store.search(
        standalone_query,
        agent_id=agent_id,
        vector_type="businessTerm",
    )
    business_term_docs = [doc for doc, _score in business_term_results]

    # Search AGENT_KNOWLEDGE documents
    agent_knowledge_results = store.search(
        standalone_query,
        agent_id=agent_id,
        vector_type="agentKnowledge",
    )
    agent_knowledge_docs = [doc for doc, _score in agent_knowledge_results]

    all_docs = business_term_docs + agent_knowledge_docs
    logger.info(
        "Retrieved documents for agent %d: %d business term docs, %d agent knowledge docs, total %d docs",
        agent_id,
        len(business_term_docs),
        len(agent_knowledge_docs),
        len(all_docs),
    )

    if not all_docs:
        logger.debug("No evidence documents found for agent %d", agent_id)
        return {"evidence": "无"}

    # ── Step 3: Build formatted evidence ──
    evidence = _build_formatted_evidence(business_term_docs, agent_knowledge_docs)
    logger.info("Evidence content built, length: %d", len(evidence))

    return {"evidence": evidence}


def _build_formatted_evidence(
    business_term_docs: list,
    agent_knowledge_docs: list,
) -> str:
    """Format evidence documents into a single string.

    Mirrors Java buildFormattedEvidenceContent / buildBusinessKnowledgeContent /
    buildAgentKnowledgeContent.  Each document text is truncated to 100 chars.
    """
    parts: list[str] = []

    # Business knowledge section
    if business_term_docs:
        biz_lines: list[str] = []
        for doc in business_term_docs:
            text = doc.text
            summary = text[:_MAX_EVIDENCE_TEXT_LEN] + "..." if len(text) > _MAX_EVIDENCE_TEXT_LEN else text
            biz_lines.append(summary)
        parts.append("【业务知识】\n" + "\n".join(biz_lines))

    # Agent knowledge section
    if agent_knowledge_docs:
        ak_lines: list[str] = []
        for i, doc in enumerate(agent_knowledge_docs):
            text = doc.text
            summary = text[:_MAX_EVIDENCE_TEXT_LEN] + "..." if len(text) > _MAX_EVIDENCE_TEXT_LEN else text
            ak_lines.append(f"{i + 1}. {summary}")
        parts.append("【智能体知识】\n" + "\n".join(ak_lines))

    return "\n\n".join(parts) if parts else "无"
