"""Vector store service with InMemoryVectorStore, metadata filtering, and optional ES integration."""

from __future__ import annotations

import logging
import os
import pickle
import threading
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import numpy as np

from config.settings import settings
from db.connection import db_session
from db.repositories import AgentKnowledgeRepository, BusinessKnowledgeRepository

logger = logging.getLogger(__name__)


@dataclass
class Document:
    """A document with text content and metadata for vector storage."""

    id: str = field(default_factory=lambda: str(uuid.uuid4()))
    text: str = ""
    metadata: dict[str, Any] = field(default_factory=dict)
    embedding: list[float] | None = None


class InMemoryVectorStore:
    """In-memory vector store with pickle file persistence.

    Supports metadata filtering, similarity search, and CRUD operations.
    Uses an embedding proxy model so that model hot-swaps don't require store rebuilds.
    """

    def __init__(self, embedding_model=None, persist_path: str | None = None):
        self._embedding_model = embedding_model
        self._persist_path = persist_path or settings.vector_store.persist_path
        self._documents: list[Document] = []
        self._lock = threading.Lock()
        self._loaded = False

    def _ensure_loaded(self) -> None:
        if not self._loaded:
            self.load()

    def load(self) -> None:
        """Load vector store from pickle file if it exists."""
        path = Path(self._persist_path)
        if path.exists():
            try:
                with open(path, "rb") as f:
                    self._documents = pickle.load(f)
                logger.info("Loaded %d documents from %s", len(self._documents), self._persist_path)
            except Exception as e:
                logger.warning("Failed to load vector store from %s: %s", path, e)
                self._documents = []
        self._loaded = True

    def save(self) -> None:
        """Persist vector store to pickle file."""
        path = Path(self._persist_path)
        path.parent.mkdir(parents=True, exist_ok=True)
        with open(path, "wb") as f:
            pickle.dump(self._documents, f)
        logger.info("Saved %d documents to %s", len(self._documents), self._persist_path)

    def add_documents(self, documents: list[Document]) -> list[str]:
        """Add documents to the store. Generates embeddings if not provided."""
        self._ensure_loaded()
        ids = []
        texts_to_embed = []
        docs_needing_embedding = []

        for doc in documents:
            if doc.embedding is None:
                texts_to_embed.append(doc.text)
                docs_needing_embedding.append(doc)

        if texts_to_embed and self._embedding_model:
            embeddings = self._embedding_model.embed_documents(texts_to_embed)
            for doc, emb in zip(docs_needing_embedding, embeddings):
                doc.embedding = emb

        with self._lock:
            for doc in documents:
                self._documents.append(doc)
                ids.append(doc.id)

        return ids

    def search(
        self,
        query: str,
        *,
        agent_id: int | None = None,
        vector_type: str | None = None,
        top_k: int | None = None,
        similarity_threshold: float | None = None,
    ) -> list[tuple[Document, float]]:
        """Search for similar documents with optional metadata filtering."""
        self._ensure_loaded()

        if top_k is None:
            top_k = settings.vector_store.default_topk_limit
        if similarity_threshold is None:
            similarity_threshold = settings.vector_store.default_similarity_threshold

        # Filter documents by metadata
        candidates = self._filter_documents(agent_id=agent_id, vector_type=vector_type)

        if not candidates or not self._embedding_model:
            return []

        # Generate query embedding
        query_embedding = self._embedding_model.embed_query(query)

        # Compute similarities
        results: list[tuple[Document, float]] = []
        for doc in candidates:
            if doc.embedding is None:
                continue
            similarity = self._cosine_similarity(query_embedding, doc.embedding)
            if similarity >= similarity_threshold:
                results.append((doc, similarity))

        # Sort by similarity descending and return top_k
        results.sort(key=lambda x: x[1], reverse=True)
        return results[:top_k]

    def delete_by_metadata(
        self,
        agent_id: int | None = None,
        vector_type: str | None = None,
        knowledge_id: int | None = None,
    ) -> int:
        """Delete documents matching metadata filters. Returns count of deleted docs."""
        self._ensure_loaded()
        with self._lock:
            before = len(self._documents)
            self._documents = [
                d
                for d in self._documents
                if not self._matches_metadata(d, agent_id=agent_id, vector_type=vector_type, knowledge_id=knowledge_id)
            ]
            return before - len(self._documents)

    def delete_by_vector_type(self, vector_type: str) -> int:
        """Delete all documents of a given vector type."""
        return self.delete_by_metadata(vector_type=vector_type)

    def delete_by_ids(self, ids: list[str]) -> int:
        """Delete documents by their IDs."""
        self._ensure_loaded()
        id_set = set(ids)
        with self._lock:
            before = len(self._documents)
            self._documents = [d for d in self._documents if d.id not in id_set]
            return before - len(self._documents)

    def has_documents(self, agent_id: int | None = None, vector_type: str | None = None) -> bool:
        """Lightweight existence check (equivalent to top_k=1 search)."""
        self._ensure_loaded()
        for doc in self._documents:
            if self._matches_metadata(doc, agent_id=agent_id, vector_type=vector_type):
                return True
        return False

    def get_document_count(self) -> int:
        self._ensure_loaded()
        return len(self._documents)

    def _filter_documents(
        self,
        agent_id: int | None = None,
        vector_type: str | None = None,
    ) -> list[Document]:
        if agent_id is None and vector_type is None:
            return self._documents
        return [
            d for d in self._documents if self._matches_metadata(d, agent_id=agent_id, vector_type=vector_type)
        ]

    @staticmethod
    def _matches_metadata(
        doc: Document,
        agent_id: int | None = None,
        vector_type: str | None = None,
        knowledge_id: int | None = None,
    ) -> bool:
        if agent_id is not None and doc.metadata.get("agentId") != agent_id:
            return False
        if vector_type is not None and doc.metadata.get("vectorType") != vector_type:
            return False
        if knowledge_id is not None and doc.metadata.get("knowledgeId") != knowledge_id:
            return False
        return True

    @staticmethod
    def _cosine_similarity(a: list[float], b: list[float]) -> float:
        a_arr = np.array(a)
        b_arr = np.array(b)
        norm_a = np.linalg.norm(a_arr)
        norm_b = np.linalg.norm(b_arr)
        if norm_a == 0 or norm_b == 0:
            return 0.0
        return float(np.dot(a_arr, b_arr) / (norm_a * norm_b))


