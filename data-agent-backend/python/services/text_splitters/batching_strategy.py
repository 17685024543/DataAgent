"""EnhancedTokenCountBatchingStrategy — dual-limit batching for embedding APIs.

Combines token count limits with max text count limits per batch.
Useful for APIs like DashScope that have both token and text count restrictions.
"""

from __future__ import annotations

import logging
from typing import Any

import tiktoken

logger = logging.getLogger(__name__)


class EnhancedTokenCountBatchingStrategy:
    """Batching strategy with dual limits: max token count + max text count.

    First splits by token budget, then further splits any batch exceeding
    max_text_count. This ensures compliance with APIs that have both constraints.
    """

    def __init__(
        self,
        max_token_count: int = 8000,
        max_text_count: int = 10,
        reserve_percentage: float = 0.05,
        encoding_name: str = "cl100k_base",
    ):
        self._max_token_count = max_token_count
        self._max_text_count = max_text_count
        self._reserve_percentage = reserve_percentage
        self._encoding = tiktoken.get_encoding(encoding_name)
        self._effective_token_limit = int(max_token_count * (1 - reserve_percentage))

    def batch(self, texts: list[str]) -> list[list[str]]:
        """Split texts into batches respecting both token and text count limits.

        Returns:
            List of batches, each batch is a list of text strings.
        """
        if not texts:
            return []

        # Phase 1: split by token count
        token_batches = self._split_by_token_count(texts)

        # Phase 2: split by text count
        final_batches: list[list[str]] = []
        for batch in token_batches:
            if len(batch) <= self._max_text_count:
                final_batches.append(batch)
            else:
                for i in range(0, len(batch), self._max_text_count):
                    final_batches.append(batch[i : i + self._max_text_count])

        logger.debug(
            "Batched %d texts into %d batches (token_limit=%d, text_limit=%d)",
            len(texts),
            len(final_batches),
            self._effective_token_limit,
            self._max_text_count,
        )
        return final_batches

    def _split_by_token_count(self, texts: list[str]) -> list[list[str]]:
        """Split texts into batches where total tokens <= effective_token_limit."""
        batches: list[list[str]] = []
        current_batch: list[str] = []
        current_tokens = 0

        for text in texts:
            token_count = len(self._encoding.encode(text))

            if current_tokens + token_count > self._effective_token_limit and current_batch:
                batches.append(current_batch)
                current_batch = []
                current_tokens = 0

            current_batch.append(text)
            current_tokens += token_count

        if current_batch:
            batches.append(current_batch)

        return batches

    def count_tokens(self, text: str) -> int:
        """Count tokens in a text string."""
        return len(self._encoding.encode(text))
