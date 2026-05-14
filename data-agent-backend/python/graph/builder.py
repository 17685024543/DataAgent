"""StateGraph builder — constructs the LangGraph workflow with 16 nodes and all edges.

Maps 1:1 to Java DataAgentConfiguration.nl2sqlGraph().
"""

from __future__ import annotations

from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph

from graph.state import (
    EVIDENCE_RECALL_NODE,
    FEASIBILITY_ASSESSMENT_NODE,
    HUMAN_FEEDBACK_NODE,
    INTENT_RECOGNITION_NODE,
    PLAN_EXECUTOR_NODE,
    PLANNER_NODE,
    PYTHON_ANALYZE_NODE,
    PYTHON_EXECUTE_NODE,
    PYTHON_GENERATE_NODE,
    QUERY_ENHANCE_NODE,
    REPORT_GENERATOR_NODE,
    SCHEMA_RECALL_NODE,
    SEMANTIC_CONSISTENCY_NODE,
    SQL_EXECUTE_NODE,
    SQL_GENERATE_NODE,
    TABLE_RELATION_NODE,
    DataAgentState,
)


# Lazy imports for node functions — they're defined in graph/nodes/*
def _import_nodes():
    """Import all node functions. Called once during graph construction."""
    from graph.nodes.evidence_recall import evidence_recall_node
    from graph.nodes.feasibility_assessment import feasibility_assessment_node
    from graph.nodes.human_feedback import human_feedback_node
    from graph.nodes.intent_recognition import intent_recognition_node
    from graph.nodes.plan_executor import plan_executor_node
    from graph.nodes.planner import planner_node
    from graph.nodes.python_analyze import python_analyze_node
    from graph.nodes.python_execute import python_execute_node
    from graph.nodes.python_generate import python_generate_node
    from graph.nodes.query_enhance import query_enhance_node
    from graph.nodes.report_generator import report_generator_node
    from graph.nodes.schema_recall import schema_recall_node
    from graph.nodes.semantic_consistency import semantic_consistency_node
    from graph.nodes.sql_execute import sql_execute_node
    from graph.nodes.sql_generate import sql_generate_node
    from graph.nodes.table_relation import table_relation_node

    return {
        INTENT_RECOGNITION_NODE: intent_recognition_node,
        EVIDENCE_RECALL_NODE: evidence_recall_node,
        QUERY_ENHANCE_NODE: query_enhance_node,
        SCHEMA_RECALL_NODE: schema_recall_node,
        TABLE_RELATION_NODE: table_relation_node,
        FEASIBILITY_ASSESSMENT_NODE: feasibility_assessment_node,
        PLANNER_NODE: planner_node,
        PLAN_EXECUTOR_NODE: plan_executor_node,
        SQL_GENERATE_NODE: sql_generate_node,
        SQL_EXECUTE_NODE: sql_execute_node,
        SEMANTIC_CONSISTENCY_NODE: semantic_consistency_node,
        REPORT_GENERATOR_NODE: report_generator_node,
        HUMAN_FEEDBACK_NODE: human_feedback_node,
        PYTHON_GENERATE_NODE: python_generate_node,
        PYTHON_EXECUTE_NODE: python_execute_node,
        PYTHON_ANALYZE_NODE: python_analyze_node,
    }


def _import_dispatchers():
    """Import all dispatcher functions."""
    from graph.dispatchers.feasibility_dispatcher import feasibility_dispatcher
    from graph.dispatchers.human_feedback_dispatcher import human_feedback_dispatcher
    from graph.dispatchers.intent_dispatcher import intent_dispatcher
    from graph.dispatchers.plan_executor_dispatcher import plan_executor_dispatcher
    from graph.dispatchers.python_execute_dispatcher import python_execute_dispatcher
    from graph.dispatchers.query_enhance_dispatcher import query_enhance_dispatcher
    from graph.dispatchers.schema_recall_dispatcher import schema_recall_dispatcher
    from graph.dispatchers.semantic_consistency_dispatcher import semantic_consistency_dispatcher
    from graph.dispatchers.sql_execute_dispatcher import sql_execute_dispatcher
    from graph.dispatchers.sql_generate_dispatcher import sql_generate_dispatcher
    from graph.dispatchers.table_relation_dispatcher import table_relation_dispatcher

    return {
        "intent": intent_dispatcher,
        "query_enhance": query_enhance_dispatcher,
        "schema_recall": schema_recall_dispatcher,
        "table_relation": table_relation_dispatcher,
        "feasibility": feasibility_dispatcher,
        "plan_executor": plan_executor_dispatcher,
        "sql_generate": sql_generate_dispatcher,
        "semantic_consistency": semantic_consistency_dispatcher,
        "sql_execute": sql_execute_dispatcher,
        "python_execute": python_execute_dispatcher,
        "human_feedback": human_feedback_dispatcher,
    }


