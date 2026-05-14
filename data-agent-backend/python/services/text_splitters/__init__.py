"""Text splitter services for document chunking.

Provides multiple splitting strategies (token, recursive, sentence,
semantic, paragraph) and a factory for convenient instantiation::

    from services.text_splitters import TextSplitterFactory

    splitter = TextSplitterFactory.create("token", chunk_size=300)
    chunks = splitter.split_text("long document ...")
"""

from services.text_splitters.batching_strategy import EnhancedTokenCountBatchingStrategy
from services.text_splitters.base import TextSplitter
from services.text_splitters.factory import TextSplitterFactory

__all__ = [
    "EnhancedTokenCountBatchingStrategy",
    "TextSplitter",
    "TextSplitterFactory",
]
