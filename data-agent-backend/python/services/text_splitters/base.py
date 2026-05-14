"""Base class and protocol for text splitters."""

from __future__ import annotations

from abc import ABC, abstractmethod


class TextSplitter(ABC):
    """Abstract base class for all text splitters.

    Each implementation must provide a ``split_text`` method that takes
    a raw string and returns an ordered list of text chunks.
    """

    @abstractmethod
    def split_text(self, text: str) -> list[str]:
        """Split *text* into chunks and return them as a list."""
        ...
