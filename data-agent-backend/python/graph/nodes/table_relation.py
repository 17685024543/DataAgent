"""Table Relation Node -- builds SchemaDTO from documents, calls LLM for fine selection.

Equivalent to Java TableRelationNode. Constructs schema from table/column documents
and logical relations, then calls LLM with mix-selector prompt to filter relevant tables.
"""

from __future__ import annotations

import json
import logging
from typing import Any

from db.connection import db_session
from db.models import SemanticModel
from db.repositories import AgentDatasourceRepository, LogicalRelationRepository
from config.settings import settings
from graph.nodes.node_logging import log_node_entry
from graph.state import (
    AGENT_ID,
    COLUMN_DOCUMENTS,
    EVIDENCE,
    GENERATED_SEMANTIC_MODEL_PROMPT,
    INPUT,
    QUERY_ENHANCE_OUTPUT,
    TABLE_DOCUMENTS,
    TABLE_RELATION_EXCEPTION_OUTPUT,
    TABLE_RELATION_NODE,
    TABLE_RELATION_OUTPUT,
    TABLE_RELATION_RETRY_COUNT,
    DataAgentState,
)
from services.llm_service import call_block
from services.output_converter import extract_json_from_response
from services.prompt_loader import render_prompt

logger = logging.getLogger(__name__)


def _get_canonical_query(state: DataAgentState) -> str:
    """Extract canonical query from state, falling back to raw input."""
    qe = state.get(QUERY_ENHANCE_OUTPUT)
    if qe and isinstance(qe, dict) and qe.get("canonical_query"):
        return qe["canonical_query"]
    return state.get(INPUT, "")


def _build_schema_from_documents(
    table_documents: list[dict[str, Any]],
    column_documents: list[dict[str, Any]],
    logical_foreign_keys: list[str],
    database_name: str = "",
) -> dict[str, Any]:
    """Build a SchemaDTO-like dict from table and column document metadata.

    Mirrors Java SchemaServiceImpl.buildSchemaFromDocuments().
    """
    table_map: dict[str, dict[str, Any]] = {}

    for doc in table_documents:
        meta = doc.get("metadata", {})
        name = meta.get("name", "")
        if not name:
            continue
        table_map[name] = {
            "name": name,
            "description": meta.get("description", ""),
            "column": [],
            "primaryKeys": [],
        }
        pk = meta.get("primaryKey")
        if pk:
            if isinstance(pk, list):
                table_map[name]["primaryKeys"] = pk
            elif isinstance(pk, str) and pk.strip():
                table_map[name]["primaryKeys"] = [pk]

    for doc in column_documents:
        meta = doc.get("metadata", {})
        table_name = meta.get("tableName", "")
        if table_name not in table_map:
            continue
        col: dict[str, Any] = {
            "name": meta.get("name", ""),
            "description": meta.get("description", ""),
            "type": meta.get("type", ""),
        }
        samples_str = meta.get("samples")
        if samples_str:
            try:
                col["data"] = json.loads(samples_str) if isinstance(samples_str, str) else samples_str
            except (json.JSONDecodeError, TypeError):
                pass
        table_map[table_name]["column"].append(col)

    # Extract foreign keys from table document metadata
    foreign_keys: list[str] = []
    for doc in table_documents:
        meta = doc.get("metadata", {})
        fk_str = meta.get("foreignKey", "")
        if fk_str:
            for pair in fk_str.split("、"):  # Chinese comma separator
                pair = pair.strip()
                if "=" in pair:
                    foreign_keys.append(pair)

    # Merge logical foreign keys (preserving order, deduplicating)
    all_foreign_keys = list(dict.fromkeys(foreign_keys + logical_foreign_keys))

    return {
        "name": database_name,
        "table": list(table_map.values()),
        "foreignKeys": all_foreign_keys,
    }


def _build_schema_prompt(schema: dict[str, Any], with_column_type: bool = True) -> str:
    """Format schema dict as prompt string, matching Java PromptHelper.buildMixMacSqlDbPrompt()."""
    parts: list[str] = []
    parts.append(f"【DB_ID】 {schema.get('name', '')}")

    for table in schema.get("table", []):
        tname = table.get("name", "")
        tdesc = table.get("description", "")
        header = f"# Table: {tname}"
        if tdesc and tdesc != tname:
            header += f", {tdesc}"
        parts.append(header)
        parts.append("[")

        col_lines: list[str] = []
        pks = set(table.get("primaryKeys", []))
        for col in table.get("column", []):
            line = "("
            line += col.get("name", "")
            if with_column_type:
                col_type = (col.get("type") or "").upper()
                line += f":{col_type}"
            cdesc = col.get("description", "")
            if cdesc and cdesc != col.get("name", ""):
                line += f", {cdesc}"
            if col.get("name") in pks:
                line += ", Primary Key"
            data = col.get("data", [])
            if data and col.get("name") != "id":
                examples = data[:3]
                line += f", Examples: [{','.join(str(d) for d in examples)}]"
            line += ")"
            col_lines.append(line)

        parts.append(",\n".join(col_lines))
        parts.append("]")

    fks = schema.get("foreignKeys", [])
    if fks:
        parts.append("【Foreign keys】")
        parts.append("\n".join(fks))

    return "\n".join(parts)


