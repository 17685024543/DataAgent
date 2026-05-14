"""Schema Recall Node — retrieves relevant table and column documents from vector store.

Equivalent to Java SchemaRecallNode.  Looks up the agent's active datasource,
searches for matching TABLE documents, then retrieves COLUMN documents for
those tables.
"""

from __future__ import annotations

import logging
from typing import Any

from db.connection import db_session
from db.repositories import AgentDatasourceRepository, DatasourceRepository
from graph.nodes.node_logging import NODE_NAME_TO_JAVA_CLASS, log_node_entry
from graph.state import DataAgentState, SCHEMA_RECALL_NODE
from services.vector_store import get_vector_store

logger = logging.getLogger(__name__)


async def schema_recall_node(state: DataAgentState) -> dict[str, Any]:
    """Recall table and column schema documents relevant to the user query.

    1. Extract ``agent_id`` from state.
    2. Look up the agent's active datasource via ``AgentDatasourceRepository``.
    3. If no datasource is found, write a friendly error to
       ``table_relation_exception_output`` and return empty results.
    4. Search vector store for TABLE documents matching the canonical query.
    5. Extract table names from matched TABLE documents.
    6. Search vector store for COLUMN documents, filtered by retrieved table
       names.
    7. Return ``{"table_documents": [...], "column_documents": [...],
       "db_dialect_type": "..."}``.
    """
    log_node_entry(
        NODE_NAME_TO_JAVA_CLASS.get(SCHEMA_RECALL_NODE, SCHEMA_RECALL_NODE),
        state,
    )

    agent_id_raw: str = state.get("agent_id", "")
    if not agent_id_raw:
        logger.warning("No agent_id in state")
        return _empty_result("该智能体没有关联的agent_id，流程已终止。")

    agent_id = int(agent_id_raw)

    # Use canonical_query from query_enhance_output if available
    query_enhance_output = state.get("query_enhance_output")
    if query_enhance_output and isinstance(query_enhance_output, dict):
        search_query = query_enhance_output.get("canonical_query", state.get("input", ""))
    else:
        search_query = state.get("input", "")

    # ── Step 1: Look up active datasource ──
    with db_session() as session:
        datasource_id = AgentDatasourceRepository.get_active_datasource_id(session, agent_id)

    if datasource_id is None:
        no_ds_msg = (
            "\n该智能体没有激活的数据源\n\n"
            "可能原因：\n"
            "1. 数据源尚未配置或关联\n"
            "2. 所有数据源都已被禁用\n"
            "3. 请先配置并激活数据源\n"
            "流程已终止。\n"
        )
        logger.warning("Agent %s has no active datasource", agent_id)
        return _empty_result(no_ds_msg)

    # Get datasource config for db_dialect_type
    db_dialect_type = ""
    with db_session() as session:
        datasource = DatasourceRepository.get_by_id(session, datasource_id)
        if datasource and datasource.type:
            db_dialect_type = datasource.type
    logger.info("Agent %d datasource_id=%d, dialect=%s", agent_id, datasource_id, db_dialect_type)

    # ── Step 2: Search vector store for TABLE documents ──
    store = get_vector_store()

    from config.settings import settings

    table_results = store.search(
        search_query,
        agent_id=agent_id,
        vector_type="table",
        top_k=settings.vector_store.table_topk_limit,
        similarity_threshold=settings.vector_store.table_similarity_threshold,
    )
    table_documents = [_doc_to_dict(doc) for doc, _score in table_results]

    recalled_table_names = _extract_table_names(table_documents)
    logger.info(
        "Recalled %d table documents, table names: %s",
        len(table_documents),
        recalled_table_names,
    )

    # ── Step 3: Search for COLUMN documents for recalled tables ──
    column_documents: list[dict[str, Any]] = []

    if recalled_table_names:
        # Search for column documents with a broad query, then filter by table name
        column_results = store.search(
            search_query,
            agent_id=agent_id,
            vector_type="column",
            top_k=100,  # get more candidates then filter
            similarity_threshold=0.0,  # we will filter by tableName metadata
        )
        for doc, _score in column_results:
            doc_table_name = doc.metadata.get("tableName", "")
            if doc_table_name in recalled_table_names:
                column_documents.append(_doc_to_dict(doc))

        logger.info(
            "Retrieved %d column documents for tables: %s",
            len(column_documents),
            recalled_table_names,
        )

    if not table_documents:
        logger.info("No table documents found, schema recall empty")

    return {
        "table_documents": table_documents,
        "column_documents": column_documents,
        "db_dialect_type": db_dialect_type,
    }


def _empty_result(error_message: str) -> dict[str, Any]:
    """Return empty schema recall result with an error message."""
    return {
        "table_documents": [],
        "column_documents": [],
        "db_dialect_type": "",
        "table_relation_exception_output": error_message,
    }


def _extract_table_names(table_documents: list[dict[str, Any]]) -> list[str]:
    """Extract table names from table document metadata."""
    names: list[str] = []
    for doc_dict in table_documents:
        name = doc_dict.get("metadata", {}).get("name", "")
        if name:
            names.append(name)
    return names


def _doc_to_dict(doc) -> dict[str, Any]:
    """Convert a vector_store Document to a plain dict for state storage."""
    return {
        "id": doc.id,
        "text": doc.text,
        "metadata": dict(doc.metadata) if doc.metadata else {},
    }
