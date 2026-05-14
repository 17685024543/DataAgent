/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.alibaba.cloud.ai.dataagent.workflow.dispatcher;

import com.alibaba.cloud.ai.dataagent.dto.prompt.QueryEnhanceOutputDTO;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import com.alibaba.cloud.ai.dataagent.util.StateUtil;
import lombok.extern.slf4j.Slf4j;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.QUERY_ENHANCE_NODE_OUTPUT;
import static com.alibaba.cloud.ai.dataagent.constant.Constant.SCHEMA_RECALL_NODE;
import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 查询增强调度器（Query Enhance Dispatcher）
 *
 * <p>该调度器用于在状态图中根据查询增强节点的输出结果决定下一个执行节点。</p>
 *
 * <p>职责：获取查询增强节点（QueryEnhanceNode）的处理结果，验证输出结果的有效性。
 * 如果查询增强结果为空或关键字段（标准查询和扩展查询）为空，则终止流程；
 * 否则将流程路由到模式召回节点（SchemaRecallNode）进行数据库表结构检索。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含查询增强节点的输出结果
 * （{@code QUERY_ENHANCE_NODE_OUTPUT}），其类型为 {@link QueryEnhanceOutputDTO}。</p>
 *
 * <p>输出：返回下一个节点的名称——要么是 {@code SCHEMA_RECALL_NODE}（模式召回），
 * 要么是 {@code END}（流程结束）。</p>
 *
 * <p>在工作流中的位置：位于查询增强节点（QueryEnhanceNode）之后，模式召回节点
 * （SchemaRecallNode）之前，负责验证查询增强结果的质量并决定是否继续流程。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.QueryEnhanceNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.SchemaRecallNode
 * @see QueryEnhanceOutputDTO
 */
@Slf4j
public class QueryEnhanceDispatcher implements EdgeAction {

	/**
	 * 根据查询增强结果决定下一个工作流节点。
	 *
	 * <p>核心逻辑：
	 * <ol>
	 *   <li>从状态中获取查询增强节点的输出结果；</li>
	 *   <li>检查输出对象是否为空，为空则终止流程；</li>
	 *   <li>检查 {@code canonicalQuery}（标准查询）和 {@code expandedQueries}（扩展查询）是否为空，
	 *       任一为空均视为无效输出，终止流程；</li>
	 *   <li>输出有效则路由到模式召回节点。</li>
	 * </ol>
	 * </p>
	 *
	 * @param state 当前工作流状态对象，包含查询增强节点的执行结果
	 * @return 下一个节点的名称：{@code SCHEMA_RECALL_NODE}（结果有效）或 {@code END}（结果无效/为空）
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {
		// 获取查询处理结果
		QueryEnhanceOutputDTO queryProcessOutput = StateUtil.getObjectValue(state, QUERY_ENHANCE_NODE_OUTPUT,
				QueryEnhanceOutputDTO.class);

		// 检查查询处理结果是否为空
		if (queryProcessOutput == null) {
			log.warn("Query process output is null, ending conversation");
			return END;
		}

		// 检查各个字段是否为空
		// 标准查询不能为空
		boolean isCanonicalQueryEmpty = queryProcessOutput.getCanonicalQuery() == null
				|| queryProcessOutput.getCanonicalQuery().trim().isEmpty();
		// 扩展查询列表不能为空
		boolean isExpandedQueriesEmpty = queryProcessOutput.getExpandedQueries() == null
				|| queryProcessOutput.getExpandedQueries().isEmpty();

		if (isCanonicalQueryEmpty || isExpandedQueriesEmpty) {
			// 关键字段为空，输出无效，终止流程
			log.warn("Query process output contains empty fields - canonicalQuery: {}, expandedQueries: {}",
					isCanonicalQueryEmpty, isExpandedQueriesEmpty);
			return END;
		}
		else {
			// 输出有效，进入模式召回节点进行表结构检索
			log.info("Query process output is valid, proceeding to schema recall");
			return SCHEMA_RECALL_NODE;
		}
	}

}
