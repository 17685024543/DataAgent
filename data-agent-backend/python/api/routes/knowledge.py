"""Knowledge embedding API routes.

Provides endpoints for embedding knowledge documents and business terms
into the vector store for RAG retrieval.
"""

from __future__ import annotations

import logging

from fastapi import APIRouter

from api.schemas import (
    KnowledgeBatchEmbedRequest,
    KnowledgeBatchEmbedResponse,
    KnowledgeEmbedRequest,
    KnowledgeEmbedResponse,
)
from services.knowledge_embedding import batch_embed_knowledge, delete_vectors, embed_knowledge

logger = logging.getLogger(__name__)
router = APIRouter()


@router.post("/knowledge/embed", response_model=KnowledgeEmbedResponse)
async def knowledge_embed(request: KnowledgeEmbedRequest) -> KnowledgeEmbedResponse:
    """Embed a single knowledge item into the vector store.

    Accepts either direct content (for QA/FAQ) or Base64-encoded file content
    (for documents). Supports AGENT_KNOWLEDGE and BUSINESS_TERM types.

    For AGENT_KNOWLEDGE with file content, the text is split using the
    configured splitter type before embedding.
    """
    return embed_knowledge(request)


@router.post("/knowledge/delete-vector", response_model=KnowledgeEmbedResponse)
async def knowledge_delete_vector(request: KnowledgeEmbedRequest) -> KnowledgeEmbedResponse:
    """Delete vectors by knowledge ID.

    Idempotent: returns success even if no matching vectors exist.
    """
    try:
        vector_type = None
        if request.knowledge_type == "AGENT_KNOWLEDGE":
            vector_type = "agentKnowledge"
        elif request.knowledge_type == "BUSINESS_TERM":
            vector_type = "businessTerm"

        delete_vectors(
            knowledge_id=request.knowledge_id,
            vector_type=vector_type,
        )
        return KnowledgeEmbedResponse(success=True)
    except Exception as e:
        logger.error(
            "Failed to delete vectors: knowledgeId=%s, error=%s",
            request.knowledge_id,
            str(e),
            exc_info=True,
        )
        return KnowledgeEmbedResponse(success=False, error=str(e))


@router.post("/knowledge/batch-embed", response_model=KnowledgeBatchEmbedResponse)
async def knowledge_batch_embed(request: KnowledgeBatchEmbedRequest) -> KnowledgeBatchEmbedResponse:
    """Batch embed multiple knowledge items.

    Each item is processed independently. Failures in one item do not
    affect other items in the batch.
    """
    return batch_embed_knowledge(request)
