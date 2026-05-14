"""Agent streaming and NL2SQL endpoints.

Provides:
- POST /agent/stream — SSE streaming graph execution
- POST /agent/nl2sql — synchronous SQL generation
"""

from __future__ import annotations

import asyncio
import json
import logging
import uuid
from typing import Any

from fastapi import APIRouter, Request
from sse_starlette.sse import EventSourceResponse

from api.schemas import GraphNodeResponse, GraphRequest, TextType
from graph.builder import get_compiled_graph
from graph.state import (
    AGENT_ID,
    HUMAN_FEEDBACK_DATA,
    HUMAN_REVIEW_ENABLED,
    INPUT,
    IS_ONLY_NL2SQL,
    MULTI_TURN_CONTEXT,
    PLANNER_NODE,
    PLAN_VALIDATION_ERROR,
    SQL_GENERATE_OUTPUT,
    TRACE_THREAD_ID,
)
from services.multi_turn_context import multi_turn_context_manager

logger = logging.getLogger(__name__)
router = APIRouter()

# Per-thread locks for human feedback serialization
_feedback_locks: dict[str, asyncio.Lock] = {}
_feedback_locks_lock = asyncio.Lock()


def _get_feedback_lock(thread_id: str) -> asyncio.Lock:
    """Get or create a per-thread asyncio lock for feedback serialization."""
    # Note: this is a simplified version; in production use a proper lock manager
    if thread_id not in _feedback_locks:
        _feedback_locks[thread_id] = asyncio.Lock()
    return _feedback_locks[thread_id]


class TextTypeMarkerStateMachine:
    """Tracks TextType markers across streaming chunks.

    Handles the start/end sign detection, stripping markers from output,
    and buffering partial markers that may span chunk boundaries.
    """

    def __init__(self):
        self.current_type: TextType = TextType.TEXT
        self._buffer: str = ""

    def process_chunk(self, chunk: str) -> tuple[bool, str | None]:
        """Process a chunk and return (is_marker, text_or_None).

        Returns (True, None) if the chunk was a marker (should not be sent to client).
        Returns (False, text) if the chunk is content (should be sent to client).
        """
        if not chunk:
            return True, None

        # Combine buffer with new chunk
        combined = self._buffer + chunk
        self._buffer = ""

        # Check if we're in TEXT mode and might be starting a new type
        if self.current_type == TextType.TEXT:
            # Check for start markers
            for tt in [TextType.JSON, TextType.PYTHON, TextType.SQL, TextType.MARK_DOWN, TextType.RESULT_SET]:
                start = tt.start_sign
                if start and combined.startswith(start):
                    self.current_type = tt
                    remaining = combined[len(start):]
                    if remaining:
                        return self.process_chunk(remaining)
                    return True, None

            # Check for partial marker at end of chunk (buffer it)
            for tt in [TextType.JSON, TextType.PYTHON, TextType.SQL, TextType.MARK_DOWN, TextType.RESULT_SET]:
                start = tt.start_sign
                if start:
                    for i in range(1, min(len(start), len(combined) + 1)):
                        if combined.endswith(start[:i]):
                            self._buffer = combined[-i:]
                            content = combined[:-i]
                            if content:
                                return False, content
                            return True, None

            return False, combined

        else:
            # We're in a typed mode, check for end marker
            end = self.current_type.end_sign
            if end and end in combined:
                idx = combined.index(end)
                before = combined[:idx]
                after = combined[idx + len(end):]
                self.current_type = TextType.TEXT
                result_parts = []
                if before:
                    result_parts.append(before)
                # Process remaining after end marker
                if after:
                    is_marker, text = self.process_chunk(after)
                    if text:
                        result_parts.append(text)
                content = "".join(result_parts) if result_parts else None
                return False, content

            # Check for partial end marker at chunk boundary
            if end:
                for i in range(1, min(len(end), len(combined) + 1)):
                    if combined.endswith(end[:i]):
                        self._buffer = combined[-i:]
                        content = combined[:-i]
                        if content:
                            return False, content
                        return True, None

            return False, combined


@router.post("/agent/stream")
async def agent_stream(request: Request, body: GraphRequest):
    """SSE streaming endpoint for graph execution."""

    thread_id = body.thread_id or str(uuid.uuid4())
    agent_id = body.agent_id
    query = body.query

    if body.human_feedback_content:
        # Human feedback resume flow
        return EventSourceResponse(
            _handle_feedback_stream(request, body, thread_id, agent_id),
            media_type="text/event-stream",
        )
    else:
        # New query flow
        return EventSourceResponse(
            _handle_new_stream(request, body, thread_id, agent_id, query),
            media_type="text/event-stream",
        )


