"""Sentence-level text splitter for Chinese/English mixed text."""

from __future__ import annotations

import logging
import re

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)

# Sentence-ending punctuation for both Chinese and English
_SENTENCE_ENDINGS = re.compile(r"(?<=[。！？.!?])\s*")


class SentenceSplitter(TextSplitter):
    """Split text by sentence boundaries, supporting Chinese and English.

    Handles sentences ending with ``。！？.!?`` and optionally applies a
    sliding window so that neighbouring chunks share sentence overlap.

    Parameters
    ----------
    chunk_size:
        Maximum character length per chunk (default 1000).
    chunk_overlap:
        Number of overlapping *sentences* between consecutive chunks
        (default 1).
    long_sentence_threshold:
        If a single sentence exceeds this length it will be sub-split
        on commas / semicolons (default 200).
    """

    def __init__(
        self,
        chunk_size: int = 1000,
        chunk_overlap: int = 1,
        long_sentence_threshold: int = 200,
    ) -> None:
        self._chunk_size = chunk_size
        self._chunk_overlap = chunk_overlap
        self._long_sentence_threshold = long_sentence_threshold

    def split_text(self, text: str) -> list[str]:
        """Split *text* into sentence-aware chunks."""
        if not text or not text.strip():
            return []

        sentences = self._split_into_sentences(text)
        if not sentences:
            return []

        # Sub-split overly long sentences
        sentences = self._handle_long_sentences(sentences)

        # Merge sentences into chunks respecting chunk_size
        chunks = self._merge_sentences(sentences)
        logger.debug("SentenceSplitter: %d sentences -> %d chunks", len(sentences), len(chunks))
        return chunks

    # ------------------------------------------------------------------
    # Internal helpers
    # ------------------------------------------------------------------

    @staticmethod
    def _split_into_sentences(text: str) -> list[str]:
        """Split *text* on sentence-ending punctuation."""
        parts = _SENTENCE_ENDINGS.split(text)
        return [p.strip() for p in parts if p.strip()]

    def _handle_long_sentences(self, sentences: list[str]) -> list[str]:
        """Sub-split sentences that exceed ``long_sentence_threshold``."""
        result: list[str] = []
        for sent in sentences:
            if len(sent) <= self._long_sentence_threshold:
                result.append(sent)
            else:
                # Split on Chinese/English commas and semicolons
                sub_parts = re.split(r"(?<=[，；,;])\s*", sent)
                for part in sub_parts:
                    part = part.strip()
                    if part:
                        result.append(part)
        return result

    def _merge_sentences(self, sentences: list[str]) -> list[str]:
        """Merge sentences into chunks of at most ``chunk_size`` characters.

        When ``chunk_overlap`` > 0 the last N sentences of the previous
        chunk are prepended to the next chunk.
        """
        chunks: list[str] = []
        current_sentences: list[str] = []
        current_length = 0

        for sent in sentences:
            # +1 accounts for the space / separator we add between sentences
            added_length = len(sent) + (1 if current_sentences else 0)
            if current_length + added_length > self._chunk_size and current_sentences:
                chunks.append(" ".join(current_sentences))
                # Keep the last N sentences for overlap
                if self._chunk_overlap > 0:
                    current_sentences = current_sentences[-self._chunk_overlap :]
                    current_length = sum(len(s) + 1 for s in current_sentences) - 1
                else:
                    current_sentences = []
                    current_length = 0

            current_sentences.append(sent)
            current_length += added_length

        if current_sentences:
            chunks.append(" ".join(current_sentences))

        return chunks
