"""Semantic text splitter using embedding similarity."""

from __future__ import annotations

import logging
from typing import Any

import numpy as np

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)


class SemanticTextSplitter(TextSplitter):
    """Split text where semantic topic changes are detected.

    Uses a sliding window of sentences.  Adjacent windows are embedded
    and their cosine similarity is computed.  When similarity drops below
    ``similarity_threshold`` a chunk boundary is inserted.

    Parameters
    ----------
    embedding_model:
        An object with an ``embed_documents(texts: list[str]) -> list[list[float]]``
        method (compatible with the project's ``EmbeddingProxy``).
    chunk_size:
        Soft maximum character length per chunk (default 1500).
    similarity_threshold:
        Cosine-similarity below which a split is triggered (default 0.5).
    window_size:
        Number of sentences per sliding window (default 3).
    """

    def __init__(
        self,
        embedding_model: Any,
        chunk_size: int = 1500,
        similarity_threshold: float = 0.5,
        window_size: int = 3,
    ) -> None:
        if embedding_model is None:
            raise ValueError("SemanticTextSplitter requires an embedding_model")
        self._embedding_model = embedding_model
        self._chunk_size = chunk_size
        self._similarity_threshold = similarity_threshold
        self._window_size = max(window_size, 1)

    def split_text(self, text: str) -> list[str]:
        """Split *text* based on semantic similarity between sliding windows."""
        if not text or not text.strip():
            return []

        sentences = self._split_sentences(text)
        if len(sentences) <= self._window_size:
            return [text]

        # Build window texts
        windows = self._build_windows(sentences)
        if len(windows) < 2:
            return [text]

        # Compute embeddings for each window
        embeddings = self._embedding_model.embed_documents(windows)
        if not embeddings:
            return [text]

        # Detect split points by cosine similarity between consecutive windows
        split_indices: list[int] = []
        for i in range(len(embeddings) - 1):
            sim = self._cosine_similarity(embeddings[i], embeddings[i + 1])
            if sim < self._similarity_threshold:
                # Split after the last sentence of window i
                split_point = min((i + 1) * self._window_size, len(sentences) - 1)
                split_indices.append(split_point)

        # Build chunks from split points
        chunks = self._build_chunks(sentences, split_indices)

        # Enforce chunk_size — further split any chunk that is too long
        final_chunks: list[str] = []
        for chunk in chunks:
            if len(chunk) > self._chunk_size:
                final_chunks.extend(self._force_split(chunk))
            else:
                final_chunks.append(chunk)

        logger.debug(
            "SemanticSplitter: %d sentences, %d split points -> %d chunks",
            len(sentences),
            len(split_indices),
            len(final_chunks),
        )
        return final_chunks

    # ------------------------------------------------------------------
    # Internal helpers
    # ------------------------------------------------------------------

    @staticmethod
    def _split_sentences(text: str) -> list[str]:
        """Split on sentence-ending punctuation (Chinese and English)."""
        import re

        parts = re.split(r"(?<=[。！？.!?])\s*", text)
        return [p.strip() for p in parts if p.strip()]

    def _build_windows(self, sentences: list[str]) -> list[str]:
        """Create sliding windows of ``window_size`` sentences."""
        windows: list[str] = []
        for i in range(0, len(sentences), self._window_size):
            window = sentences[i : i + self._window_size]
            windows.append(" ".join(window))
        return windows

    @staticmethod
    def _build_chunks(sentences: list[str], split_indices: list[int]) -> list[str]:
        """Combine sentences into chunks using the detected split points."""
        chunks: list[str] = []
        prev = 0
        for idx in split_indices:
            chunk = " ".join(sentences[prev:idx])
            if chunk.strip():
                chunks.append(chunk.strip())
            prev = idx
        # Remaining sentences
        tail = " ".join(sentences[prev:])
        if tail.strip():
            chunks.append(tail.strip())
        return chunks

    def _force_split(self, text: str) -> list[str]:
        """Character-level fallback for chunks exceeding ``chunk_size``."""
        result: list[str] = []
        for i in range(0, len(text), self._chunk_size):
            segment = text[i : i + self._chunk_size]
            if segment.strip():
                result.append(segment.strip())
        return result

    @staticmethod
    def _cosine_similarity(a: list[float], b: list[float]) -> float:
        a_arr = np.array(a)
        b_arr = np.array(b)
        norm_a = np.linalg.norm(a_arr)
        norm_b = np.linalg.norm(b_arr)
        if norm_a == 0 or norm_b == 0:
            return 0.0
        return float(np.dot(a_arr, b_arr) / (norm_a * norm_b))