async def _fine_select(
    schema: dict[str, Any],
    question: str,
    evidence: str,
) -> dict[str, Any]:
    """Call LLM with mix-selector prompt to filter relevant tables.

    Returns a new schema dict containing only the selected tables.
    """
    schema_info = _build_schema_prompt(schema, with_column_type=True)
    prompt = render_prompt("mix-selector", {
        "schema_info": schema_info,
        "question": question,
        "evidence": evidence or "无",
    })
    logger.debug("Mix-selector prompt built, calling LLM")

    response = await call_block(user_prompt=prompt)
    logger.info("Fine selection LLM response received")

    # Parse JSON array of table names from response
    table_names = extract_json_from_response(response)
    if table_names is None:
        # Try extracting a JSON array from anywhere in the response
        import re
        try:
            match = re.search(r"\[.*?\]", response, re.DOTALL)
            if match:
                table_names = json.loads(match.group(0))
        except (json.JSONDecodeError, TypeError):
            pass

    if not table_names or not isinstance(table_names, list):
        logger.warning("Fine selection returned no valid table list, returning original schema")
        return schema

    # Normalize to lowercase set for case-insensitive matching
    selected = {name.lower() for name in table_names if isinstance(name, str)}
    logger.info("Selected %d tables: %s", len(selected), selected)

    # Filter schema to only include selected tables
    filtered_tables = [
        t for t in schema.get("table", [])
        if t.get("name", "").lower() in selected
    ]
    return {**schema, "table": filtered_tables}


def _build_semantic_model_prompt(
    schema: dict[str, Any],
    agent_id: str,
) -> str:
    """Build semantic model prompt from DB for the selected tables.

    Mirrors Java PromptHelper.buildSemanticModelPrompt() which queries SemanticModel
    by agent_id and table_names, then formats each model's prompt_info.
    """
    table_names = [t["name"] for t in schema.get("table", []) if t.get("name")]
    if not table_names or not agent_id:
        return render_prompt("semantic-model", {"semanticModel": ""})

    try:
        with db_session() as session:
            # Query semantic models matching agent and selected tables
            from sqlalchemy import and_
            models = (
                session.query(SemanticModel)
                .filter(
                    and_(
                        SemanticModel.agent_id == int(agent_id),
                        SemanticModel.status == 1,
                        SemanticModel.table_name.in_(table_names),
                    )
                )
                .all()
            )
            semantic_text = ";\n".join(m.prompt_info for m in models if m.prompt_info)
    except Exception as e:
        logger.warning("Failed to load semantic models: %s", e)
        semantic_text = ""

    return render_prompt("semantic-model", {"semanticModel": semantic_text})


async def table_relation_node(state: DataAgentState) -> dict[str, Any]:
    """Table relation node: build schema, call LLM fine selection, return filtered schema.

    Equivalent to Java TableRelationNode.apply().
    """
    log_node_entry("TableRelationNode", state)

    canonical_query = _get_canonical_query(state)
    table_documents = state.get(TABLE_DOCUMENTS, [])
    column_documents = state.get(COLUMN_DOCUMENTS, [])
    agent_id = state.get(AGENT_ID, "")
    evidence = state.get(EVIDENCE, "")
    retry_count = state.get(TABLE_RELATION_RETRY_COUNT, 0)

    logger.info(
        "[%s] Processing table relation for agent=%s, tables=%d, columns=%d, retry=%d",
        TABLE_RELATION_NODE, agent_id, len(table_documents), len(column_documents), retry_count,
    )

    result: dict[str, Any] = {
        TABLE_RELATION_RETRY_COUNT: retry_count,
        TABLE_RELATION_EXCEPTION_OUTPUT: "",
    }

    try:
        # Get logical foreign keys from DB
        logical_foreign_keys: list[str] = []
        if agent_id:
            try:
                with db_session() as session:
                    datasource_id = AgentDatasourceRepository.get_active_datasource_id(
                        session, int(agent_id)
                    )
                    if datasource_id:
                        relations = LogicalRelationRepository.get_by_datasource_id(
                            session, datasource_id
                        )
                        recalled_table_names = {
                            doc.get("metadata", {}).get("name", "")
                            for doc in table_documents
                            if doc.get("metadata", {}).get("name")
                        }
                        for lr in relations:
                            if (lr.source_table_name in recalled_table_names
                                    or lr.target_table_name in recalled_table_names):
                                fk = (
                                    f"{lr.source_table_name}.{lr.source_column_name}"
                                    f"={lr.target_table_name}.{lr.target_column_name}"
                                )
                                logical_foreign_keys.append(fk)
                        logger.info(
                            "Found %d logical foreign keys for agent %s",
                            len(logical_foreign_keys), agent_id,
                        )
            except Exception as e:
                logger.warning("Failed to load logical relations: %s", e)

        # Build initial schema from documents
        schema = _build_schema_from_documents(
            table_documents, column_documents, logical_foreign_keys
        )

        # Fine selection via LLM (two-stage table filtering)
        schema = await _fine_select(schema, canonical_query, evidence)

        # Build semantic model prompt for selected tables
        semantic_model_prompt = _build_semantic_model_prompt(schema, agent_id)

        result[TABLE_RELATION_OUTPUT] = json.dumps(schema, ensure_ascii=False)
        result[GENERATED_SEMANTIC_MODEL_PROMPT] = semantic_model_prompt
        result[TABLE_RELATION_RETRY_COUNT] = 0
        result[TABLE_RELATION_EXCEPTION_OUTPUT] = ""

        logger.info("[%s] Table relation completed successfully", TABLE_RELATION_NODE)
        return result

    except Exception as e:
        logger.error("[%s] Table relation failed: %s", TABLE_RELATION_NODE, e, exc_info=True)
        max_retries = settings.max_table_relation_retries
        if retry_count + 1 < max_retries:
            # Mark as retryable so the dispatcher retries
            result[TABLE_RELATION_EXCEPTION_OUTPUT] = f"RETRYABLE: {e}"
        else:
            # Max retries exceeded, non-retryable
            result[TABLE_RELATION_EXCEPTION_OUTPUT] = str(e)
        result[TABLE_RELATION_RETRY_COUNT] = retry_count + 1
        return result
