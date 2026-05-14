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
package com.alibaba.cloud.ai.dataagent.service.knowledge;

import com.alibaba.cloud.ai.dataagent.vo.PageResult;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.AgentKnowledgeQueryDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.CreateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.UpdateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.vo.AgentKnowledgeVO;

/**
 * 智能体知识管理服务接口（Agent Knowledge Service）。
 * <p>
 * 提供智能体知识的完整生命周期管理，包括知识的创建、更新、删除、查询和召回状态管理。
 * 知识类型包括文档（DOCUMENT）、问答（QA）和常见问题（FAQ）。
 * <p>
 * 在项目中的位置：位于 service/knowledge 层，是知识管理的核心接口，
 * 被上层的 Agent 管理模块和 RAG 召回链路调用。
 *
 * @author vlsmb
 */
public interface AgentKnowledgeService {

	/**
	 * 根据知识 ID 查询知识详情。
	 *
	 * @param id 知识唯一标识
	 * @return 知识视图对象，如果不存在则返回 null
	 */
	AgentKnowledgeVO getKnowledgeById(Integer id);

	/**
	 * 创建新的知识条目。
	 * <p>
	 * 根据知识类型执行不同的处理逻辑：
	 * <ul>
	 *   <li>DOCUMENT 类型：将文件保存到磁盘存储</li>
	 *   <li>QA/FAQ 类型：校验问题和内容不能为空</li>
	 * </ul>
	 * 创建完成后会发布嵌入（embedding）事件，触发向量化处理流程。
	 *
	 * @param createKnowledgeDto 知识创建请求参数
	 * @return 创建后的知识视图对象
	 */
	AgentKnowledgeVO createKnowledge(CreateKnowledgeDTO createKnowledgeDto);

	/**
	 * 更新已有知识条目。
	 * <p>
	 * 仅更新传入的非空字段（标题、内容），使用乐观更新策略。
	 *
	 * @param id               知识唯一标识
	 * @param updateKnowledgeDto 知识更新请求参数
	 * @return 更新后的知识视图对象
	 */
	AgentKnowledgeVO updateKnowledge(Integer id, UpdateKnowledgeDTO updateKnowledgeDto);

	/**
	 * 删除指定知识。
	 * <p>
	 * 执行软删除操作：标记 isDeleted 标志位并发布删除事件，
	 * 实际的文件清理和向量数据删除通过异步事件监听器处理。
	 *
	 * @param id 知识唯一标识
	 * @return true 如果删除成功，false 如果更新失败
	 */
	boolean deleteKnowledge(Integer id);

	/**
	 * 分页查询知识列表。
	 * <p>
	 * 支持根据 Agent ID、知识类型、标题等条件进行筛选。
	 *
	 * @param queryDTO 查询条件及分页参数
	 * @return 分页结果，包含知识列表和总记录数
	 */
	PageResult<AgentKnowledgeVO> queryByConditionsWithPage(AgentKnowledgeQueryDTO queryDTO);

	/**
	 * 更新知识的召回状态。
	 * <p>
	 * 召回状态控制该知识是否参与 RAG 检索流程。
	 *
	 * @param id      知识唯一标识
	 * @param recalled true 表示启用召回，false 表示禁用召回
	 * @return 更新后的知识视图对象
	 */
	AgentKnowledgeVO updateKnowledgeRecallStatus(Integer id, Boolean recalled);

	/**
	 * 重新执行知识的嵌入（Embedding）操作。
	 * <p>
	 * 适用于嵌入失败或需要更新嵌入向量的场景。
	 * 重置状态为 PENDING 并发布嵌入事件重新处理。
	 *
	 * @param id 知识唯一标识
	 */
	void retryEmbedding(Integer id);

}
