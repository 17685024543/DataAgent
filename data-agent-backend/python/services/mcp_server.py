"""MCP server exposing DataAgent tools for external clients (e.g. Claude Desktop).

Provides two tools:
- listAgents: Query agents from the database with optional status/keyword filters.
- nl2sql: Convert a natural language query to SQL using the DataAgent graph.

Uses stdio transport for communication with MCP clients.
"""

from __future__ import annotations

import json
import logging
import uuid

from mcp.server import Server

from db.connection import db_session
from db.repositories import AgentRepository
from graph.builder import get_compiled_graph
from graph.state import (
    AGENT_ID,
    HUMAN_REVIEW_ENABLED,
    INPUT,
    IS_ONLY_NL2SQL,
    MULTI_TURN_CONTEXT,
    SQL_GENERATE_OUTPUT,
    SQL_EXECUTE_OUTPUT,
    TRACE_THREAD_ID,
)

logger = logging.getLogger(__name__)

server = Server("data-agent")


@server.tool()
def list_agents(
    status: str | None = None,
    keyword: str | None = None,
) -> str:
    """Query intelligent agents from the database.

    Supports filtering by status (e.g. 'draft', 'published', 'offline')
    and searching by keyword against agent names.

    Args:
        status: Filter agents by status (e.g. 'published', 'draft', 'offline').
        keyword: Search keyword to match against agent names.

    Returns:
        JSON string containing a list of agents with id, name, description, and status.
    """
    with db_session() as session:
        agents = AgentRepository.search_agents(session, keyword=keyword, status=status)

    result = [
        {
            "id": a.id,
            "name": a.name,
            "description": a.description or "",
            "status": a.status or "",
        }
        for a in agents
    ]
    return json.dumps(result, ensure_ascii=False)


@server.tool()
async def nl2sql(
    query: str,
    agent_id: str,
) -> str:
    """Convert a natural language query to SQL using the DataAgent workflow.

    Invokes the full DataAgent graph pipeline with NL2SQL-only mode enabled,
    which skips planning and report generation and goes straight to SQL generation
    and execution.

    Args:
        query: Natural language query describing the desired data, e.g. 'query top 10 products by sales'.
        agent_id: The ID of the agent to use for NL2SQL conversion.

    Returns:
        JSON string containing the generated SQL and execution result.
    """
    if not query.strip():
        return json.dumps({"error": "query must not be empty"}, ensure_ascii=False)
    if not agent_id.strip():
        return json.dumps({"error": "agent_id must not be empty"}, ensure_ascii=False)

    thread_id = str(uuid.uuid4())
    inputs = {
        IS_ONLY_NL2SQL: True,
        INPUT: query,
        AGENT_ID: agent_id,
        HUMAN_REVIEW_ENABLED: False,
        MULTI_TURN_CONTEXT: "",
        TRACE_THREAD_ID: thread_id,
    }

    config = {"configurable": {"thread_id": thread_id}}

    graph = get_compiled_graph()
    try:
        result = await graph.ainvoke(inputs, config=config)
    except Exception as e:
        logger.error("nl2sql graph invocation failed: %s", e, exc_info=True)
        return json.dumps({"error": str(e)}, ensure_ascii=False)

    sql = result.get(SQL_GENERATE_OUTPUT, "")
    execution_result = result.get(SQL_EXECUTE_OUTPUT, {})

    return json.dumps(
        {
            "sql": sql,
            "execution_result": execution_result,
        },
        ensure_ascii=False,
    )


async def run_mcp_server() -> None:
    """Start the MCP server using stdio transport.

    This is the main entry point for running the MCP server. It can be called
    from ``__main__`` or from the application lifespan.
    """
    from mcp.server.stdio import stdio_server

    logger.info("Starting DataAgent MCP server (stdio transport)...")

    async with stdio_server() as (read_stream, write_stream):
        await server.run(
            read_stream,
            write_stream,
            server.create_initialization_options(),
        )
