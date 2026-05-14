"""Recursive character-level text splitter."""

from __future__ import annotations

import logging

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)

_DEFAULT_SEPARATORS = ["\n\n", "\n", "。", ".", " ", ""]


class RecursiveCharacterTextSplitter(TextSplitter):
    """Split text recursively using a prioritised list of separators.

    The splitter tries each separator in order.  If a piece is still too
    long after splitting on the current separator, it recurses with the
    next separator in the list.

    Parameters
    ----------
    chunk_size:
        Maximum character length per chunk (default 1000).
    chunk_overlap:
        Character overlap between consecutive chunks (default 200).
    separators:
        Ordered list of separator strings.  Defaults to
        ``["\\n\\n", "\\n", "。", ".", " ", ""]``.
    """

    def __init__(
        self,
        chunk_size: int = 1000,
        chunk_overlap: int = 200,
        separators: list[str] | None = None,
    ) -> None:
        if chunk_overlap >= chunk_size:
            raise ValueError("chunk_overlap must be smaller than chunk_size")
        self._chunk_size = chunk_size
        self._chunk_overlap = chunk_overlap
        self._separators = separators if separators is not None else list(_DEFAULT_SEPARATORS)

    def split_text(self, text: str) -> list[str]:
        """Split *text* into chunks respecting the separator hierarchy."""
        if not text or not text.strip():
            return []
        chunks = self._recursive_split(text, self._separators)
        logger.debug("RecursiveSplitter: %d chars -> %d chunks", len(text), len(chunks))
        return chunks

    # ------------------------------------------------------------------
    # Internal helpers
    # ------------------------------------------------------------------

    def _recursive_split(self, text: str, separators: list[str]) -> list[str]:
        """Recursively split *text* using *separators* in order."""
        final_chunks: list[str] = []

        if len(text) <= self._chunk_size:
            if text.strip():
                return [text]
            return []

        # Find the appropriate separator
        separator = separators[-1] if separators else ""
        for sep in separators:
            if sep == "" or sep in text:
                separator = sep
                break

        # Split on the chosen separator
        if separator:
            parts = text.split(separator)
        else:
            # Character-level fallback: just split by chunk_size
            parts = [text[i : i + self._chunk_size] for i in range(0, len(text), self._chunk_size)]

        # Merge small parts, recurse on large parts
        current = ""
        for part in parts:
            candidate = (current + separator + part) if current else part
            if len(candidate) <= self._chunk_size:
                current = candidate
            else:
                if current.strip():
                    if len(current) <= self._chunk_size:
                        final_chunks.append(current)
                    else:
                        # Current piece is still too big — recurse with remaining separators
                        remaining_seps = separators[separators.index(separator) + 1 :] if separator in separators else separators[1:]
                        final_chunks.extend(self._recursive_split(current, remaining_seps))
                current = part

        if current.strip():
            if len(current) <= self._chunk_size:
                final_chunks.append(current)
            else:
                remaining_seps = separators[separators.index(separator) + 1 :] if separator in separators else separators[1:]
                final_chunks.extend(self._recursive_split(current, remaining_seps))

        # Apply overlap by merging adjacent chunks with overlap
        if self._chunk_overlap > 0 and len(final_chunks) > 1:
            final_chunks = self._apply_overlap(final_chunks)

        return final_chunks

    def _apply_overlap(self, chunks: list[str]) -> list[str]:
        """Add overlap between consecutive chunks."""
        if self._chunk_overlap <= 0:
            return chunks

        result: list[str] = [chunks[0]]
        for i in range(1, len(chunks)):
            prev = chunks[i - 1]
            # Take the last ``chunk_overlap`` characters from the previous chunk
            overlap_text = prev[-self._chunk_overlap :]
            merged = overlap_text + chunks[i]
            if len(merged) <= self._chunk_size:
                result.append(merged)
            else:
                # If merged is too big, just append the original chunk
                result.append(chunks[i])
        return result
