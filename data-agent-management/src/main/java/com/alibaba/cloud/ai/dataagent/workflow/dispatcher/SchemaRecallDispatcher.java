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

import com.alibaba.cloud.ai.dataagent.util.StateUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;

import java.util.List;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT;
import static com.alibaba.cloud.ai.dataagent.constant.Constant.TABLE_RELATION_NODE;
import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 模式召回调度器（Schema Recall Dispatcher）
 *
 * <p>该调度器用于在状态图中根据模式召回节点的输出结果决定下一个执行节点。</p>
 *
 * <p>职责：检查模式召回节点（SchemaRecallNode）返回的数据库表文档列表。
 * 如果成功检索到了相关的数据库表文档，则将流程路由到表关系节点（TableRelationNode）进行表关联分析；
 * 如果未找到任何表文档，则终止流程。</p>
 *
 * <p>输入：{@code OverAllState} 对象，其中包含模式召回节点的输出结果
 * （{@code TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT}），其类型为 {@link java.util.List}&lt;{@link Document}&gt;。</p>
 *
 * <p>输出：返回下一个节点的名称——要么是 {@code TABLE_RELATION_NODE}（表关系分析），
 * 要么是 {@code END}（流程结束）。</p>
 *
 * <p>在工作流中的位置：位于模式召回节点（SchemaRecallNode）之后，表关系节点（TableRelationNode）之前，
 * 负责确认是否成功获取到数据库表结构信息，为后续的表关联分析和查询生成做准备。</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.SchemaRecallNode
 * @see com.alibaba.cloud.ai.dataagent.workflow.node.TableRelationNode
 * @see org.springframework.ai.document.Document
 */
@Slf4j
public class SchemaRecallDispatcher implements EdgeAction {

	/**
	 * 根据模式召回结果决定下一个工作流节点。
	 *
	 * <p>从状态中获取模式召回节点返回的表文档列表。如果列表不为空且包含至少一个文档，
	 * 说明成功检索到了数据库表结构信息，流程继续进入表关系分析节点；否则终止流程。</p>
	 *
	 * @param state 当前工作流状态对象，包含模式召回节点的执行结果
	 * @return 下一个节点的名称：{@code TABLE_RELATION_NODE}（找到表文档）或 {@code END}（未找到表文档）
	 * @throws Exception 如果获取状态值时发生异常
	 */
	@Override
	public String apply(OverAllState state) throws Exception {
		// 从状态中获取模式召回节点返回的数据库表文档列表
		List<Document> tableDocuments = StateUtil.getDocumentList(state, TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT);
		if (tableDocuments != null && !tableDocuments.isEmpty())
			// 成功获取到表文档，进入表关系分析节点
			return TABLE_RELATION_NODE;
		// 未找到任何表文档，流程终止
		log.info("No table documents found, ending conversation");
		return END;
	}

}
