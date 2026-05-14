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
import com.alibaba.cloud.ai.dataagent.properties.CodeExecutorProperties;
import lombok.extern.slf4j.Slf4j;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;
import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * Python执行调度器（Python Executor Dispatcher）
 *
 * <p>该调度器用于在状态图中根据Python代码执行的结果决定下一个执行节点。</p>
 *
 * <p>职责：检查Python代码执行节点的执行结果。如果执行失败且未超过最大重试次数，
 * 则重新路由到Python代码生成节点（PythonGenerateNode）重新生成代码；
 * 如果超过最大重试次数则终止流程；执行成功则进入Python分析节点（PythonAnalyzeNode）。
 * 同时支持降级模式，在降级模式下跳过重试直接进入分析节点。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含以下关键状态字段：
 * <ul>
 *   <li>{@code PYTHON_FALLBACK_MODE} —— 是否为降级模式（Boolean）</li>
 *   <li>{@code PYTHON_IS_SUCCESS} —— Python执行是否成功（Boolean）</li>
 *   <li>{@code PYTHON_EXECUTE_NODE_OUTPUT} —— Python执行节点的输出/错误信息（String）</li>
 *   <li>{@code PYTHON_TRIES_COUNT} —— 当前已执行的重试次数（Integer）</li>
 * </ul>
 * </p>
 *
 * <p>输出：返回下一个节点的名称——可能是 {@code PYTHON_GENERATE_NODE}（重新生成代码）、
 * {@code PYTHON_ANALYZE_NODE}（进入分析）或 {@code END}（流程终止）。</p>
 *
 * <p>在工作流中的位置：位于Python执行节点（PythonExecuteNode）之后，Python分析节点
 * （PythonAnalyzeNode）之前，负责处理执行失败的重试逻辑和降级策略。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.PythonExecuteNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.PythonAnalyzeNode
 */
@Slf4j
public class PythonExecutorDispatcher implements EdgeAction {

	/**
	 * Python代码执行器的配置属性，用于获取最大重试次数等参数。
	 */
	private final CodeExecutorProperties codeExecutorProperties;

	/**
	 * 构造方法，注入Python代码执行器配置属性。
	 *
	 * @param codeExecutorProperties Python代码执行器配置属性，包含最大重试次数等参数
	 */
	public PythonExecutorDispatcher(CodeExecutorProperties codeExecutorProperties) {
		this.codeExecutorProperties = codeExecutorProperties;
	}

	/**
	 * 根据Python代码执行结果决定下一个工作流节点。
	 *
	 * <p>核心逻辑：
	 * <ol>
	 *   <li>检查是否为降级模式，如果是则跳过重试直接进入分析节点；</li>
	 *   <li>检查执行是否成功，如果失败则检查重试次数是否超过最大限制；</li>
	 *   <li>超过限制则终止流程，否则重新路由到代码生成节点；</li>
	 *   <li>执行成功则进入分析节点。</li>
	 * </ol>
	 * </p>
	 *
	 * @param state 当前工作流状态对象，包含Python执行节点的执行结果
	 * @return 下一个节点的名称：{@code PYTHON_GENERATE_NODE}、{@code PYTHON_ANALYZE_NODE} 或 {@code END}
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {
		// 检查是否处于降级模式（跳过重试直接分析）
		boolean isFallbackMode = StateUtil.getObjectValue(state, PYTHON_FALLBACK_MODE, Boolean.class, false);
		if (isFallbackMode) {
			log.warn("Python执行进入降级模式，跳过重试直接进入分析节点");
			return PYTHON_ANALYZE_NODE;
		}

		// Determine if failed
		// 检查Python代码执行是否成功
		boolean isSuccess = StateUtil.getObjectValue(state, PYTHON_IS_SUCCESS, Boolean.class, false);
		if (!isSuccess) {
			// 获取执行错误信息
			String message = StateUtil.getStringValue(state, PYTHON_EXECUTE_NODE_OUTPUT);
			log.error("Python Executor Node Error: {}", message);
			// 获取当前已执行的重试次数
			int tries = StateUtil.getObjectValue(state, PYTHON_TRIES_COUNT, Integer.class, 0);
			if (tries >= codeExecutorProperties.getPythonMaxTriesCount()) {
				// Python执行失败且已超过最大重试次数，流程终止
				log.error("Python执行失败且已超过最大重试次数（已尝试次数：{}），流程终止", tries);
				return END;
			}
			else {
				// Regenerate code for testing
				// 未超过重试次数，重新生成Python代码
				return PYTHON_GENERATE_NODE;
			}
		}
		// Go to code execution result analysis node
		// 执行成功，进入结果分析节点
		return PYTHON_ANALYZE_NODE;
	}

}
