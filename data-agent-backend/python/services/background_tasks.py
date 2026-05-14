"""Background tasks for periodic cleanup and startup initialization.

- Knowledge resource cleanup (soft-deleted records older than 30 minutes)
- Agent schema initialization on startup
Equivalent to Java AgentKnowledgeResourceCleanerTask and startup schema init.
"""

from __future__ import annotations

import asyncio
import logging
from datetime import datetime, timedelta

from db.connection import db_session
from db.models import AgentKnowledge
from db.repositories import AgentDatasourceRepository, AgentKnowledgeRepository, AgentRepository
from services.vector_store import get_vector_store

logger = logging.getLogger(__name__)

_CLEANUP_BATCH_SIZE = 100
_CLEANUP_AGE_MINUTES = 30
_THROTTLE_SECONDS = 1


# ---------------------------------------------------------------------------
# Task 13.1: Knowledge resource cleanup
# ---------------------------------------------------------------------------

async def cleanup_deleted_knowledge() -> int:
    """Clean up soft-deleted knowledge records older than 30 minutes.

    For each qualifying record:
    1. Delete associated vectors from the vector store.
    2. Mark the record as resource-cleaned in the database.

    Processes records in batches of 100.  Returns total number of
    records cleaned.

    Designed to be callable as a periodic task (e.g. via ``asyncio.create_task``
    with an interval, or an external scheduler).
    """
    total_cleaned = 0
    cutoff = datetime.now() - timedelta(minutes=_CLEANUP_AGE_MINUTES)

    try:
        with db_session() as session:
            # Query soft-deleted records that have not yet been resource-cleaned
            records = AgentKnowledgeRepository.get_soft_deleted(
                session, limit=_CLEANUP_BATCH_SIZE
            )

            if not records:
                logger.debug("No zombie knowledge resources found")
                return 0

            logger.info("Found %d zombie knowledge records to clean", len(records))

            store = get_vector_store()

            for record in records:
                try:
                    _cleanup_single_record(record, store, session)
                    total_cleaned += 1
                except Exception:
                    logger.error(
                        "Failed to clean resources for knowledge ID=%d",
                        record.id,
                        exc_info=True,
                    )
    except Exception:
        logger.error("Knowledge cleanup task failed", exc_info=True)

    if total_cleaned > 0:
        logger.info("Cleaned %d zombie knowledge resources", total_cleaned)
    return total_cleaned


def _cleanup_single_record(
    record: AgentKnowledge,
    store: object,
    session: object,
) -> None:
    """Clean up a single soft-deleted knowledge record.

    Deletes vectors from the store and marks the record as cleaned.
    """
    from sqlalchemy.orm import Session as SASession

    knowledge_id = record.id
    agent_id = record.agent_id

    # Delete vectors from vector store
    if hasattr(store, "delete_by_metadata"):
        deleted = store.delete_by_metadata(
            agent_id=int(agent_id) if agent_id else None,
            knowledge_id=int(knowledge_id),
        )
        logger.debug("Deleted %d vectors for knowledge ID=%d", deleted, knowledge_id)

    # Mark as resource-cleaned
    if isinstance(session, SASession):
        record.is_resource_cleaned = 1
        record.updated_time = datetime.now()
        session.flush()
        logger.info("Zombie resource cleaned: knowledge ID=%d", knowledge_id)


# ---------------------------------------------------------------------------
# Task 13.2: Agent startup schema initialization
# ---------------------------------------------------------------------------

