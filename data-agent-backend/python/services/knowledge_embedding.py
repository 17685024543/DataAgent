"""Knowledge embedding service for the DataAgent Python backend.

Provides embedding pipeline for agent knowledge and business term documents.
Handles file extraction, text splitting, vectorization, and vector deletion.
"""

from __future__ import annotations

import base64
import io
import logging
from typing import Any

from api.schemas import (
    KnowledgeBatchEmbedRequest,
    KnowledgeBatchEmbedResponse,
    KnowledgeEmbedRequest,
    KnowledgeEmbedResponse,
)
from services.text_splitters import TextSplitterFactory
from services.vector_store import Document, get_vector_store

logger = logging.getLogger(__name__)


def extract_text(file_content: bytes, file_type: str) -> str:
    """Extract text from file content based on file type.

    Args:
        file_content: Raw file content bytes.
        file_type: File extension/type (e.g., "txt", "md", "pdf", "docx").

    Returns:
        Extracted text string.

    Raises:
        ValueError: If file type is not supported.
    """
    file_type = file_type.lower().strip()

    if file_type in ("txt", "md", "markdown"):
        return file_content.decode("utf-8")

    if file_type == "pdf":
        try:
            from pypdf2 import PdfReader

            reader = PdfReader(io.BytesIO(file_content))
            text_parts = []
            for page in reader.pages:
                text = page.extract_text()
                if text:
                    text_parts.append(text)
            return "\n\n".join(text_parts)
        except ImportError:
            raise ValueError("pypdf2 is required for PDF extraction. Install with: pip install pypdf2")

    if file_type in ("docx", "doc"):
        try:
            from docx import Document as DocxDocument

            doc = DocxDocument(io.BytesIO(file_content))
            paragraphs = [p.text for p in doc.paragraphs if p.text.strip()]
            return "\n\n".join(paragraphs)
        except ImportError:
            raise ValueError("python-docx is required for DOCX extraction. Install with: pip install python-docx")

    raise ValueError(f"Unsupported file type: {file_type}. Supported types: txt, md, pdf, docx")


def _build_metadata(
    agent_id: int,
    knowledge_id: int,
    knowledge_type: str,
    extra: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build metadata dictionary for vector store documents.

    Args:
        agent_id: Agent ID.
        knowledge_id: Knowledge ID.
        knowledge_type: "AGENT_KNOWLEDGE" or "BUSINESS_TERM".
        extra: Additional metadata fields.

    Returns:
        Metadata dictionary.
    """
    vector_type = "agentKnowledge" if knowledge_type == "AGENT_KNOWLEDGE" else "businessTerm"
    metadata: dict[str, Any] = {
        "agentId": agent_id,
        "vectorType": vector_type,
    }

    if knowledge_type == "AGENT_KNOWLEDGE":
        metadata["agentKnowledgeId"] = knowledge_id
    else:
        metadata["businessTermId"] = knowledge_id

    if extra:
        metadata.update(extra)

    return metadata


def embed_knowledge(request: KnowledgeEmbedRequest) -> KnowledgeEmbedResponse:
    """Embed a single knowledge item into the vector store.

    Flow:
    1. If file_content provided, Base64 decode and extract text based on file_type.
    2. Otherwise, use content directly (QA/FAQ no-split logic).
    3. For BUSINESS_TERM, use vector_type="businessTerm".
    4. For AGENT_KNOWLEDGE with file, split text using TextSplitter.
    5. Create Document objects with metadata and add to vector store.

    Args:
        request: Knowledge embedding request.

    Returns:
        KnowledgeEmbedResponse indicating success or failure.
    """
    try:
        # Determine text content
        text: str | None = None
        extra_metadata: dict[str, Any] = {}

        if request.file_content:
            # File-based embedding: Base64 decode and extract text
            file_bytes = base64.b64decode(request.file_content)
            if not request.file_type:
                raise ValueError("file_type is required when file_content is provided")
            text = extract_text(file_bytes, request.file_type)
            extra_metadata["sourceFilename"] = request.file_type
        elif request.content:
            # Direct content embedding (QA/FAQ - no splitting)
            text = request.content
        else:
            raise ValueError("Either content or file_content must be provided")

        if not text or not text.strip():
            raise ValueError("Extracted content is empty")

        # Build metadata
        metadata = _build_metadata(
            agent_id=request.agent_id,
            knowledge_id=request.knowledge_id,
            knowledge_type=request.knowledge_type,
            extra=extra_metadata,
        )

        # Determine if splitting is needed
        if request.file_content and request.knowledge_type == "AGENT_KNOWLEDGE":
            # Document type: split text into chunks
            splitter = TextSplitterFactory.create(request.splitter_type)
            chunks = splitter.split_text(text)
            if not chunks:
                raise ValueError("Text splitting produced no chunks")

            documents = [
                Document(text=chunk, metadata=metadata.copy()) for chunk in chunks
            ]
        else:
            # QA/FAQ or BUSINESS_TERM: use entire content as single document
            documents = [Document(text=text, metadata=metadata)]

        # Delete old vectors for this knowledge item (idempotent re-embedding)
        store = get_vector_store()
        store.delete_by_metadata(
            agent_id=request.agent_id,
            knowledge_id=request.knowledge_id,
        )

        # Add documents to vector store
        doc_ids = store.add_documents(documents)
        logger.info(
            "Embedded knowledge: agentId=%s, knowledgeId=%s, type=%s, docCount=%d",
            request.agent_id,
            request.knowledge_id,
            request.knowledge_type,
            len(doc_ids),
        )

        return KnowledgeEmbedResponse(success=True)

    except Exception as e:
        logger.error(
            "Failed to embed knowledge: agentId=%s, knowledgeId=%s, error=%s",
            request.agent_id if hasattr(request, "agent_id") else "unknown",
            request.knowledge_id if hasattr(request, "knowledge_id") else "unknown",
            str(e),
            exc_info=True,
        )
        return KnowledgeEmbedResponse(success=False, error=str(e))


def delete_vectors(knowledge_id: int, vector_type: str | None = None) -> int:
    """Delete vectors by knowledge ID and optional vector type.

    Args:
        knowledge_id: Knowledge ID to delete vectors for.
        vector_type: Optional vector type filter ("agentKnowledge" or "businessTerm").

    Returns:
        Number of deleted documents. Idempotent: returns 0 if no documents exist.
    """
    store = get_vector_store()
    metadata_filter: dict[str, Any] = {"knowledge_id": knowledge_id}
    if vector_type:
        metadata_filter["vector_type"] = vector_type

    deleted = store.delete_by_metadata(**metadata_filter)
    logger.info(
        "Deleted vectors: knowledgeId=%s, vectorType=%s, count=%d",
        knowledge_id,
        vector_type,
        deleted,
    )
    return deleted


def batch_embed_knowledge(request: KnowledgeBatchEmbedRequest) -> KnowledgeBatchEmbedResponse:
    """Embed multiple knowledge items sequentially.

    Each item is processed independently. Exceptions are caught per item
    and returned as individual failures without stopping the batch.

    Args:
        request: Batch embedding request containing a list of items.

    Returns:
        KnowledgeBatchEmbedResponse with per-item success/failure results.
    """
    results: list[KnowledgeEmbedResponse] = []
    for item in request.items:
        result = embed_knowledge(item)
        results.append(result)

    success_count = sum(1 for r in results if r.success)
    logger.info(
        "Batch embedding complete: total=%d, success=%d, failed=%d",
        len(results),
        success_count,
        len(results) - success_count,
    )
    return KnowledgeBatchEmbedResponse(results=results)
