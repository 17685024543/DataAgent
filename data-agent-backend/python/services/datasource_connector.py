"""Multi-database connector service for DataAgent.

Supports MySQL, PostgreSQL, Oracle, SQL Server, Dameng, Hive, and H2
using SQLAlchemy for database access. Provides connection testing,
schema metadata extraction, SQL execution with safety constraints,
and logical foreign key relation lookup.
"""

from __future__ import annotations

import logging
import re
from typing import Any

from sqlalchemy import create_engine, inspect, text
from sqlalchemy.engine import Engine
from sqlalchemy.exc import SQLAlchemyError

from config.settings import settings
from db.connection import db_session
from db.repositories import (
    AgentDatasourceRepository,
    DatasourceRepository,
    LogicalRelationRepository,
)

logger = logging.getLogger(__name__)

# ---------------------------------------------------------------------------
# Dialect mapping: datasource.type -> SQLAlchemy driver URL prefix
# ---------------------------------------------------------------------------
_DIALECT_MAP: dict[str, str] = {
    "mysql": "mysql+pymysql",
    "postgresql": "postgresql+psycopg2",
    "postgres": "postgresql+psycopg2",
    "oracle": "oracle+cx_oracle",
    "sqlserver": "mssql+pyodbc",
    "mssql": "mssql+pyodbc",
    "dameng": "dm+dmPython",
    "dm": "dm+dmPython",
    "hive": "hive",
    "h2": "h2",
}

# SQL safety: statements that are allowed (SELECT + WITH for CTEs)
_SELECT_PATTERN = re.compile(
    r"^\s*(?:/\*.*?\*/\s*)*(?:--.*?\n\s*)*(?:WITH\s+|SELECT\s+)",
    re.IGNORECASE | re.DOTALL,
)

# Statements that must be rejected
_FORBIDDEN_KEYWORDS = re.compile(
    r"\b(INSERT|UPDATE|DELETE|DROP|ALTER|CREATE|TRUNCATE|REPLACE|GRANT|REVOKE|MERGE)\b",
    re.IGNORECASE,
)

DEFAULT_TIMEOUT = 30
DEFAULT_MAX_ROWS = 1000


def _build_connection_url(config: dict[str, Any]) -> str:
    """Build a SQLAlchemy connection URL from a datasource config dict.

    Parameters
    ----------
    config : dict
        Must contain ``type``, ``host``, ``port``, ``database_name``,
        ``username``, ``password``.  May also contain ``connection_url``
        which is used as-is when present.

    Returns
    -------
    str
        SQLAlchemy connection URL string.
    """
    # If the config already carries a full connection_url, use it directly.
    raw_url = config.get("connection_url")
    if raw_url and "://" in raw_url:
        return raw_url

    db_type = (config.get("type") or "mysql").lower()
    dialect = _DIALECT_MAP.get(db_type)
    if dialect is None:
        raise ValueError(f"Unsupported database type: {db_type!r}.  Supported: {list(_DIALECT_MAP.keys())}")

    host = config.get("host", "localhost")
    port = config.get("port", 3306)
    database = config.get("database_name", "")
    username = config.get("username", "")
    password = config.get("password", "")

    # Special handling for H2 in-memory / file URLs
    if db_type == "h2":
        if database.startswith("jdbc:h2:"):
            # Strip the jdbc: prefix for SQLAlchemy
            return database.replace("jdbc:", "", 1)
        return f"h2://{database}"

    # Build the standard URL
    from urllib.parse import quote_plus

    encoded_password = quote_plus(password) if password else ""
    encoded_username = quote_plus(username) if username else ""

    if encoded_password:
        auth = f"{encoded_username}:{encoded_password}"
    else:
        auth = encoded_username or ""

    if auth:
        return f"{dialect}://{auth}@{host}:{port}/{database}"
    return f"{dialect}://{host}:{port}/{database}"


def _create_engine(config: dict[str, Any], timeout: int = DEFAULT_TIMEOUT) -> Engine:
    """Create a SQLAlchemy engine from the given datasource config."""
    url = _build_connection_url(config)
    db_type = (config.get("type") or "").lower()

    connect_args: dict[str, Any] = {}
    if db_type in ("mysql",):
        connect_args["connect_timeout"] = timeout
    elif db_type in ("postgresql", "postgres"):
        connect_args["connect_timeout"] = timeout
    elif db_type in ("oracle",):
        connect_args["timeout"] = timeout

    engine = create_engine(
        url,
        pool_size=1,
        max_overflow=0,
        pool_pre_ping=True,
        connect_args=connect_args,
    )
    return engine


