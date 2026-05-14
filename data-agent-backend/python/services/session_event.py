"""Session event SSE manager.

Manages per-agent Server-Sent Event (SSE) sinks with heartbeat
and auto-cleanup on disconnect.
Equivalent to Java SessionEventPublisher.
"""

from __future__ import annotations

import asyncio
import json
import logging
from collections.abc import AsyncGenerator
from dataclasses import dataclass, field
from typing import Any

logger = logging.getLogger(__name__)

_HEARTBEAT_INTERVAL_SECONDS = 2


@dataclass
class _AgentSink:
    """Internal per-agent SSE sink with subscriber tracking."""

    subscribers: int = 0
    queue: asyncio.Queue[dict[str, Any] | None] = field(default_factory=asyncio.Queue)


class SessionEventManager:
    """Manages per-agent SSE event streams.

    Each agent has its own broadcast queue.  Multiple subscribers
    receive the same events.  A 2-second heartbeat keeps connections alive.
    """

    def __init__(self) -> None:
        self._sinks: dict[int, _AgentSink] = {}
        self._lock = asyncio.Lock()

    async def subscribe(self, agent_id: int) -> AsyncGenerator[str, None]:
        """Yield SSE events for the given agent.

        Returns an async generator that produces SSE-formatted strings.
        A heartbeat comment is sent every 2 seconds to keep the connection alive.
        When the generator is garbage-collected or closed, the subscriber
        count is decremented and the sink is cleaned up if no subscribers remain.
        """
        async with self._lock:
            sink = self._sinks.get(agent_id)
            if sink is None:
                sink = _AgentSink()
                self._sinks[agent_id] = sink
            sink.subscribers += 1

        logger.debug("Subscriber added for agent %d, count=%d", agent_id, sink.subscribers)

        # Per-subscriber queue so each subscriber gets its own copy
        subscriber_queue: asyncio.Queue[dict[str, Any] | None] = asyncio.Queue()

        # Background task to fan-out events from the agent sink to this subscriber
        fan_out_task = asyncio.create_task(
            self._fan_out(sink, subscriber_queue)
        )

        try:
            while True:
                try:
                    event = await asyncio.wait_for(
                        subscriber_queue.get(),
                        timeout=_HEARTBEAT_INTERVAL_SECONDS,
                    )
                    if event is None:
                        # Sink was completed -- signal end
                        break
                    yield self._format_sse(event)
                except asyncio.TimeoutError:
                    # Send heartbeat comment
                    yield ": heartbeat\n\n"
        finally:
            fan_out_task.cancel()
            await self._cleanup(agent_id, sink)

    async def publish(self, agent_id: int, event: dict[str, Any]) -> None:
        """Publish an event to all subscribers of the given agent."""
        sink = self._sinks.get(agent_id)
        if sink is None:
            logger.debug("No active subscribers for agent %d, skipping event", agent_id)
            return
        await sink.queue.put(event)
        logger.debug("Published event to agent %d subscribers", agent_id)

    async def _fan_out(
        self,
        sink: _AgentSink,
        subscriber_queue: asyncio.Queue[dict[str, Any] | None],
    ) -> None:
        """Forward events from the agent sink queue to a per-subscriber queue."""
        try:
            while True:
                event = await sink.queue.get()
                await subscriber_queue.put(event)
                if event is None:
                    break
        except asyncio.CancelledError:
            pass

    async def _cleanup(self, agent_id: int, sink: _AgentSink) -> None:
        """Decrement subscriber count and remove the sink when it reaches zero."""
        async with self._lock:
            sink.subscribers -= 1
            logger.debug(
                "Subscriber removed for agent %d, remaining=%d",
                agent_id,
                sink.subscribers,
            )
            if sink.subscribers <= 0:
                # Ensure the sink is still the one we expect (avoid race)
                if self._sinks.get(agent_id) is sink:
                    del self._sinks[agent_id]
                    # Signal any remaining waiters
                    await sink.queue.put(None)
                    logger.debug("Removed SSE sink for agent %d", agent_id)

    @staticmethod
    def _format_sse(event: dict[str, Any]) -> str:
        """Format a dict as an SSE data block."""
        event_type = event.get("type", "message")
        data = json.dumps(event, ensure_ascii=False)
        return f"event: {event_type}\ndata: {data}\n\n"

    def publish_title_updated(
        self,
        agent_id: int,
        session_id: str,
        title: str,
    ) -> None:
        """Convenience: publish a ``title-updated`` event (fire-and-forget).

        This is a synchronous wrapper that schedules the publish on the
        running event loop.  Matches the Java
        ``SessionEventPublisher.publishTitleUpdated`` method.
        """
        event = {
            "type": "title-updated",
            "sessionId": session_id,
            "title": title,
        }
        try:
            loop = asyncio.get_running_loop()
            loop.create_task(self.publish(agent_id, event))
        except RuntimeError:
            logger.debug("No running event loop, skipping title-updated event for agent %d", agent_id)


# Global singleton
session_event_manager = SessionEventManager()
