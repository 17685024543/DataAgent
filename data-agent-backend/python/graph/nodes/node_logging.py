"""Node entry logging utility.

Provides consistent INFO-level logging when each graph node is entered,
matching the Java NodeEntryLoggingAspect behavior.
"""

from __future__ import annotations

import logging

from graph.state import DataAgentState

logger = logging.getLogger(__name__)

# ── Mapping from Python node name constants to Java class names ──
NODE_NAME_TO_JAVA_CLASS: dict[str, str] = {
    "INTENT_RECOGNITION_NODE": "IntentRecognitionNode",
    "EVIDENCE_RECALL_NODE": "EvidenceRecallNode",
    "QUERY_ENHANCE_NODE": "QueryEnhanceNode",
    "SCHEMA_RECALL_NODE": "SchemaRecallNode",
    "TABLE_RELATION_NODE": "TableRelationNode",
    "FEASIBILITY_ASSESSMENT_NODE": "FeasibilityAssessmentNode",
    "PLANNER_NODE": "PlannerNode",
    "PLAN_EXECUTOR_NODE": "PlanExecutorNode",
    "SQL_GENERATE_NODE": "SqlGenerateNode",
    "SQL_EXECUTE_NODE": "SqlExecuteNode",
    "SEMANTIC_CONSISTENCY_NODE": "SemanticConsistencyNode",
    "REPORT_GENERATOR_NODE": "ReportGeneratorNode",
    "HUMAN_FEEDBACK_NODE": "HumanFeedbackNode",
    "PYTHON_GENERATE_NODE": "PythonGenerateNode",
    "PYTHON_EXECUTE_NODE": "PythonExecuteNode",
    "PYTHON_ANALYZE_NODE": "PythonAnalyzeNode",
}


def log_node_entry(node_class_name: str, state: DataAgentState) -> None:
    """Log node entry at INFO level, matching Java NodeEntryLoggingAspect.

    Args:
        node_class_name: The Java class name of the node (e.g. "IntentRecognitionNode").
        state: The current DataAgentState; used to extract trace_thread_id.
    """
    thread_id = state.get("trace_thread_id", "unknown")
    logger.info("%s - thread_id: %s", node_class_name, thread_id)
