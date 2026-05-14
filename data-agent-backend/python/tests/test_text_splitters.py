"""Tests for text splitter implementations."""

from __future__ import annotations

import pytest

from services.text_splitters.recursive_splitter import RecursiveCharacterTextSplitter
from services.text_splitters.factory import TextSplitterFactory


class TestRecursiveCharacterTextSplitter:
    """Tests for RecursiveCharacterTextSplitter."""

    def test_split_long_text_respects_chunk_size(self):
        """Chunks must not exceed chunk_size (except where a single unit exceeds it)."""
        chunk_size = 200
        splitter = RecursiveCharacterTextSplitter(chunk_size=chunk_size, chunk_overlap=0)
        # Create text that is clearly longer than chunk_size
        text = "Hello world. " * 100  # ~1300 chars
        chunks = splitter.split_text(text)
        assert len(chunks) > 1, "Expected multiple chunks for long text"
        for chunk in chunks:
            # Each chunk should be at most chunk_size (allow small tolerance for separator merging)
            assert len(chunk) <= chunk_size + 10, f"Chunk too large: {len(chunk)} chars"

    def test_split_short_text_returns_single_chunk(self):
        """Text shorter than chunk_size should come back as a single chunk."""
        splitter = RecursiveCharacterTextSplitter(chunk_size=1000, chunk_overlap=0)
        text = "Short text that fits in one chunk."
        chunks = splitter.split_text(text)
        assert chunks == [text]

    def test_split_empty_string_returns_empty_list(self):
        """Empty or whitespace-only input returns an empty list."""
        splitter = RecursiveCharacterTextSplitter(chunk_size=100, chunk_overlap=0)
        assert splitter.split_text("") == []
        assert splitter.split_text("   ") == []
        assert splitter.split_text("\n\n") == []

    def test_overlap_is_applied(self):
        """When chunk_overlap > 0, consecutive chunks should share trailing text."""
        chunk_size = 50
        chunk_overlap = 10
        splitter = RecursiveCharacterTextSplitter(
            chunk_size=chunk_size, chunk_overlap=chunk_overlap,
        )
        # Build text that will produce multiple chunks
        text = "Sentence number {}. ".format(1) * 20
        chunks = splitter.split_text(text)
        assert len(chunks) > 1, "Expected multiple chunks"
        # The second chunk should start with the last `chunk_overlap` chars of the first
        first_tail = chunks[0][-chunk_overlap:]
        assert chunks[1].startswith(first_tail), (
            f"Expected overlap: chunk[1] should start with '{first_tail}'"
        )

    def test_overlap_must_be_less_than_chunk_size(self):
        """Constructor raises ValueError when overlap >= chunk_size."""
        with pytest.raises(ValueError, match="chunk_overlap must be smaller than chunk_size"):
            RecursiveCharacterTextSplitter(chunk_size=100, chunk_overlap=100)

    def test_custom_separators(self):
        """Custom separators are used for splitting."""
        splitter = RecursiveCharacterTextSplitter(
            chunk_size=30, chunk_overlap=0, separators=["|"],
        )
        text = "aaa|bbb|ccc|ddd|eee|fff"
        chunks = splitter.split_text(text)
        assert len(chunks) > 1
        # No chunk should contain the separator (unless it was merged)
        for chunk in chunks:
            assert len(chunk) <= 30


class TestTextSplitterFactory:
    """Tests for TextSplitterFactory.create()."""

    def test_create_recursive_returns_recursive_splitter(self):
        """Factory with 'recursive' returns a RecursiveCharacterTextSplitter."""
        splitter = TextSplitterFactory.create("recursive", chunk_size=500, chunk_overlap=50)
        assert isinstance(splitter, RecursiveCharacterTextSplitter)

    def test_create_none_returns_default(self):
        """Factory with None defaults to recursive splitter."""
        splitter = TextSplitterFactory.create(None, chunk_size=500, chunk_overlap=50)
        assert isinstance(splitter, RecursiveCharacterTextSplitter)

    def test_create_empty_string_returns_default(self):
        """Factory with empty string defaults to recursive splitter."""
        splitter = TextSplitterFactory.create("", chunk_size=500, chunk_overlap=50)
        assert isinstance(splitter, RecursiveCharacterTextSplitter)

    def test_create_unknown_type_raises_value_error(self):
        """Factory with an unknown type raises ValueError."""
        with pytest.raises(ValueError, match="Unknown text splitter type"):
            TextSplitterFactory.create("nonexistent_type")

    def test_available_types_includes_recursive(self):
        """available_types() includes 'recursive'."""
        types = TextSplitterFactory.available_types()
        assert "recursive" in types

    def test_available_types_includes_all_registered(self):
        """available_types() includes all five registered splitter types."""
        types = TextSplitterFactory.available_types()
        for expected in ("token", "recursive", "sentence", "semantic", "paragraph"):
            assert expected in types, f"Missing splitter type: {expected}"
