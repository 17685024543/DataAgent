"""Multi-turn conversation context manager.

Maintains per-thread conversation history with sliding window,
PlannerNode output tracking, and turn lifecycle management.
Equivalent to Java MultiTurnContextManager.
"""

from __future__ import annotations

import logging
from collections import defaultdict, deque
from dataclasses import dataclass, field
from typing import Any

from config.settings import settings

logger = logging.getLogger(__name__)


@dataclass
class ConversationTurn:
    user_question: str
    ai_plan: str = ""


@dataclass
class PendingTurn:
    user_question: str
    planner_chunks: list[str] = field(default_factory=list)

    @property
    def planner_output(self) -> str:
        return "".join(self.planner_chunks)


class MultiTurnContextManager:
    """Manages multi-turn conversation history per thread.

    - Sliding window of max_turn_history turns
    - PlannerNode streaming output tracking via append_planner_chunk
    - Turn lifecycle: begin_turn -> (append_planner_chunk)* -> finish_turn
    - restart_last_turn: pop last history entry back to pending (for plan rejection)
    """

    def __init__(self, max_turns: int | None = None):
        self._max_turns = max_turns or settings.max_turn_history
        # thread_id -> deque of ConversationTurn
        self._history: dict[str, deque[ConversationTurn]] = defaultdict(
            lambda: deque(maxlen=self._max_turns)
        )
        # thread_id -> PendingTurn
        self._pending: dict[str, PendingTurn] = {}

    def begin_turn(self, thread_id: str, user_question: str) -> None:
        """Start a new conversation turn."""
        self._pending[thread_id] = PendingTurn(user_question=user_question)
        logger.debug("Begin turn for thread %s: %s", thread_id, user_question[:50])

    def append_planner_chunk(self, thread_id: str, chunk: str) -> None:
        """Append a streaming planner output chunk."""
        if thread_id in self._pending:
            self._pending[thread_id].planner_chunks.append(chunk)

    def finish_turn(self, thread_id: str) -> None:
        """Archive the pending turn to history."""
        pending = self._pending.pop(thread_id, None)
        if pending is None:
            return
        turn = ConversationTurn(
            user_question=pending.user_question,
            ai_plan=pending.planner_output,
        )
        self._history[thread_id].append(turn)
        logger.debug("Finished turn for thread %s, history length: %d", thread_id, len(self._history[thread_id]))

    def restart_last_turn(self, thread_id: str) -> None:
        """Pop the last history entry back to pending (for plan rejection).

        When user rejects a plan, we need to restore the context so the
        planner can regenerate with the feedback.
        """
        history = self._history.get(thread_id)
        if history and len(history) > 0:
            last_turn = history.pop()
            self._pending[thread_id] = PendingTurn(user_question=last_turn.user_question)
            logger.debug("Restarted last turn for thread %s", thread_id)

    def build_context(self, thread_id: str) -> str:
        """Build formatted multi-turn context string for prompt injection.

        Format: "用户: ...\nAI计划: ...\n\n用户: ...\nAI计划: ..."
        """
        history = self._history.get(thread_id)
        if not history:
            return ""

        parts = []
        for turn in history:
            part = f"用户: {turn.user_question}"
            if turn.ai_plan:
                part += f"\nAI计划: {turn.ai_plan}"
            parts.append(part)

        return "\n\n".join(parts)

    def get_pending_question(self, thread_id: str) -> str | None:
        """Get the current pending turn's user question."""
        pending = self._pending.get(thread_id)
        return pending.user_question if pending else None

    def clear(self, thread_id: str) -> None:
        """Clear all history for a thread."""
        self._history.pop(thread_id, None)
        self._pending.pop(thread_id, None)


# Global singleton
multi_turn_context_manager = MultiTurnContextManager()