class ElasticsearchVectorStore:
    """Elasticsearch-based vector store (optional, configured via settings)."""

    def __init__(self, embedding_model=None, es_url: str | None = None):
        self._embedding_model = embedding_model
        self._es_url = es_url or settings.vector_store.elasticsearch_url
        self._client = None
        self._index_name = "data_agent_vectors"

    def _get_client(self):
        if self._client is None:
            from elasticsearch import Elasticsearch

            self._client = Elasticsearch(self._es_url)
        return self._client

    def add_documents(self, documents: list[Document]) -> list[str]:
        client = self._get_client()
        ids = []
        for doc in documents:
            if doc.embedding is None and self._embedding_model:
                doc.embedding = self._embedding_model.embed_query(doc.text)
            body = {
                "text": doc.text,
                "metadata": doc.metadata,
                "embedding": doc.embedding,
            }
            client.index(index=self._index_name, id=doc.id, body=body)
            ids.append(doc.id)
        client.indices.refresh(index=self._index_name)
        return ids

    def search(
        self,
        query: str,
        *,
        agent_id: int | None = None,
        vector_type: str | None = None,
        top_k: int | None = None,
        similarity_threshold: float | None = None,
    ) -> list[tuple[Document, float]]:
        client = self._get_client()
        if top_k is None:
            top_k = settings.vector_store.default_topk_limit

        query_embedding = self._embedding_model.embed_query(query) if self._embedding_model else []

        filter_clauses = []
        if agent_id is not None:
            filter_clauses.append({"term": {"metadata.agentId": agent_id}})
        if vector_type is not None:
            filter_clauses.append({"term": {"metadata.vectorType": vector_type}})

        body = {
            "size": top_k,
            "query": {
                "bool": {
                    "must": [
                        {
                            "knn": {
                                "embedding": {
                                    "vector": query_embedding,
                                    "k": top_k,
                                }
                            }
                        }
                    ],
                    "filter": filter_clauses if filter_clauses else {"match_all": {}},
                }
            },
        }

        resp = client.search(index=self._index_name, body=body)
        results = []
        for hit in resp["hits"]["hits"]:
            doc = Document(
                id=hit["_id"],
                text=hit["_source"]["text"],
                metadata=hit["_source"].get("metadata", {}),
                embedding=hit["_source"].get("embedding"),
            )
            score = hit["_score"]
            results.append((doc, score))
        return results

    def delete_by_metadata(self, agent_id=None, vector_type=None, knowledge_id=None) -> int:
        client = self._get_client()
        filter_clauses = []
        if agent_id is not None:
            filter_clauses.append({"term": {"metadata.agentId": agent_id}})
        if vector_type is not None:
            filter_clauses.append({"term": {"metadata.vectorType": vector_type}})
        if knowledge_id is not None:
            filter_clauses.append({"term": {"metadata.knowledgeId": knowledge_id}})

        if not filter_clauses:
            return 0

        body = {"query": {"bool": {"filter": filter_clauses}}}
        resp = client.delete_by_query(index=self._index_name, body=body)
        return resp.get("deleted", 0)


class DynamicFilterService:
    """Builds metadata filter expressions by querying MySQL for valid document IDs."""

    @staticmethod
    def get_valid_knowledge_ids(agent_id: int, vector_type: str) -> list[int]:
        """Query MySQL for active (non-deleted, recall-enabled) knowledge IDs."""
        with db_session() as session:
            if vector_type == "AGENT_KNOWLEDGE":
                return AgentKnowledgeRepository.get_active_knowledge_ids(session, agent_id, "")
            elif vector_type == "BUSINESS_TERM":
                return BusinessKnowledgeRepository.get_active_knowledge_ids(session, agent_id)
            return []


def batch_delete_vectors(
    store: InMemoryVectorStore,
    agent_id: int | None = None,
    vector_type: str | None = None,
    knowledge_id: int | None = None,
) -> int:
    """Batch delete vectors with dedup logic. Returns count of deleted docs."""
    total_deleted = 0
    # Loop until no more matching documents
    while True:
        deleted = store.delete_by_metadata(
            agent_id=agent_id, vector_type=vector_type, knowledge_id=knowledge_id
        )
        if deleted == 0:
            break
        total_deleted += deleted
    return total_deleted


# Global vector store singleton
_vector_store: InMemoryVectorStore | None = None


def get_vector_store() -> InMemoryVectorStore:
    global _vector_store
    if _vector_store is None:
        from services.model_registry import model_registry

        _vector_store = InMemoryVectorStore(
            embedding_model=model_registry.get_embedding_proxy(),
            persist_path=settings.vector_store.persist_path,
        )
    return _vector_store


def init_vector_store() -> None:
    """Initialize the global vector store (call at startup)."""
    store = get_vector_store()
    store.load()
    logger.info("Vector store initialized with %d documents", store.get_document_count())