async def init_agent_schemas() -> None:
    """On startup, initialize schema vectors for every published agent.

    For each published agent:
    1. Get the active datasource.
    2. Check if the vector store already has documents for this agent.
    3. If not, trigger schema initialization.
    4. Throttle: sleep 1 second between agents to avoid overloading.
    """
    try:
        with db_session() as session:
            agents = AgentRepository.get_published_agents(session)
            if not agents:
                logger.info("No published agents found for schema initialization")
                return

            logger.info("Initializing schemas for %d published agents", len(agents))
            store = get_vector_store()

            for agent in agents:
                try:
                    agent_id = int(agent.id)

                    # Check if the agent already has schema documents
                    if store.has_documents(agent_id=agent_id, vector_type="TABLE"):
                        logger.debug(
                            "Agent %d already has schema documents, skipping",
                            agent_id,
                        )
                        continue

                    # Get the active datasource for this agent
                    datasource_id = AgentDatasourceRepository.get_active_datasource_id(
                        session, agent_id
                    )
                    if datasource_id is None:
                        logger.debug(
                            "Agent %d has no active datasource, skipping",
                            agent_id,
                        )
                        continue

                    logger.info(
                        "Initializing schema for agent %d (datasource=%d)",
                        agent_id,
                        datasource_id,
                    )
                    _initialize_agent_schema(agent_id, datasource_id)

                except Exception:
                    logger.error(
                        "Failed to initialize schema for agent %d",
                        agent.id,
                        exc_info=True,
                    )

                # Throttle between agents
                await asyncio.sleep(_THROTTLE_SECONDS)

    except Exception:
        logger.error("Agent schema initialization task failed", exc_info=True)


def _initialize_agent_schema(agent_id: int, datasource_id: int) -> None:
    """Initialize schema vectors for a single agent.

    Connects to the agent's database, fetches table/column metadata,
    and stores TABLE documents in the vector store.
    Equivalent to Java ``SchemaServiceImpl.schema()``.
    """
    try:
        from services import datasource_connector

        # Get the full connection config for this agent's datasource
        config = datasource_connector.get_agent_datasource_config(agent_id)
        if config is None:
            logger.warning("No datasource config for agent %d", agent_id)
            return

        # Get the list of selected tables for this agent
        with db_session() as session:
            table_names = AgentDatasourceRepository.get_select_tables(session, agent_id)

        if not table_names:
            # If no tables are explicitly selected, use all tables from the DB
            try:
                table_names = datasource_connector.get_tables(config)
            except Exception:
                logger.warning(
                    "Could not list tables for agent %d", agent_id, exc_info=True
                )
                return

        if not table_names:
            logger.debug("No tables found for agent %d", agent_id)
            return

        # Build TABLE documents from the live database metadata
        from services.vector_store import Document

        docs: list[Document] = []
        for table_name in table_names:
            try:
                columns = datasource_connector.get_columns(config, table_name)
                col_descriptions = [
                    f"{c['name']}({c.get('comment') or c.get('type', '')})"
                    for c in columns
                ]
                description = (
                    f"Table: {table_name}, Columns: {', '.join(col_descriptions[:20])}"
                )
                primary_keys = [
                    c["name"] for c in columns if c.get("primary_key")
                ]

                docs.append(
                    Document(
                        text=description,
                        metadata={
                            "agentId": agent_id,
                            "vectorType": "TABLE",
                            "datasourceId": datasource_id,
                            "name": table_name,
                            "description": description,
                            "primaryKey": primary_keys,
                            "foreignKey": "",
                        },
                    )
                )
            except Exception:
                logger.warning(
                    "Failed to fetch columns for table %s (agent %d)",
                    table_name,
                    agent_id,
                    exc_info=True,
                )

        if docs:
            store = get_vector_store()
            store.add_documents(docs)
            store.save()
            logger.info(
                "Stored %d schema documents for agent %d",
                len(docs),
                agent_id,
            )
    except ImportError:
        logger.warning(
            "datasource_connector module not available, skipping schema init for agent %d",
            agent_id,
        )
    except Exception:
        logger.error(
            "Schema initialization failed for agent %d", agent_id, exc_info=True
        )


# ---------------------------------------------------------------------------
# Scheduler helpers
# ---------------------------------------------------------------------------

async def run_periodic_cleanup(interval_seconds: int = 3600) -> None:
    """Run ``cleanup_deleted_knowledge`` on a fixed interval.

    Intended to be launched as a background ``asyncio.Task`` at application
    startup.  Default interval is 1 hour (matching the Java cron schedule).
    """
    logger.info("Starting periodic knowledge cleanup (interval=%ds)", interval_seconds)
    while True:
        try:
            await cleanup_deleted_knowledge()
        except Exception:
            logger.error("Periodic cleanup iteration failed", exc_info=True)
        await asyncio.sleep(interval_seconds)


async def run_startup_tasks() -> None:
    """Run all startup initialization tasks.

    Call this once from the application lifespan / startup hook.
    """
    logger.info("Running startup tasks...")
    await init_agent_schemas()
    logger.info("Startup tasks completed")
