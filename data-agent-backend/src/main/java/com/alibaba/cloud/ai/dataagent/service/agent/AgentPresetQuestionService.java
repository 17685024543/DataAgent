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
package com.alibaba.cloud.ai.dataagent.service.agent;

import com.alibaba.cloud.ai.dataagent.entity.AgentPresetQuestion;

import java.util.List;

/**
 * 智能体预设问题服务接口
 *
 * <p>定义了智能体预设问题（AgentPresetQuestion）的管理操作，
 * 包括按智能体ID查询、创建、更新、删除以及批量保存等操作。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，agent 子模块</p>
 *
 * <p>预设问题用于在会话开始或无输入时，引导用户与智能体进行交互，
 * 可以按权重（sortOrder）排序控制展示顺序。</p>
 *
 * <p>输入：智能体ID、预设问题实体</p>
 * <p>输出：AgentPresetQuestion 实体列表</p>
 *
 * @author DataAgent Team
 */
public interface AgentPresetQuestionService {

	/**
	 * 根据智能体ID获取活跃的预设问题列表
	 *
	 * <p>只返回 isActive=true 的记录，按 sortOrder 和 id 升序排列。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 活跃的预设问题列表
	 */
	List<AgentPresetQuestion> findByAgentId(Long agentId);

	/**
	 * 获取智能体下的所有预设问题（包括非活跃的）
	 *
	 * <p>返回全部记录，按 sortOrder 和 id 升序排列。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 全部预设问题列表
	 */
	List<AgentPresetQuestion> findAllByAgentId(Long agentId);

	/**
	 * 创建新的预设问题
	 *
	 * <p>如果未设置 sortOrder，则默认为 0；如果未设置 isActive，则默认为 true。</p>
	 *
	 * @param question 预设问题实体
	 * @return 创建后的预设问题实体
	 */
	AgentPresetQuestion create(AgentPresetQuestion question);

	/**
	 * 更新已有的预设问题
	 *
	 * @param id       预设问题ID
	 * @param question 更新后的预设问题实体
	 */
	void update(Long id, AgentPresetQuestion question);

	/**
	 * 根据ID删除预设问题
	 *
	 * @param id 预设问题ID
	 */
	void deleteById(Long id);

	/**
	 * 删除指定智能体下的所有预设问题
	 *
	 * <p>通常在批量更新预设问题时，先清除旧的再插入新的。</p>
	 *
	 * @param agentId 智能体ID
	 */
	void deleteByAgentId(Long agentId);

	/**
	 * 批量保存智能体的预设问题
	 *
	 * <p>全量替换策略：先删除该智能体下所有已有的预设问题，然后插入新的列表。
	 * 新插入的预设问题会按照列表顺序设置 sortOrder。</p>
	 *
	 * @param agentId  智能体ID
	 * @param questions 新的预设问题列表
	 */
	void batchSave(Long agentId, List<AgentPresetQuestion> questions);

}
