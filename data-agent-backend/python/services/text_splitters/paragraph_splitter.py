"""Paragraph-level text splitter."""

from __future__ import annotations

import logging

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)


class ParagraphTextSplitter(TextSplitter):
    """Split text on paragraph boundaries (double newlines).

    Parameters
    ----------
    chunk_size:
        Maximum character length per chunk (default 2000).
    chunk_overlap:
        Number of characters of overlap between consecutive chunks.
        Overlap is extracted smartly from the *end* of the previous
        paragraph so that it aligns on a sentence or word boundary
        (default 200).
    min_paragraph_length:
        Paragraphs shorter than this are merged with the previous chunk
        rather than forming their own chunk (default 50).
    """

    def __init__(
        self,
        chunk_size: int = 2000,
        chunk_overlap: int = 200,
        min_paragraph_length: int = 50,
    ) -> None:
        if chunk_overlap >= chunk_size:
            raise ValueError("chunk_overlap must be smaller than chunk_size")
        self._chunk_size = chunk_size
        self._chunk_overlap = chunk_overlap
        self._min_paragraph_length = min_paragraph_length

    def split_text(self, text: str) -> list[str]:
        """Split *text* into paragraph-aware chunks."""
        if not text or not text.strip():
            return []

        paragraphs = self._split_paragraphs(text)
        if not paragraphs:
            return []

        chunks = self._merge_paragraphs(paragraphs)
        logger.debug("ParagraphSplitter: %d paragraphs -> %d chunks", len(paragraphs), len(chunks))
        return chunks

    # ------------------------------------------------------------------
    # Internal helpers
    # ------------------------------------------------------------------

    @staticmethod
    def _split_paragraphs(text: str) -> list[str]:
        """Split *text* on double newlines (``\\n\\n``)."""
        parts = text.split("\n\n")
        return [p.strip() for p in parts if p.strip()]

    def _merge_paragraphs(self, paragraphs: list[str]) -> list[str]:
        """Merge paragraphs into chunks, respecting ``chunk_size``."""
        chunks: list[str] = []
        current = ""

        for para in paragraphs:
            candidate = (current + "\n\n" + para) if current else para
            if len(candidate) <= self._chunk_size:
                current = candidate
            else:
                # Flush current chunk
                if current.strip():
                    chunks.append(current.strip())
                # If the paragraph itself is too big, force-split it
                if len(para) > self._chunk_size:
                    sub_chunks = self._force_split(para)
                    chunks.extend(sub_chunks[:-1])
                    current = sub_chunks[-1] if sub_chunks else ""
                else:
                    current = para

        if current.strip():
            chunks.append(current.strip())

        # Apply smart overlap
        if self._chunk_overlap > 0 and len(chunks) > 1:
            chunks = self._apply_smart_overlap(chunks)

        return chunks

    def _apply_smart_overlap(self, chunks: list[str]) -> list[str]:
        """Prepend smart overlap from the previous chunk to each subsequent chunk.

        The overlap is extracted from the *end* of the previous chunk and
        aligned to the nearest sentence or word boundary so that it reads
        naturally.
        """
        result: list[str] = [chunks[0]]
        for i in range(1, len(chunks)):
            prev = chunks[i - 1]
            overlap_text = self._extract_overlap(prev)
            merged = overlap_text + "\n\n" + chunks[i]
            if len(merged) <= self._chunk_size:
                result.append(merged)
            else:
                # If the merged chunk would be too large, skip overlap
                result.append(chunks[i])
        return result

    def _extract_overlap(self, text: str) -> str:
        """Extract the last ``chunk_overlap`` characters from *text*.

        Tries to align on a sentence boundary (。！？.!?) first, then
        falls back to a word/space boundary.
        """
        if len(text) <= self._chunk_overlap:
            return text

        tail = text[-self._chunk_overlap :]

        # Try to align on sentence boundary
        for sep in ("。", "！", "？", ".", "!", "?"):
            idx = tail.find(sep)
            if idx != -1:
                return tail[idx + len(sep) :].lstrip()

        # Try to align on word boundary
        idx = tail.find(" ")
        if idx != -1:
            return tail[idx + 1:]

        return tail

    def _force_split(self, text: str) -> list[str]:
        """Character-level fallback for paragraphs exceeding ``chunk_size``."""
        result: list[str] = []
        for i in range(0, len(text), self._chunk_size):
            segment = text[i : i + self._chunk_size]
            if segment.strip():
                result.append(segment.strip())
        return result
