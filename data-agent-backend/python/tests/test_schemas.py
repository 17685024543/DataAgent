"""Tests for Pydantic API schemas."""

from __future__ import annotations

import json

import pytest

from api.schemas import GraphRequest, GraphNodeResponse, TextType


class TestGraphRequest:
    """Tests for GraphRequest schema."""

    def test_camel_case_json_input(self):
        """GraphRequest parses camelCase JSON (alias) correctly."""
        payload = {
            "agentId": "agent-1",
            "threadId": "thread-1",
            "query": "Show me sales",
            "humanFeedback": True,
            "humanFeedbackContent": "Looks good",
            "rejectedPlan": False,
            "nl2sqlOnly": True,
        }
        req = GraphRequest.model_validate(payload)
        assert req.agent_id == "agent-1"
        assert req.thread_id == "thread-1"
        assert req.query == "Show me sales"
        assert req.human_feedback is True
        assert req.human_feedback_content == "Looks good"
        assert req.rejected_plan is False
        assert req.nl2sql_only is True

    def test_snake_case_input_also_works(self):
        """populate_by_name=True allows snake_case field names too."""
        payload = {
            "agent_id": "agent-2",
            "query": "Hello",
        }
        req = GraphRequest.model_validate(payload)
        assert req.agent_id == "agent-2"
        assert req.query == "Hello"

    def test_defaults(self):
        """Optional fields fall back to defaults."""
        payload = {"agentId": "a", "query": "q"}
        req = GraphRequest.model_validate(payload)
        assert req.thread_id is None
        assert req.human_feedback is False
        assert req.human_feedback_content is None
        assert req.rejected_plan is False
        assert req.nl2sql_only is False

    def test_json_roundtrip_camel_case(self):
        """Serialised JSON uses camelCase aliases."""
        req = GraphRequest(agent_id="a", query="q")
        data = json.loads(req.model_dump_json(by_alias=True))
        assert "agentId" in data
        assert "query" in data
        assert "humanFeedback" in data


class TestGraphNodeResponse:
    """Tests for GraphNodeResponse schema."""

    def test_make_error(self):
        """make_error() sets error=True and populates fields."""
        resp = GraphNodeResponse.make_error("agent-1", "thread-1", "Something went wrong")
        assert resp.error is True
        assert resp.text == "Something went wrong"
        assert resp.agent_id == "agent-1"
        assert resp.thread_id == "thread-1"
        assert resp.complete is False
        assert resp.text_type == TextType.TEXT

    def test_make_complete(self):
        """make_complete() sets complete=True."""
        resp = GraphNodeResponse.make_complete("agent-1", "thread-1")
        assert resp.complete is True
        assert resp.agent_id == "agent-1"
        assert resp.thread_id == "thread-1"
        assert resp.error is False
        assert resp.text_type == TextType.TEXT

    def test_default_values(self):
        """Default construction has sensible defaults."""
        resp = GraphNodeResponse()
        assert resp.agent_id == ""
        assert resp.thread_id == ""
        assert resp.node_name == ""
        assert resp.text_type == TextType.TEXT
        assert resp.text is None
        assert resp.error is False
        assert resp.complete is False


class TestTextType:
    """Tests for TextType enum."""

    def test_from_start_sign_json(self):
        """$$json start sign maps to TextType.JSON."""
        assert TextType.from_start_sign("$$json") == TextType.JSON

    def test_from_start_sign_python(self):
        """$$python start sign maps to TextType.PYTHON."""
        assert TextType.from_start_sign("$$python") == TextType.PYTHON

    def test_from_start_sign_sql(self):
        """$$sql start sign maps to TextType.SQL."""
        assert TextType.from_start_sign("$$sql") == TextType.SQL

    def test_from_start_sign_markdown(self):
        """$$markdown-report start sign maps to TextType.MARK_DOWN."""
        assert TextType.from_start_sign("$$markdown-report") == TextType.MARK_DOWN

    def test_from_start_sign_unknown_defaults_to_text(self):
        """Unknown start sign defaults to TextType.TEXT."""
        assert TextType.from_start_sign("$$unknown") == TextType.TEXT

    def test_match_end_json(self):
        """JSON end sign '$$$' matches."""
        assert TextType.JSON.match_end("$$$") is True

    def test_match_end_markdown(self):
        """Markdown end sign '$$$/markdown-report' matches."""
        assert TextType.MARK_DOWN.match_end("$$$/markdown-report") is True

    def test_match_end_wrong_value(self):
        """Non-matching value returns False."""
        assert TextType.JSON.match_end("wrong") is False

    def test_start_sign_property(self):
        """start_sign property returns the correct value."""
        assert TextType.JSON.start_sign == "$$json"
        assert TextType.SQL.start_sign == "$$sql"
        assert TextType.TEXT.start_sign is None

    def test_end_sign_property(self):
        """end_sign property returns the correct value."""
        assert TextType.JSON.end_sign == "$$$"
        assert TextType.MARK_DOWN.end_sign == "$$$/markdown-report"
        assert TextType.TEXT.end_sign is None
