import sys
import os
os.environ['PYTHONIOENCODING'] = 'utf-8'
sys.stdout.reconfigure(encoding='utf-8')
sys.path.insert(0, 'F:/workspace/AI/DataAgent-main/data-agent-backend/python')

import asyncio
import traceback

async def main():
    try:
        from graph.builder import get_compiled_graph
        from graph.state import INPUT, AGENT_ID, IS_ONLY_NL2SQL, HUMAN_REVIEW_ENABLED, MULTI_TURN_CONTEXT, TRACE_THREAD_ID, SQL_GENERATE_OUTPUT, RESULT, PLANNER_OUTPUT, TABLE_RELATION_OUTPUT, FEASIBILITY_ASSESSMENT_OUTPUT, TABLE_DOCUMENTS, COLUMN_DOCUMENTS, PLAN_NEXT_NODE, PLAN_CURRENT_STEP
        import uuid

        graph = get_compiled_graph()
        print("Graph loaded OK")

        inputs = {
            IS_ONLY_NL2SQL: True,
            INPUT: "查询教师总人数",
            AGENT_ID: "5",
            HUMAN_REVIEW_ENABLED: False,
            MULTI_TURN_CONTEXT: "",
            TRACE_THREAD_ID: str(uuid.uuid4()),
        }

        config = {"configurable": {"thread_id": inputs[TRACE_THREAD_ID]}}
        print("Invoking graph...")

        # Use astream to see each step
        async for event in graph.astream(inputs, config=config):
            for node_name, node_output in event.items():
                print(f"\n=== Node: {node_name} ===")
                if isinstance(node_output, dict):
                    for k, v in node_output.items():
                        val_str = str(v)
                        if len(val_str) > 300:
                            val_str = val_str[:300] + "..."
                        print(f"  {k}: {val_str}")
                else:
                    print(f"  output: {str(node_output)[:300]}")

    except Exception as e:
        traceback.print_exc()

asyncio.run(main())
