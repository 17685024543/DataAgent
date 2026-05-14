"""FastAPI application entry point for DataAgent Python backend.

Provides SSE streaming graph execution, datasource management,
and health check endpoints.
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from api.routes import agent, datasource, generate_title, health, knowledge
from config.settings import settings

logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Startup/shutdown lifecycle manager."""
    # Startup
    logger.info("Starting DataAgent Python backend...")
    _validate_config()

    # Initialize vector store (lazy load from pickle)
    from services.vector_store import init_vector_store
    init_vector_store()

    # Initialize model registry (lazy load from DB)
    from services.model_registry import model_registry
    _ = model_registry.get_chat_model()
    _ = model_registry.get_embedding_model()

    logger.info("DataAgent Python backend started successfully")
    yield

    # Shutdown
    logger.info("Shutting down DataAgent Python backend...")
    from services.vector_store import get_vector_store
    store = get_vector_store()
    store.save()
    logger.info("Vector store saved. Shutdown complete.")


def _validate_config() -> None:
    """Validate critical configuration parameters at startup."""
    errors = []
    if settings.max_sql_retry_count < 1:
        errors.append(f"max_sql_retry_count must be >= 1, got {settings.max_sql_retry_count}")
    if settings.max_plan_repair_attempts < 1:
        errors.append(f"max_plan_repair_attempts must be >= 1, got {settings.max_plan_repair_attempts}")
    if settings.max_python_retry_count < 1:
        errors.append(f"max_python_retry_count must be >= 1, got {settings.max_python_retry_count}")
    threshold = settings.vector_store.default_similarity_threshold
    if not 0.0 <= threshold <= 1.0:
        errors.append(f"similarity_threshold must be in [0, 1], got {threshold}")
    if errors:
        raise ValueError("Configuration validation failed:\n" + "\n".join(errors))


def create_app() -> FastAPI:
    app = FastAPI(
        title="DataAgent Python Backend",
        version="1.0.0",
        lifespan=lifespan,
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    # Mount routes
    app.include_router(health.router, prefix="/api")
    app.include_router(agent.router, prefix="/api")
    app.include_router(datasource.router, prefix="/api")
    app.include_router(generate_title.router, prefix="/api")
    app.include_router(knowledge.router, prefix="/api")

    return app


app = create_app()