def _validate_sql(sql: str) -> None:
    """Validate that the SQL is a safe read-only SELECT statement.

    Raises
    ------
    ValueError
        If the SQL contains forbidden (non-SELECT) statements.
    """
    stripped = sql.strip().rstrip(";").strip()
    if not stripped:
        raise ValueError("Empty SQL statement")

    # Reject obviously dangerous statements first
    if _FORBIDDEN_KEYWORDS.search(stripped):
        raise ValueError(
            "Only SELECT statements are allowed.  "
            "INSERT, UPDATE, DELETE, DROP, ALTER, CREATE, TRUNCATE, etc. are forbidden."
        )

    # Must start with SELECT or WITH (CTE)
    if not _SELECT_PATTERN.match(stripped):
        raise ValueError(
            "Only SELECT statements are allowed.  "
            "The SQL must begin with SELECT or WITH ... SELECT."
        )


# ---------------------------------------------------------------------------
# Public API
# ---------------------------------------------------------------------------


def test_connection(config: dict[str, Any]) -> dict[str, Any]:
    """Test database connectivity.

    Parameters
    ----------
    config : dict
        Datasource connection configuration.

    Returns
    -------
    dict
        ``{"success": bool, "message": str}``
    """
    try:
        engine = _create_engine(config)
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
        engine.dispose()
        return {"success": True, "message": "Connection successful"}
    except Exception as e:
        logger.error("Connection test failed: %s", e)
        return {"success": False, "message": str(e)}


def get_tables(config: dict[str, Any]) -> list[str]:
    """List all table names in the connected database.

    Parameters
    ----------
    config : dict
        Datasource connection configuration.

    Returns
    -------
    list[str]
        Table names.
    """
    engine = _create_engine(config)
    try:
        insp = inspect(engine)
        schema = config.get("schema") or config.get("database_name")
        tables = insp.get_table_names(schema=schema)
        return sorted(tables)
    finally:
        engine.dispose()


def get_columns(config: dict[str, Any], table_name: str) -> list[dict[str, Any]]:
    """List columns for a specific table.

    Parameters
    ----------
    config : dict
        Datasource connection configuration.
    table_name : str
        Name of the table.

    Returns
    -------
    list[dict]
        Each dict contains ``name``, ``type``, ``nullable``,
        ``default``, ``primary_key``, ``comment``.
    """
    engine = _create_engine(config)
    try:
        insp = inspect(engine)
        schema = config.get("schema") or config.get("database_name")
        columns = insp.get_columns(table_name, schema=schema)
        pk_constraint = insp.get_pk_constraint(table_name, schema=schema)
        pk_columns = set(pk_constraint.get("constrained_columns", []) if pk_constraint else [])

        result: list[dict[str, Any]] = []
        for col in columns:
            result.append({
                "name": col.get("name", ""),
                "type": str(col.get("type", "")),
                "nullable": col.get("nullable", True),
                "default": str(col.get("default", "")) if col.get("default") is not None else None,
                "primary_key": col.get("name", "") in pk_columns,
                "comment": col.get("comment", ""),
            })
        return result
    finally:
        engine.dispose()


def execute_sql(
    config: dict[str, Any],
    sql: str,
    timeout: int = DEFAULT_TIMEOUT,
    max_rows: int = DEFAULT_MAX_ROWS,
) -> dict[str, Any]:
    """Execute a read-only SQL query with timeout and row limits.

    Parameters
    ----------
    config : dict
        Datasource connection configuration.
    sql : str
        SQL statement (must be SELECT).
    timeout : int
        Query timeout in seconds.
    max_rows : int
        Maximum number of result rows.

    Returns
    -------
    dict
        ``{"columns": [...], "data": [...], "truncated": bool, "error": str | None}``
    """
    # Validate SQL safety
    try:
        _validate_sql(sql)
    except ValueError as e:
        return {"columns": [], "data": [], "truncated": False, "error": str(e)}

    engine = _create_engine(config, timeout=timeout)
    try:
        with engine.connect() as conn:
            # Set statement timeout where supported
            db_type = (config.get("type") or "").lower()
            if db_type in ("mysql",):
                conn.execute(text(f"SET SESSION MAX_EXECUTION_TIME = {timeout * 1000}"))
            elif db_type in ("postgresql", "postgres"):
                conn.execute(text(f"SET statement_timeout = '{timeout}s'"))

            result = conn.execute(text(sql))

            # Fetch column names
            columns = list(result.keys()) if result.returns_rows else []

            # Fetch rows up to max_rows + 1 to detect truncation
            rows = []
            for i, row in enumerate(result):
                if i >= max_rows:
                    break
                rows.append({col: (str(val) if val is not None else "") for col, val in zip(columns, row)})

            truncated = len(rows) >= max_rows

            return {
                "columns": columns,
                "data": rows,
                "truncated": truncated,
                "error": None,
            }
    except SQLAlchemyError as e:
        logger.error("SQL execution failed: %s", e)
        return {"columns": [], "data": [], "truncated": False, "error": str(e)}
    finally:
        engine.dispose()


