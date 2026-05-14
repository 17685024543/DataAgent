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
import com.alibaba.cloud.ai.dataagent.util.StateUtil;

import java.util.Optional;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;
import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 表关系调度器（Table Relation Dispatcher）
 *
 * <p>该调度器用于在状态图中根据表关系节点的输出结果决定下一个执行节点。</p>
 *
 * <p>职责：检查表关系节点（TableRelationNode）的输出结果。如果成功获取到表关联关系，
 * 则将流程路由到可行性评估节点进行后续的需求可行性分析；如果执行过程中出现异常错误，
 * 则根据错误类型和重试次数决定是否重试或终止流程。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含以下关键状态字段：
 * <ul>
 *   <li>{@code TABLE_RELATION_OUTPUT} —— 表关系分析结果（Optional&lt;String&gt;）</li>
 *   <li>{@code TABLE_RELATION_EXCEPTION_OUTPUT} —— 表关系节点的异常信息（String）</li>
 *   <li>{@code TABLE_RELATION_RETRY_COUNT} —— 当前已执行的重试次数（Integer）</li>
 * </ul>
 * </p>
 *
 * <p>输出：返回下一个节点的名称——可能是 {@code FEASIBILITY_ASSESSMENT_NODE}（成功获取表关系）、
 * {@code TABLE_RELATION_NODE}（需重试）或 {@code END}（流程结束/失败）。</p>
 *
 * <p>在工作流中的位置：位于表关系节点（TableRelationNode）之后，可行性评估节点
 * （FeasibilityAssessmentNode）之前，负责完成数据库表结构关系的分析，
 * 并为后续的需求可行性评估提供表关系上下文信息。</p>
 *
 * <p>重试策略：通过 {@code MAX_RETRY_COUNT}（默认3次）限制最大重试次数。
 * 只有标记为 {@code "RETRYABLE:"} 前缀的错误才允许重试，其他类型的错误直接终止流程。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.TableRelationNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.FeasibilityAssessmentNode
 */
public class TableRelationDispatcher implements EdgeAction {

	/**
	 * 表关系分析的最大重试次数。
	 * <p>当表关系节点执行失败且错误为可重试类型时，允许重新执行的最大次数，
	 * 超过此次数将终止流程。</p>
	 */
	private static final int MAX_RETRY_COUNT = 3;

	/**
	 * 根据表关系分析结果决定下一个工作流节点。
	 *
	 * <p>核心逻辑：
	 * <ol>
	 *   <li>首先检查是否存在异常信息（{@code TABLE_RELATION_EXCEPTION_OUTPUT}）；</li>
	 *   <li>如果存在异常且为可重试类型（错误信息以 {@code "RETRYABLE:"} 开头）
	 *       且未超过最大重试次数，则重新路由到表关系节点重试；</li>
	 *   <li>如果异常不可重试或已超过重试次数，则终止流程；</li>
	 *   <li>如果没有异常且获取到表关系输出，则路由到可行性评估节点；</li>
	 *   <li>如果既无异常也无输出，则终止流程。</li>
	 * </ol>
	 * </p>
	 *
	 * @param state 当前工作流状态对象，包含表关系节点的执行结果
	 * @return 下一个节点的名称：{@code FEASIBILITY_ASSESSMENT_NODE}（成功）、
	 *         {@code TABLE_RELATION_NODE}（需重试）或 {@code END}（结束/失败）
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {

		// 从状态中获取表关系节点的异常信息
		String errorFlag = StateUtil.getStringValue(state, TABLE_RELATION_EXCEPTION_OUTPUT, null);
		// 从状态中获取当前已执行的重试次数，默认为0
		Integer retryCount = StateUtil.getObjectValue(state, TABLE_RELATION_RETRY_COUNT, Integer.class, 0);

		// 如果存在异常信息
		if (errorFlag != null && !errorFlag.isEmpty()) {
			// 检查错误是否为可重试类型且未超过最大重试次数
			if (isRetryableError(errorFlag) && retryCount < MAX_RETRY_COUNT) {
				// 可重试错误，重新执行表关系分析
				return TABLE_RELATION_NODE;
			}
			else {
				// 不可重试错误或已超过最大重试次数，终止流程
				return END;
			}
		}

		// 检查是否成功获取到表关系分析输出
		Optional<String> tableRelationOutput = state.value(TABLE_RELATION_OUTPUT);
		if (tableRelationOutput.isPresent()) {
			// 成功获取到表关系，进入可行性评估节点
			return FEASIBILITY_ASSESSMENT_NODE;
		}

		// no output, end
		// 没有任何输出，终止流程
		return END;
	}

	/**
	 * 判断给定的错误信息是否为可重试类型。
	 *
	 * <p>可重试的错误信息以 {@code "RETRYABLE:"} 前缀开头，
	 * 通常表示临时性或可恢复的错误（如网络超时、资源暂时不可用等）。</p>
	 *
	 * @param errorMessage 需要判断的错误信息字符串
	 * @return 如果错误信息以 {@code "RETRYABLE:"} 开头则返回 {@code true}，否则返回 {@code false}
	 */
	private boolean isRetryableError(String errorMessage) {
		return errorMessage.startsWith("RETRYABLE:");
	}

}
