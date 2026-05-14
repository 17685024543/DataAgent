"""Tests for graph dispatcher routing logic."""

from __future__ import annotations

import json

import pytest
from langgraph.graph import END

from graph.state import (
    EVIDENCE_RECALL_NODE,
    SQL_EXECUTE_NODE,
    SQL_GENERATE_NODE,
    TABLE_RELATION_NODE,
)
from graph.dispatchers.intent_dispatcher import intent_dispatcher
from graph.dispatchers.schema_recall_dispatcher import schema_recall_dispatcher
from graph.dispatchers.semantic_consistency_dispatcher import semantic_consistency_dispatcher


# ── Intent Dispatcher ──


class TestIntentDispatcher:
    """Tests for intent_dispatcher routing."""

    def test_chat_intent_routes_to_end(self, sample_state):
        """Classification '闲聊或无关指令' routes to END."""
        sample_state["intent_recognition_output"] = json.dumps(
            {"classification": "《闲聊或无关指令》"}
        )
        assert intent_dispatcher(sample_state) == END

    def test_data_analysis_intent_routes_to_evidence_recall(self, sample_state):
        """A data-analysis classification routes to EVIDENCE_RECALL_NODE."""
        sample_state["intent_recognition_output"] = json.dumps(
            {"classification": "数据分析"}
        )
        assert intent_dispatcher(sample_state) == EVIDENCE_RECALL_NODE

    def test_null_output_routes_to_end(self, sample_state):
        """None intent_recognition_output routes to END."""
        sample_state["intent_recognition_output"] = None
        assert intent_dispatcher(sample_state) == END

    def test_empty_string_routes_to_end(self, sample_state):
        """Empty string intent_recognition_output routes to END."""
        sample_state["intent_recognition_output"] = ""
        assert intent_dispatcher(sample_state) == END

    def test_invalid_json_routes_to_end(self, sample_state):
        """Malformed JSON routes to END."""
        sample_state["intent_recognition_output"] = "not-json"
        assert intent_dispatcher(sample_state) == END

    def test_missing_classification_routes_to_end(self, sample_state):
        """JSON without 'classification' key routes to END."""
        sample_state["intent_recognition_output"] = json.dumps({"other": "value"})
        assert intent_dispatcher(sample_state) == END

    def test_empty_classification_routes_to_end(self, sample_state):
        """Empty classification value routes to END."""
        sample_state["intent_recognition_output"] = json.dumps({"classification": ""})
        assert intent_dispatcher(sample_state) == END

    def test_dict_input_instead_of_string(self, sample_state):
        """A dict value (already parsed) is handled correctly."""
        sample_state["intent_recognition_output"] = {"classification": "数据分析"}
        assert intent_dispatcher(sample_state) == EVIDENCE_RECALL_NODE


# ── Schema Recall Dispatcher ──


class TestSchemaRecallDispatcher:
    """Tests for schema_recall_dispatcher routing."""

    def test_non_empty_table_documents_routes_to_table_relation(self, sample_state):
        """Non-empty table_documents routes to TABLE_RELATION_NODE."""
        sample_state["table_documents"] = [{"table": "users"}]
        assert schema_recall_dispatcher(sample_state) == TABLE_RELATION_NODE

    def test_empty_table_documents_routes_to_end(self, sample_state):
        """Empty list routes to END."""
        sample_state["table_documents"] = []
        assert schema_recall_dispatcher(sample_state) == END

    def test_none_table_documents_routes_to_end(self, sample_state):
        """None value routes to END."""
        sample_state["table_documents"] = None
        assert schema_recall_dispatcher(sample_state) == END

    def test_missing_key_routes_to_end(self, sample_state):
        """Missing key entirely routes to END."""
        del sample_state["table_documents"]
        assert schema_recall_dispatcher(sample_state) == END


# ── Semantic Consistency Dispatcher ──


class TestSemanticConsistencyDispatcher:
    """Tests for semantic_consistency_dispatcher routing."""

    def test_true_routes_to_sql_execute(self, sample_state):
        """True result routes to SQL_EXECUTE_NODE."""
        sample_state["semantic_consistency_output"] = True
        assert semantic_consistency_dispatcher(sample_state) == SQL_EXECUTE_NODE

    def test_false_routes_to_sql_generate(self, sample_state):
        """False result routes to SQL_GENERATE_NODE (retry)."""
        sample_state["semantic_consistency_output"] = False
        assert semantic_consistency_dispatcher(sample_state) == SQL_GENERATE_NODE

    def test_missing_key_defaults_to_false_routes_to_sql_generate(self, sample_state):
        """Missing key defaults to False, routing to SQL_GENERATE_NODE."""
        del sample_state["semantic_consistency_output"]
        assert semantic_consistency_dispatcher(sample_state) == SQL_GENERATE_NODE