def get_logical_relations(
    datasource_id: int,
    table_names: list[str],
) -> list[dict[str, Any]]:
    """Read logical foreign key relations from the logical_relation table.

    Parameters
    ----------
    datasource_id : int
        Datasource ID.
    table_names : list[str]
        Filter relations where source_table_name is in this list.

    Returns
    -------
    list[dict]
        Each dict contains ``source_table``, ``source_column``,
        ``target_table``, ``target_column``, ``relation_type``,
        ``description``.
    """
    if not table_names:
        return []

    with db_session() as session:
        relations = LogicalRelationRepository.get_by_tables(session, datasource_id, table_names)
        return [
            {
                "source_table": r.source_table_name,
                "source_column": r.source_column_name,
                "target_table": r.target_table_name,
                "target_column": r.target_column_name,
                "relation_type": r.relation_type,
                "description": r.description or "",
            }
            for r in relations
        ]


def get_agent_datasource_config(agent_id: int) -> dict[str, Any] | None:
    """Query agent_datasource table for the active datasource, then return
    the full connection config from the datasource table.

    Parameters
    ----------
    agent_id : int
        Agent ID.

    Returns
    -------
    dict or None
        Connection config dict with keys ``id``, ``type``, ``host``,
        ``port``, ``database_name``, ``username``, ``password``,
        ``connection_url``, ``name``.  Returns ``None`` if no active
        datasource is configured for this agent.
    """
    with db_session() as session:
        ds = AgentDatasourceRepository.get_agent_datasource_config(session, agent_id)
        if ds is None:
            return None
        return {
            "id": ds.id,
            "type": ds.type,
            "host": ds.host,
            "port": ds.port,
            "database_name": ds.database_name,
            "username": ds.username,
            "password": ds.password,
            "connection_url": ds.connection_url,
            "name": ds.name,
        }


def get_table_documents_by_datasource(
    datasource_id: int,
    query: str,
) -> list[dict[str, Any]]:
    """Placeholder for schema recall: search table documents by vector similarity.

    This integrates with the vector store service to search for table
    documents filtered by ``datasource_id``.  Returns matched documents
    with table metadata.

    Parameters
    ----------
    datasource_id : int
        Datasource ID to filter by.
    query : str
        Search query for vector similarity.

    Returns
    -------
    list[dict]
        Matched table documents with metadata.
    """
    # This is implemented as a thin wrapper; the actual vector search
    # is performed by the vector_store service.  Nodes call this function
    # for convenience, then the vector_store performs the actual retrieval.
    # Here we return an empty list as a placeholder; callers should
    # use vector_store.search() directly for production use.
    logger.info(
        "get_table_documents_by_datasource called for datasource_id=%d; "
        "use vector_store.search() for actual retrieval",
        datasource_id,
    )
    return []


def get_column_documents_by_table_name(
    datasource_id: int,
    table_names: list[str],
) -> list[dict[str, Any]]:
    """Placeholder for schema recall: search column documents by table names.

    Parameters
    ----------
    datasource_id : int
        Datasource ID to filter by.
    table_names : list[str]
        Table names to search columns for.

    Returns
    -------
    list[dict]
        Matched column documents with metadata.
    """
    logger.info(
        "get_column_documents_by_table_name called for datasource_id=%d, tables=%s; "
        "use vector_store.search() for actual retrieval",
        datasource_id,
        table_names,
    )
    return []
