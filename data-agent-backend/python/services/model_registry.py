"""Model registry with lazy loading and hot-swap support for Chat and Embedding models."""

from __future__ import annotations

import logging
import threading

from langchain_openai import ChatOpenAI, OpenAIEmbeddings

from db.connection import db_session
from db.repositories import ModelConfigRepository

logger = logging.getLogger(__name__)


class DummyEmbeddingModel:
    """Fallback embedding model when no embedding config is available."""

    def embed_query(self, text: str) -> list[float]:
        logger.warning("DummyEmbeddingModel.embed_query called — no embedding model configured")
        return [0.0] * 1536

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        logger.warning("DummyEmbeddingModel.embed_documents called — no embedding model configured")
        return [[0.0] * 1536 for _ in texts]


class _EmbeddingProxy:
    """Proxy wrapper that delegates to the current embedding model in ModelRegistry.

    This allows InMemoryVectorStore to always use the latest model after hot-swap
    without needing to rebuild the store.
    """

    def __init__(self, registry: ModelRegistry):
        self._registry = registry

    def embed_query(self, text: str) -> list[float]:
        return self._registry.get_embedding_model().embed_query(text)

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        return self._registry.get_embedding_model().embed_documents(texts)


class ModelRegistry:
    """Manages ChatOpenAI and OpenAIEmbeddings instances with lazy loading and hot-swap.

    Uses double-checked locking for thread-safe initialization.
    Models are loaded from the database model_config table on first access.
    Call refresh_chat() / refresh_embedding() to force reload from DB after config changes.
    """

    _chat_model: ChatOpenAI | None = None
    _embedding_model: OpenAIEmbeddings | None = None
    _embedding_proxy: _EmbeddingProxy | None = None
    _lock = threading.Lock()

    def get_chat_model(self) -> ChatOpenAI:
        if self._chat_model is None:
            with self._lock:
                if self._chat_model is None:
                    self._chat_model = self._load_chat_model()
        return self._chat_model

    def get_embedding_model(self) -> OpenAIEmbeddings | DummyEmbeddingModel:
        if self._embedding_model is None:
            with self._lock:
                if self._embedding_model is None:
                    self._embedding_model = self._load_embedding_model()
        return self._embedding_model or DummyEmbeddingModel()

    def get_embedding_proxy(self) -> _EmbeddingProxy:
        if self._embedding_proxy is None:
            with self._lock:
                if self._embedding_proxy is None:
                    self._embedding_proxy = _EmbeddingProxy(self)
        return self._embedding_proxy

    def refresh_chat(self) -> None:
        with self._lock:
            self._chat_model = None
        logger.info("Chat model cache cleared, will reload on next access")

    def refresh_embedding(self) -> None:
        with self._lock:
            self._embedding_model = None
        logger.info("Embedding model cache cleared, will reload on next access")

    def _load_chat_model(self) -> ChatOpenAI:
        with db_session() as session:
            config = ModelConfigRepository.get_active_chat_config(session)
            if not config:
                raise RuntimeError("No active CHAT model config found in database")

            kwargs: dict = {
                "base_url": config.base_url,
                "api_key": config.api_key,
                "model": config.model_name,
                "temperature": config.temperature or 0.7,
                "stream_usage": True,
            }
            if config.max_tokens:
                kwargs["max_tokens"] = config.max_tokens
            if config.completions_path:
                kwargs["completions_path"] = config.completions_path
            if config.proxy_enabled and config.proxy_host:
                proxy_url = self._build_proxy_url(config)
                import httpx

                kwargs["http_client"] = httpx.Client(proxy=proxy_url)

            logger.info("Loaded chat model: %s @ %s", config.model_name, config.base_url)
            return ChatOpenAI(**kwargs)

    def _load_embedding_model(self) -> OpenAIEmbeddings | None:
        with db_session() as session:
            config = ModelConfigRepository.get_active_embedding_config(session)
            if not config:
                logger.warning("No active EMBEDDING model config found, using DummyEmbeddingModel")
                return None

            kwargs: dict = {
                "base_url": config.base_url,
                "api_key": config.api_key,
                "model": config.model_name,
            }
            if config.embeddings_path:
                kwargs["embeddings_path"] = config.embeddings_path
            if config.proxy_enabled and config.proxy_host:
                proxy_url = self._build_proxy_url(config)
                import httpx

                kwargs["http_client"] = httpx.Client(proxy=proxy_url)

            logger.info("Loaded embedding model: %s @ %s", config.model_name, config.base_url)
            return OpenAIEmbeddings(**kwargs)

    @staticmethod
    def _build_proxy_url(config) -> str:
        if config.proxy_username and config.proxy_password:
            return f"http://{config.proxy_username}:{config.proxy_password}@{config.proxy_host}:{config.proxy_port}"
        return f"http://{config.proxy_host}:{config.proxy_port}"


# Global singleton
model_registry = ModelRegistry()
