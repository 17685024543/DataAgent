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

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import lombok.extern.slf4j.Slf4j;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;

/**
 * 语义一致性校验调度器（Semantic Consistence Dispatcher）
 *
 * <p>该调度器用于在状态图中根据语义一致性校验节点的结果决定下一个执行节点。</p>
 *
 * <p>职责：检查SQL生成节点所生成的SQL语句是否通过语义一致性校验。如果校验通过，
 * 说明生成的SQL语义正确、符合用户意图，将流程路由到SQL执行节点（SQLExecuteNode）执行查询；
 * 如果校验未通过，则重新路由到SQL生成节点（SqlGenerateNode）重新生成SQL语句。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含语义一致性校验节点的输出结果
 * （{@code SEMANTIC_CONSISTENCY_NODE_OUTPUT}），其类型为 {@link Boolean}。</p>
 *
 * <p>输出：返回下一个节点的名称——要么是 {@code SQL_EXECUTE_NODE}（校验通过），
 * 要么是 {@code SQL_GENERATE_NODE}（校验未通过，需重新生成）。</p>
 *
 * <p>在工作流中的位置：位于SQL生成节点（SqlGenerateNode）之后，SQL执行节点（SQLExecuteNode）之前，
 * 作为SQL质量把关的中间环节，确保生成的SQL语句语义正确后再进行实际执行，避免无效查询。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.SqlGenerateNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.SQLExecuteNode
 */
@Slf4j
public class SemanticConsistenceDispatcher implements EdgeAction {

	/**
	 * 根据语义一致性校验结果决定下一个工作流节点。
	 *
	 * <p>从状态中获取语义一致性校验的布尔结果。如果校验通过则路由到SQL执行节点，
	 * 否则路由回SQL生成节点进行重新生成。</p>
	 *
	 * @param state 当前工作流状态对象，包含语义一致性校验节点的执行结果
	 * @return 下一个节点的名称：{@code SQL_EXECUTE_NODE}（校验通过）或 {@code SQL_GENERATE_NODE}（校验未通过）
	 */
	@Override
	public String apply(OverAllState state) {
		// 从状态中获取语义一致性校验结果，默认为 false
		Boolean validate = (Boolean) state.value(SEMANTIC_CONSISTENCY_NODE_OUTPUT).orElse(false);
		log.info("语义一致性校验结果: {}，跳转节点配置", validate);
		if (validate) {
			// 语义一致性校验通过，生成的SQL语义正确，进入SQL执行节点
			log.info("语义一致性校验通过，跳转到SQL运行节点。");
			return SQL_EXECUTE_NODE;
		}
		else {
			// 语义一致性校验未通过，生成的SQL不符合用户意图，需要重新生成
			log.info("语义一致性校验未通过，跳转到SQL生成节点。");
			return SQL_GENERATE_NODE;
		}
	}

}
