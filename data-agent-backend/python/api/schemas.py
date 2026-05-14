"""Pydantic request/response models for the DataAgent API.

Uses camelCase aliases for JSON serialization to match the Java backend's convention.
"""

from __future__ import annotations

from enum import Enum
from typing import Any

from pydantic import BaseModel, ConfigDict, Field


def _to_camel(string: str) -> str:
    parts = string.split("_")
    return parts[0] + "".join(word.capitalize() for word in parts[1:])


class TextType(str, Enum):
    """Text type markers matching Java TextType enum."""

    JSON = "JSON"
    PYTHON = "PYTHON"
    SQL = "SQL"
    MARK_DOWN = "MARK_DOWN"
    RESULT_SET = "RESULT_SET"
    TEXT = "TEXT"

    @property
    def start_sign(self) -> str | None:
        return _TEXT_TYPE_SIGNS.get(self, (None, None))[0]

    @property
    def end_sign(self) -> str | None:
        return _TEXT_TYPE_SIGNS.get(self, (None, None))[1]

    @classmethod
    def from_start_sign(cls, sign: str) -> TextType:
        for tt, (start, _) in _TEXT_TYPE_SIGNS.items():
            if start == sign:
                return tt
        return cls.TEXT

    def match_end(self, chunk: str) -> bool:
        _, end = _TEXT_TYPE_SIGNS.get(self, (None, None))
        return chunk == end


_TEXT_TYPE_SIGNS: dict[TextType, tuple[str | None, str | None]] = {
    TextType.JSON: ("$$json", "$$$"),
    TextType.PYTHON: ("$$python", "$$$"),
    TextType.SQL: ("$$sql", "$$$"),
    TextType.MARK_DOWN: ("$$markdown-report", "$$$/markdown-report"),
    TextType.RESULT_SET: ("$$result_set", "$$$"),
    TextType.TEXT: (None, None),
}


class GraphRequest(BaseModel):
    """Request model for graph streaming endpoint."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    agent_id: str
    thread_id: str | None = None
    query: str
    human_feedback: bool = False
    human_feedback_content: str | None = None
    rejected_plan: bool = False
    nl2sql_only: bool = False


class GraphNodeResponse(BaseModel):
    """Response model for SSE graph node output."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    agent_id: str = ""
    thread_id: str = ""
    node_name: str = ""
    text_type: TextType = TextType.TEXT
    text: str | None = None
    error: bool = False
    complete: bool = False

    @classmethod
    def make_error(cls, agent_id: str, thread_id: str, text: str) -> GraphNodeResponse:
        return cls(agent_id=agent_id, thread_id=thread_id, text=text, error=True, text_type=TextType.TEXT)

    @classmethod
    def make_complete(cls, agent_id: str, thread_id: str) -> GraphNodeResponse:
        return cls(agent_id=agent_id, thread_id=thread_id, complete=True, text_type=TextType.TEXT)


class DatasourceTestRequest(BaseModel):
    """Request to test a datasource connection."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    connection_url: str | None = None
    type: str | None = None
    host: str | None = None
    port: int | None = None
    database_name: str | None = None
    username: str | None = None
    password: str | None = None


class DatasourceTableRequest(BaseModel):
    """Request for table/column info from a datasource."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    datasource_id: int


class InitSchemaRequest(BaseModel):
    """Request to initialize schema for a datasource."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    datasource_id: int
    agent_id: int


class GenerateTitleRequest(BaseModel):
    """Request to generate a session title."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    agent_id: str
    thread_id: str
    query: str


class HealthResponse(BaseModel):
    """Health check response."""

    status: str = "ok"
    version: str = "1.0.0"


class KnowledgeEmbedRequest(BaseModel):
    """Request model for knowledge embedding."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    knowledge_id: int
    agent_id: int
    knowledge_type: str  # "AGENT_KNOWLEDGE" or "BUSINESS_TERM"
    content: str | None = None
    file_content: str | None = None  # Base64 encoded file content
    file_type: str | None = None
    splitter_type: str | None = None


class KnowledgeEmbedResponse(BaseModel):
    """Response model for knowledge embedding."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    success: bool
    error: str | None = None


class KnowledgeBatchEmbedRequest(BaseModel):
    """Request model for batch knowledge embedding."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    items: list[KnowledgeEmbedRequest]


class KnowledgeBatchEmbedResponse(BaseModel):
    """Response model for batch knowledge embedding."""

    model_config = ConfigDict(alias_generator=_to_camel, populate_by_name=True)

    results: list[KnowledgeEmbedResponse]
