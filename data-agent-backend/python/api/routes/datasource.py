"""Datasource management endpoints for Java backend proxy.

Provides connection testing, table/column listing, and schema initialization.
"""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter

from api.schemas import DatasourceTableRequest, DatasourceTestRequest, InitSchemaRequest
from services.datasource_connector import (
    execute_sql,
    get_agent_datasource_config,
    get_columns,
    get_tables,
    test_connection,
)

logger = logging.getLogger(__name__)
router = APIRouter()


@router.post("/datasource/test")
async def datasource_test(body: DatasourceTestRequest) -> dict[str, Any]:
    """Test a datasource connection."""
    logger.info("Testing datasource connection: type=%s, host=%s", body.type, body.host)
    config = {k: v for k, v in body.model_dump().items() if v is not None}
    result = test_connection(config)
    logger.info("Datasource test result: %s", result)
    return result


@router.post("/datasource/{datasource_id}/tables")
async def datasource_tables(datasource_id: int, body: DatasourceTableRequest) -> dict[str, Any]:
    """Get table list for a datasource."""
    logger.info("Getting tables for datasource: %d", datasource_id)
    from db.connection import db_session
    from db.repositories import DatasourceRepository

    with db_session() as session:
        ds = DatasourceRepository.get_by_id(session, datasource_id)
        if not ds:
            logger.warn("Datasource not found: %d", datasource_id)
            return {"error": f"Datasource {datasource_id} not found", "tables": []}

        config = {
            "type": ds.type,
            "host": ds.host,
            "port": ds.port,
            "database_name": ds.database_name,
            "username": ds.username,
            "password": ds.password,
            "connection_url": ds.connection_url,
        }
        tables = get_tables(config)
        logger.info("Found %d tables for datasource %d", len(tables), datasource_id)
        return {"tables": tables}


@router.post("/datasource/{datasource_id}/tables/{table_name}/columns")
async def datasource_columns(datasource_id: int, table_name: str) -> dict[str, Any]:
    """Get column info for a table."""
    logger.info("Getting columns for table: %s in datasource: %d", table_name, datasource_id)
    from db.connection import db_session
    from db.repositories import DatasourceRepository

    with db_session() as session:
        ds = DatasourceRepository.get_by_id(session, datasource_id)
        if not ds:
            logger.warn("Datasource not found: %d", datasource_id)
            return {"error": f"Datasource {datasource_id} not found", "columns": []}

        config = {
            "type": ds.type,
            "host": ds.host,
            "port": ds.port,
            "database_name": ds.database_name,
            "username": ds.username,
            "password": ds.password,
            "connection_url": ds.connection_url,
        }
        columns = get_columns(config, table_name)
        logger.info("Found %d columns for table %s in datasource %d", len(columns), table_name, datasource_id)
        return {"columns": columns}


@router.post("/datasource/{datasource_id}/init-schema")
async def init_schema(datasource_id: int, body: InitSchemaRequest) -> dict[str, Any]:
    """Initialize schema: list tables, get columns, create documents, vectorize."""
    logger.info("Initializing schema for datasource: %d, agent: %s, tables: %s", datasource_id, body.agent_id, body.tables)
    from db.connection import db_session
    from db.repositories import DatasourceRepository
    from services.vector_store import Document, get_vector_store

    with db_session() as session:
        ds = DatasourceRepository.get_by_id(session, datasource_id)
        if not ds:
            logger.warn("Datasource not found: %d", datasource_id)
            return {"error": f"Datasource {datasource_id} not found"}

        config = {
            "type": ds.type,
            "host": ds.host,
            "port": ds.port,
            "database_name": ds.database_name,
            "username": ds.username,
            "password": ds.password,
            "connection_url": ds.connection_url,
        }

    tables = get_tables(config)
    store = get_vector_store()
    docs_created = 0

    for table_name in tables:
        columns = get_columns(config, table_name)

        # Create table document
        col_descriptions = "\n".join(
            f"  - {c['name']} ({c['type']}){' [PK]' if c.get('primary_key') else ''}: {c.get('comment', '')}"
            for c in columns
        )
        table_doc_text = f"Table: {table_name}\nColumns:\n{col_descriptions}"

        table_doc = Document(
            text=table_doc_text,
            metadata={
                "agentId": body.agent_id,
                "vectorType": "TABLE",
                "tableName": table_name,
                "datasourceId": datasource_id,
            },
        )
        store.add_documents([table_doc])
        docs_created += 1

        # Create column documents
        for col in columns:
            col_doc = Document(
                text=f"Table: {table_name}, Column: {col['name']} ({col['type']}): {col.get('comment', '')}",
                metadata={
                    "agentId": body.agent_id,
                    "vectorType": "COLUMN",
                    "tableName": table_name,
                    "columnName": col["name"],
                    "datasourceId": datasource_id,
                },
            )
            store.add_documents([col_doc])
            docs_created += 1

    store.save()
    logger.info("Schema initialization completed for datasource %d: %d tables, %d documents", datasource_id, len(tables), docs_created)
    return {"tables_count": len(tables), "documents_created": docs_created}
