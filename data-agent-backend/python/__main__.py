"""Entry point for the DataAgent Python backend.

Usage:
    python -m __main__              # Start FastAPI server
    python -m __main__ --mcp        # Start MCP server (stdio)
"""

from __future__ import annotations

import asyncio
import logging
import sys

import uvicorn

from config.settings import settings

logging.basicConfig(
    level=getattr(logging, settings.log_level.upper(), logging.INFO),
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s",
)
logger = logging.getLogger(__name__)


def main():
    if "--mcp" in sys.argv:
        logger.info("Starting MCP server (stdio mode)...")
        from services.mcp_server import run_mcp_server
        asyncio.run(run_mcp_server())
    else:
        logger.info("Starting FastAPI server on %s:%d...", settings.server.host, settings.server.port)
        uvicorn.run(
            "api.main:app",
            host=settings.server.host,
            port=settings.server.port,
            reload=settings.server.debug,
            log_level="info",
        )


if __name__ == "__main__":
    main()
