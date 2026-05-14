"""Conditional routing dispatchers for the DataAgent LangGraph workflow.

Each dispatcher is a function that takes a ``DataAgentState`` and returns
the name of the next node (a string), or ``"__end__"`` to terminate.
"""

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

__all__ = [
    "intent_dispatcher",
    "query_enhance_dispatcher",
    "schema_recall_dispatcher",
    "table_relation_dispatcher",
    "feasibility_dispatcher",
    "plan_executor_dispatcher",
    "sql_generate_dispatcher",
    "semantic_consistency_dispatcher",
    "sql_execute_dispatcher",
    "python_execute_dispatcher",
    "human_feedback_dispatcher",
]