def build_graph() -> CompiledStateGraph:
    """Build and compile the DataAgent StateGraph.

    Flow:
    START -> intent_recognition
      -> [conditional] evidence_recall | END
    evidence_recall -> query_enhance
      -> [conditional] schema_recall | END
    schema_recall -> [conditional] table_relation | END
    table_relation -> [conditional] feasibility_assessment | END | table_relation (retry)
    feasibility_assessment -> [conditional] planner | END
    planner -> plan_executor
      -> [conditional] planner (repair) | sql_generate | python_generate | report_generator | human_feedback | END
    sql_generate -> [conditional] sql_generate (retry) | END | semantic_consistency
    semantic_consistency -> [conditional] sql_generate (fail) | sql_execute (pass)
    sql_execute -> [conditional] sql_generate (retry) | plan_executor (success)
    python_generate -> python_execute
      -> [conditional] python_analyze | END | python_generate (retry)
    python_analyze -> plan_executor
    report_generator -> END
    human_feedback -> [conditional] planner (rejected) | plan_executor (approved) | END
    """
    nodes = _import_nodes()
    dispatchers = _import_dispatchers()

    graph = StateGraph(DataAgentState)

    # Register all 16 nodes
    for name, func in nodes.items():
        graph.add_node(name, func)

    # ── Edges and conditional routing ──

    # START -> intent_recognition
    graph.add_edge(START, INTENT_RECOGNITION_NODE)

    # intent_recognition -> [evidence_recall | END]
    graph.add_conditional_edges(
        INTENT_RECOGNITION_NODE,
        dispatchers["intent"],
        {EVIDENCE_RECALL_NODE: EVIDENCE_RECALL_NODE, END: END},
    )

    # evidence_recall -> query_enhance
    graph.add_edge(EVIDENCE_RECALL_NODE, QUERY_ENHANCE_NODE)

    # query_enhance -> [schema_recall | END]
    graph.add_conditional_edges(
        QUERY_ENHANCE_NODE,
        dispatchers["query_enhance"],
        {SCHEMA_RECALL_NODE: SCHEMA_RECALL_NODE, END: END},
    )

    # schema_recall -> [table_relation | END]
    graph.add_conditional_edges(
        SCHEMA_RECALL_NODE,
        dispatchers["schema_recall"],
        {TABLE_RELATION_NODE: TABLE_RELATION_NODE, END: END},
    )

    # table_relation -> [feasibility_assessment | END | table_relation (retry)]
    graph.add_conditional_edges(
        TABLE_RELATION_NODE,
        dispatchers["table_relation"],
        {
            FEASIBILITY_ASSESSMENT_NODE: FEASIBILITY_ASSESSMENT_NODE,
            TABLE_RELATION_NODE: TABLE_RELATION_NODE,
            END: END,
        },
    )

    # feasibility_assessment -> [planner | END]
    graph.add_conditional_edges(
        FEASIBILITY_ASSESSMENT_NODE,
        dispatchers["feasibility"],
        {PLANNER_NODE: PLANNER_NODE, END: END},
    )

    # planner -> plan_executor
    graph.add_edge(PLANNER_NODE, PLAN_EXECUTOR_NODE)

    # plan_executor -> [planner (repair) | sql_generate | python_generate | report_generator | human_feedback | END]
    graph.add_conditional_edges(
        PLAN_EXECUTOR_NODE,
        dispatchers["plan_executor"],
        {
            PLANNER_NODE: PLANNER_NODE,
            SQL_GENERATE_NODE: SQL_GENERATE_NODE,
            PYTHON_GENERATE_NODE: PYTHON_GENERATE_NODE,
            REPORT_GENERATOR_NODE: REPORT_GENERATOR_NODE,
            HUMAN_FEEDBACK_NODE: HUMAN_FEEDBACK_NODE,
            END: END,
        },
    )

    # sql_generate -> [sql_generate (retry) | END | semantic_consistency]
    graph.add_conditional_edges(
        SQL_GENERATE_NODE,
        dispatchers["sql_generate"],
        {
            SQL_GENERATE_NODE: SQL_GENERATE_NODE,
            SEMANTIC_CONSISTENCY_NODE: SEMANTIC_CONSISTENCY_NODE,
            END: END,
        },
    )

    # semantic_consistency -> [sql_generate (fail) | sql_execute (pass)]
    graph.add_conditional_edges(
        SEMANTIC_CONSISTENCY_NODE,
        dispatchers["semantic_consistency"],
        {
            SQL_GENERATE_NODE: SQL_GENERATE_NODE,
            SQL_EXECUTE_NODE: SQL_EXECUTE_NODE,
        },
    )

    # sql_execute -> [sql_generate (retry) | plan_executor (success)]
    graph.add_conditional_edges(
        SQL_EXECUTE_NODE,
        dispatchers["sql_execute"],
        {
            SQL_GENERATE_NODE: SQL_GENERATE_NODE,
            PLAN_EXECUTOR_NODE: PLAN_EXECUTOR_NODE,
        },
    )

    # python_generate -> python_execute
    graph.add_edge(PYTHON_GENERATE_NODE, PYTHON_EXECUTE_NODE)

    # python_execute -> [python_analyze | END | python_generate (retry)]
    graph.add_conditional_edges(
        PYTHON_EXECUTE_NODE,
        dispatchers["python_execute"],
        {
            PYTHON_ANALYZE_NODE: PYTHON_ANALYZE_NODE,
            PYTHON_GENERATE_NODE: PYTHON_GENERATE_NODE,
            END: END,
        },
    )

    # python_analyze -> plan_executor
    graph.add_edge(PYTHON_ANALYZE_NODE, PLAN_EXECUTOR_NODE)

    # report_generator -> END
    graph.add_edge(REPORT_GENERATOR_NODE, END)

    # human_feedback -> [planner (rejected) | plan_executor (approved) | END]
    graph.add_conditional_edges(
        HUMAN_FEEDBACK_NODE,
        dispatchers["human_feedback"],
        {
            PLANNER_NODE: PLANNER_NODE,
            PLAN_EXECUTOR_NODE: PLAN_EXECUTOR_NODE,
            END: END,
        },
    )

    # Compile with interrupt before human_feedback for human-in-the-loop
    return graph.compile(interrupt_before=[HUMAN_FEEDBACK_NODE])


# Lazy singleton
_compiled_graph: CompiledStateGraph | None = None


def get_compiled_graph() -> CompiledStateGraph:
    global _compiled_graph
    if _compiled_graph is None:
        _compiled_graph = build_graph()
    return _compiled_graph
