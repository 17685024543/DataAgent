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

import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 人工反馈调度器（Human Feedback Dispatcher）
 *
 * <p>该调度器用于在状态图中根据人工反馈节点的状态决定下一个执行节点。</p>
 *
 * <p>职责：处理人机交互过程中的用户反馈。当流程处于等待用户反馈状态（WAIT_FOR_FEEDBACK）时，
 * 返回END节点使流程暂停，等待用户通过外部接口提交反馈；当用户已提交反馈时，根据反馈中指定的
 * 下一个节点名称路由到对应节点继续执行。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含 {@code "human_next_node"} 状态值，
 * 表示用户反馈中指定的下一个节点名称。</p>
 *
 * <p>输出：返回下一个节点的名称——如果等待反馈则返回 {@code END}（暂停流程），
 * 否则返回用户指定的下一个节点名称。</p>
 *
 * <p>在工作流中的位置：位于人工反馈节点（HumanFeedbackNode）之后，用于根据用户的交互
 * 决策来决定流程的走向，支持多轮人机对话交互。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.HumanFeedbackNode
 */
public class HumanFeedbackDispatcher implements EdgeAction {

	/**
	 * 根据人工反馈状态决定下一个工作流节点。
	 *
	 * <p>从状态中获取 {@code "human_next_node"} 值，该值表示用户反馈中指定的下一个节点。
	 * 如果该值为 {@code "WAIT_FOR_FEEDBACK"}，说明流程正在等待用户反馈，此时返回END节点
	 * 使流程暂停；否则直接返回用户指定的下一个节点名称。</p>
	 *
	 * @param state 当前工作流状态对象，包含人工反馈节点的执行结果
	 * @return 下一个节点的名称：{@code END}（等待反馈时）或用户指定的节点名称
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {
		// 从状态中获取用户反馈中指定的下一个节点名称
		String nextNode = (String) state.value("human_next_node", END);

		// 如果是等待反馈状态，返回END让图暂停
		if ("WAIT_FOR_FEEDBACK".equals(nextNode)) {
			return END;
		}

		return nextNode;
	}

}
