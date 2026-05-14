"""DataAgentState — LangGraph TypedDict defining all 30+ state keys.

Maps 1:1 to Java Constant.java state keys.
"""

from __future__ import annotations

from typing import Any, TypedDict


class DataAgentState(TypedDict, total=False):
    """State definition for the DataAgent LangGraph workflow.

    All keys use REPLACE semantics (each write overwrites previous value),
    matching Java's KeyStrategy.REPLACE.
    """

    # ── Input / Identity ──
    input: str  # User query
    agent_id: str  # Agent identifier
    multi_turn_context: str  # Formatted conversation history string
    is_only_nl2sql: bool  # If true, skip planning/report, go straight to SQL
    human_review_enabled: bool  # Whether human feedback is required
    human_feedback_data: dict[str, Any] | None  # Feedback payload {feedback: bool, feedback_content: str}
    trace_thread_id: str  # Thread ID for Langfuse tracing

    # ── Intent Recognition ──
    intent_recognition_output: str  # IntentRecognitionOutputDTO JSON

    # ── Evidence Recall ──
    evidence: str  # Formatted evidence text from RAG retrieval

    # ── Query Enhance ──
    query_enhance_output: dict[str, Any] | None  # {canonical_query, expanded_queries}

    # ── Schema Recall ──
    table_documents: list[dict[str, Any]]  # Retrieved table documents
    column_documents: list[dict[str, Any]]  # Retrieved column documents

    # ── Table Relation ──
    table_relation_output: str  # SchemaDTO JSON
    table_relation_exception_output: str  # Error message from table relation
    table_relation_retry_count: int  # Retry counter for table relation

    # ── Feasibility Assessment ──
    feasibility_assessment_output: str  # Feasibility result

    # ── Semantic Model ──
    generated_semantic_model_prompt: str  # Semantic model prompt text

    # ── Planner ──
    planner_output: str  # Plan JSON string
    plan_current_step: int  # 1-based current step number
    plan_next_node: str  # Node name to route to next
    plan_validation_status: bool  # Whether plan validated successfully
    plan_validation_error: str  # Validation error / user feedback
    plan_repair_count: int  # How many times plan has been repaired

    # ── SQL Generation ──
    sql_generate_output: str  # Generated SQL text
    sql_generate_count: int  # SQL retry counter
    sql_regenerate_reason: str  # Reason for SQL regeneration (JSON)
    sql_generate_schema_missing_advice: str  # Schema missing advice
    db_dialect_type: str  # Database dialect (MySQL, PostgreSQL, etc.)

    # ── Semantic Consistency ──
    semantic_consistency_output: bool  # Whether SQL passed semantic check

    # ── SQL Execution ──
    sql_execute_output: dict[str, str]  # Step results {step_1: result, step_2: result, ...}
    sql_result_list_memory: list[dict[str, Any]]  # Accumulated SQL result rows

    # ── Python Generation ──
    python_generate_output: str  # Generated Python code

    # ── Python Execution ──
    python_execute_output: str  # Python execution result
    python_is_success: bool  # Whether Python execution succeeded
    python_tries_count: int  # Python retry counter
    python_fallback_mode: bool  # Whether in fallback mode (max retries exceeded)

    # ── Python Analysis ──
    python_analysis_output: str  # Python analysis summary

    # ── Report ──
    result: str  # Final report output

    # ── Human Feedback ──
    human_next_node: str  # Next node after human feedback


# ── Node Name Constants (match Java Constant.java) ──
INTENT_RECOGNITION_NODE = "INTENT_RECOGNITION_NODE"
EVIDENCE_RECALL_NODE = "EVIDENCE_RECALL_NODE"
QUERY_ENHANCE_NODE = "QUERY_ENHANCE_NODE"
SCHEMA_RECALL_NODE = "SCHEMA_RECALL_NODE"
TABLE_RELATION_NODE = "TABLE_RELATION_NODE"
FEASIBILITY_ASSESSMENT_NODE = "FEASIBILITY_ASSESSMENT_NODE"
PLANNER_NODE = "PLANNER_NODE"
PLAN_EXECUTOR_NODE = "PLAN_EXECUTOR_NODE"
SQL_GENERATE_NODE = "SQL_GENERATE_NODE"
SQL_EXECUTE_NODE = "SQL_EXECUTE_NODE"
SEMANTIC_CONSISTENCY_NODE = "SEMANTIC_CONSISTENCY_NODE"
REPORT_GENERATOR_NODE = "REPORT_GENERATOR_NODE"
HUMAN_FEEDBACK_NODE = "HUMAN_FEEDBACK_NODE"
PYTHON_GENERATE_NODE = "PYTHON_GENERATE_NODE"
PYTHON_EXECUTE_NODE = "PYTHON_EXECUTE_NODE"
PYTHON_ANALYZE_NODE = "PYTHON_ANALYZE_NODE"

# ── State Key Constants (match Java Constant.java state key strings) ──
INPUT = "input"
AGENT_ID = "agent_id"
MULTI_TURN_CONTEXT = "multi_turn_context"
IS_ONLY_NL2SQL = "is_only_nl2sql"
HUMAN_REVIEW_ENABLED = "human_review_enabled"
HUMAN_FEEDBACK_DATA = "human_feedback_data"
TRACE_THREAD_ID = "trace_thread_id"

INTENT_RECOGNITION_OUTPUT = "intent_recognition_output"
EVIDENCE = "evidence"
QUERY_ENHANCE_OUTPUT = "query_enhance_output"

TABLE_DOCUMENTS = "table_documents"
COLUMN_DOCUMENTS = "column_documents"

TABLE_RELATION_OUTPUT = "table_relation_output"
TABLE_RELATION_EXCEPTION_OUTPUT = "table_relation_exception_output"
TABLE_RELATION_RETRY_COUNT = "table_relation_retry_count"

FEASIBILITY_ASSESSMENT_OUTPUT = "feasibility_assessment_output"
GENERATED_SEMANTIC_MODEL_PROMPT = "generated_semantic_model_prompt"

PLANNER_OUTPUT = "planner_output"
PLAN_CURRENT_STEP = "plan_current_step"
PLAN_NEXT_NODE = "plan_next_node"
PLAN_VALIDATION_STATUS = "plan_validation_status"
PLAN_VALIDATION_ERROR = "plan_validation_error"
PLAN_REPAIR_COUNT = "plan_repair_count"

SQL_GENERATE_OUTPUT = "sql_generate_output"
SQL_GENERATE_COUNT = "sql_generate_count"
SQL_REGENERATE_REASON = "sql_regenerate_reason"
SQL_GENERATE_SCHEMA_MISSING_ADVICE = "sql_generate_schema_missing_advice"
DB_DIALECT_TYPE = "db_dialect_type"

SEMANTIC_CONSISTENCY_OUTPUT = "semantic_consistency_output"
SQL_EXECUTE_OUTPUT = "sql_execute_output"
SQL_RESULT_LIST_MEMORY = "sql_result_list_memory"

PYTHON_GENERATE_OUTPUT = "python_generate_output"
PYTHON_EXECUTE_OUTPUT = "python_execute_output"
PYTHON_IS_SUCCESS = "python_is_success"
PYTHON_TRIES_COUNT = "python_tries_count"
PYTHON_FALLBACK_MODE = "python_fallback_mode"
PYTHON_ANALYSIS_OUTPUT = "python_analysis_output"

RESULT = "result"
HUMAN_NEXT_NODE = "human_next_node"

# ── Stream Event Constants ──
STREAM_EVENT_COMPLETE = "complete"
STREAM_EVENT_ERROR = "error"