async def _handle_new_stream(
    request: Request,
    body: GraphRequest,
    thread_id: str,
    agent_id: str,
    query: str,
):
    """Handle a new graph execution stream."""
    multi_turn_context = multi_turn_context_manager.build_context(thread_id)
    multi_turn_context_manager.begin_turn(thread_id, query)

    inputs = {
        IS_ONLY_NL2SQL: body.nl2sql_only,
        INPUT: query,
        AGENT_ID: agent_id,
        HUMAN_REVIEW_ENABLED: body.human_feedback and not body.nl2sql_only,
        MULTI_TURN_CONTEXT: multi_turn_context,
        TRACE_THREAD_ID: thread_id,
    }

    graph = get_compiled_graph()
    config = {"configurable": {"thread_id": thread_id}}
    marker_machine = TextTypeMarkerStateMachine()
    collected_output = []

    try:
        async for event in graph.astream_events(inputs, config=config, version="v2"):
            kind = event.get("event", "")
            if kind != "on_chain_stream":
                continue

            data = event.get("data", {})
            chunk_data = data.get("chunk", {})

            if not isinstance(chunk_data, dict):
                continue

            for node_name, node_output in chunk_data.items():
                if not isinstance(node_output, str) or not node_output:
                    continue

                # Process through marker state machine
                is_marker, text = marker_machine.process_chunk(node_output)

                if is_marker or text is None:
                    continue

                # Track planner output for multi-turn context
                if node_name == PLANNER_NODE:
                    multi_turn_context_manager.append_planner_chunk(thread_id, text)

                collected_output.append(text)

                response = GraphNodeResponse(
                    agent_id=agent_id,
                    thread_id=thread_id,
                    node_name=node_name,
                    text_type=marker_machine.current_type,
                    text=text,
                )

                yield {"event": "message", "data": response.model_dump_json(by_alias=True)}

                # Check for client disconnect
                if await request.is_disconnected():
                    logger.info("Client disconnected for thread %s", thread_id)
                    multi_turn_context_manager.finish_turn(thread_id)
                    return

        # Stream complete
        multi_turn_context_manager.finish_turn(thread_id)
        complete_resp = GraphNodeResponse.make_complete(agent_id, thread_id)
        yield {"event": "complete", "data": complete_resp.model_dump_json(by_alias=True)}

    except Exception as e:
        logger.error("Error in stream for thread %s: %s", thread_id, e, exc_info=True)
        error_resp = GraphNodeResponse.make_error(agent_id, thread_id, f"Error: {e}")
        yield {"event": "error", "data": error_resp.model_dump_json(by_alias=True)}


async def _handle_feedback_stream(
    request: Request,
    body: GraphRequest,
    thread_id: str,
    agent_id: str,
):
    """Handle human feedback resume stream."""
    lock = _get_feedback_lock(thread_id)

    async with lock:
        feedback_data = {
            "feedback": not body.rejected_plan,
            "feedback_content": body.human_feedback_content,
        }

        if body.rejected_plan:
            multi_turn_context_manager.restart_last_turn(thread_id)

        multi_turn_context = multi_turn_context_manager.build_context(thread_id)

        graph = get_compiled_graph()
        config = {"configurable": {"thread_id": thread_id}}

        # Update state with feedback
        graph.update_state(config, {
            HUMAN_FEEDBACK_DATA: feedback_data,
            MULTI_TURN_CONTEXT: multi_turn_context,
        })

        marker_machine = TextTypeMarkerStateMachine()

        try:
            async for event in graph.astream_events(None, config=config, version="v2"):
                kind = event.get("event", "")
                if kind != "on_chain_stream":
                    continue

                data = event.get("data", {})
                chunk_data = data.get("chunk", {})

                if not isinstance(chunk_data, dict):
                    continue

                for node_name, node_output in chunk_data.items():
                    if not isinstance(node_output, str) or not node_output:
                        continue

                    is_marker, text = marker_machine.process_chunk(node_output)
                    if is_marker or text is None:
                        continue

                    if node_name == PLANNER_NODE:
                        multi_turn_context_manager.append_planner_chunk(thread_id, text)

                    response = GraphNodeResponse(
                        agent_id=agent_id,
                        thread_id=thread_id,
                        node_name=node_name,
                        text_type=marker_machine.current_type,
                        text=text,
                    )
                    yield {"event": "message", "data": response.model_dump_json(by_alias=True)}

                    if await request.is_disconnected():
                        return

            multi_turn_context_manager.finish_turn(thread_id)
            complete_resp = GraphNodeResponse.make_complete(agent_id, thread_id)
            yield {"event": "complete", "data": complete_resp.model_dump_json(by_alias=True)}

        except Exception as e:
            logger.error("Error in feedback stream for thread %s: %s", thread_id, e, exc_info=True)
            error_resp = GraphNodeResponse.make_error(agent_id, thread_id, f"Error: {e}")
            yield {"event": "error", "data": error_resp.model_dump_json(by_alias=True)}


@router.post("/agent/nl2sql")
async def agent_nl2sql(body: GraphRequest) -> dict[str, Any]:
    """Synchronous NL2SQL endpoint — runs the graph and returns the SQL."""
    thread_id = body.thread_id or str(uuid.uuid4())
    logger.info("NL2SQL request: agentId=%s, threadId=%s, query=%s", body.agent_id, thread_id, body.query[:100] if body.query else "")

    graph = get_compiled_graph()

    inputs = {
        IS_ONLY_NL2SQL: True,
        INPUT: body.query,
        AGENT_ID: body.agent_id,
        HUMAN_REVIEW_ENABLED: False,
        MULTI_TURN_CONTEXT: "",
        TRACE_THREAD_ID: thread_id,
    }

    config = {"configurable": {"thread_id": thread_id}}
    try:
        result = await graph.ainvoke(inputs, config=config)
        sql = result.get(SQL_GENERATE_OUTPUT, "")
        logger.info("NL2SQL completed: threadId=%s, sql_length=%d", thread_id, len(sql) if sql else 0)
        logger.debug("NL2SQL result SQL: %s", sql)
        return {"sql": sql}
    except Exception as e:
        logger.error("NL2SQL failed: threadId=%s, error=%s", thread_id, e, exc_info=True)
        raise
