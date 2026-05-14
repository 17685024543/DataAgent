"""Token-based text splitter using tiktoken."""

from __future__ import annotations

import logging

import tiktoken

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)


class TokenTextSplitter(TextSplitter):
    """Split text by token count using the tiktoken encoder.

    Parameters
    ----------
    chunk_size:
        Maximum number of tokens per chunk (default 500).
    chunk_overlap:
        Number of overlapping tokens between consecutive chunks (default 50).
    encoding_name:
        tiktoken encoding to use (default ``cl100k_base``, used by GPT-4/GPT-3.5).
    """

    def __init__(
        self,
        chunk_size: int = 500,
        chunk_overlap: int = 50,
        encoding_name: str = "cl100k_base",
    ) -> None:
        if chunk_overlap >= chunk_size:
            raise ValueError("chunk_overlap must be smaller than chunk_size")
        self._chunk_size = chunk_size
        self._chunk_overlap = chunk_overlap
        self._encoding = tiktoken.get_encoding(encoding_name)

    def split_text(self, text: str) -> list[str]:
        """Split *text* into chunks of at most ``chunk_size`` tokens."""
        if not text or not text.strip():
            return []

        tokens = self._encoding.encode(text)
        if len(tokens) <= self._chunk_size:
            return [text]

        chunks: list[str] = []
        start = 0
        while start < len(tokens):
            end = start + self._chunk_size
            chunk_tokens = tokens[start:end]
            chunk_text = self._encoding.decode(chunk_tokens)
            if chunk_text.strip():
                chunks.append(chunk_text)
            # Advance by (chunk_size - chunk_overlap) to create overlap
            start += self._chunk_size - self._chunk_overlap

        logger.debug("TokenSplitter: %d tokens -> %d chunks", len(tokens), len(chunks))
        return chunks
