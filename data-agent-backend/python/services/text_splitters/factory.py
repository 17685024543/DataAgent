"""Factory for creating text splitter instances by type name."""

from __future__ import annotations

import logging
from typing import Any

from services.text_splitters.base import TextSplitter

logger = logging.getLogger(__name__)

# Registry mapping type names to their implementation classes.
# Imported lazily to avoid circular imports and unnecessary dependency loading.
_SPLITTER_REGISTRY: dict[str, str] = {
    "token": "services.text_splitters.token_splitter.TokenTextSplitter",
    "recursive": "services.text_splitters.recursive_splitter.RecursiveCharacterTextSplitter",
    "sentence": "services.text_splitters.sentence_splitter.SentenceSplitter",
    "semantic": "services.text_splitters.semantic_splitter.SemanticTextSplitter",
    "paragraph": "services.text_splitters.paragraph_splitter.ParagraphTextSplitter",
}

_DEFAULT_TYPE = "recursive"


class TextSplitterFactory:
    """Factory that selects and instantiates a :class:`TextSplitter` by type name.

    Usage::

        splitter = TextSplitterFactory.create("token", chunk_size=300)
        chunks = splitter.split_text("some long document ...")

    Supported type names: ``token``, ``recursive``, ``sentence``,
    ``semantic``, ``paragraph``.  The default is ``recursive``.
    """

    @staticmethod
    def create(splitter_type: str | None = None, **kwargs: Any) -> TextSplitter:
        """Create and return a :class:`TextSplitter` instance.

        Parameters
        ----------
        splitter_type:
            One of the registered type names.  If ``None`` or empty the
            default (``recursive``) is used.
        **kwargs:
            Extra keyword arguments forwarded to the splitter constructor.

        Returns
        -------
        TextSplitter
            A concrete splitter instance.

        Raises
        ------
        ValueError
            If *splitter_type* is not a recognised type name.
        """
        if not splitter_type:
            splitter_type = _DEFAULT_TYPE

        key = splitter_type.lower().strip()
        if key not in _SPLITTER_REGISTRY:
            raise ValueError(
                f"Unknown text splitter type: {splitter_type!r}. "
                f"Supported types: {', '.join(sorted(_SPLITTER_REGISTRY))}"
            )

        class_path = _SPLITTER_REGISTRY[key]
        cls = _import_class(class_path)
        logger.info("Creating text splitter: %s", key)
        return cls(**kwargs)

    @staticmethod
    def available_types() -> list[str]:
        """Return the list of registered splitter type names."""
        return sorted(_SPLITTER_REGISTRY)


def _import_class(class_path: str) -> type:
    """Dynamically import a class from a dotted module path."""
    module_path, class_name = class_path.rsplit(".", 1)
    import importlib

    module = importlib.import_module(module_path)
    return getattr(module, class_name)
