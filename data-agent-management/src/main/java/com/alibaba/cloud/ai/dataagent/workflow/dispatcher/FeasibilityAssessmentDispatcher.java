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

import static com.alibaba.cloud.ai.dataagent.constant.Constant.FEASIBILITY_ASSESSMENT_NODE_OUTPUT;
import static com.alibaba.cloud.ai.dataagent.constant.Constant.PLANNER_NODE;
import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 可行性评估调度器（Feasibility Assessment Dispatcher）
 *
 * <p>该调度器用于在状态图中根据可行性评估节点的输出结果决定下一个执行节点。</p>
 *
 * <p>职责：检查可行性评估节点的输出，判断需求类型是否为"数据分析"。如果是，则将流程路由到规划节点（PlannerNode）继续执行；
 * 否则，流程终止（返回END节点）。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含可行性评估节点的输出结果（{@code FEASIBILITY_ASSESSMENT_NODE_OUTPUT}）。</p>
 *
 * <p>输出：返回下一个节点的名称——要么是 {@code PLANNER_NODE}（规划节点），要么是 {@code END}（流程结束）。</p>
 *
 * <p>在工作流中的位置：位于可行性评估节点（FeasibilityAssessmentNode）之后，规划节点（PlannerNode）之前，
 * 作为连接评估结果与后续规划步骤的桥梁。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.FeasibilityAssessmentNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.PlannerNode
 */
@Slf4j
public class FeasibilityAssessmentDispatcher implements EdgeAction {

	/**
	 * 根据当前状态决定下一个工作流节点。
	 *
	 * <p>从状态中获取可行性评估节点的输出值，并检查其中是否包含"【需求类型】：《数据分析》"标识。
	 * 如果包含该标识，说明当前需求属于数据分析类型，应继续执行规划节点；否则流程结束。</p>
	 *
	 * @param state 当前工作流状态对象，包含所有节点的执行结果
	 * @return 下一个节点的名称：{@code PLANNER_NODE} 或 {@code END}
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {
		// 从状态中获取可行性评估节点的输出结果
		// value的值是和 resources/feasibility-assessment.txt的输出一致，例如
		// 【需求类型】：《数据分析》
		// 【语种类型】：《中文》
		// 【需求内容】：查询所有"核心用户"的数量
		String value = state.value(FEASIBILITY_ASSESSMENT_NODE_OUTPUT, END);

		if (value != null && value.contains("【需求类型】：《数据分析》")) {
			log.info("[FeasibilityAssessmentNodeDispatcher]需求类型为数据分析，进入PlannerNode节点");
			return PLANNER_NODE;
		}
		else {
			// 需求类型不是数据分析，流程结束
			log.info("[FeasibilityAssessmentNodeDispatcher]需求类型非数据分析，返回END节点");
			return END;
		}
	}

}
