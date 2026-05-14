/*
 * Copyright 2026 the original author or authors.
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

import com.alibaba.cloud.ai.dataagent.entity.Agent;

import java.util.List;

/**
 * 智能体服务接口
 *
 * 模块职责：定义智能体的基本操作，包括查询、保存、删除和API Key管理
 * 依赖关系：由AgentServiceImpl实现，被AgentController调用
 * 实现思路：封装智能体的CRUD操作和API Key生命周期管理
 */
public interface AgentService {

	/**
	 * 获取所有智能体列表
	 *
	 * @return 全部智能体列表
	 */
	List<Agent> findAll();

	/**
	 * 根据ID获取智能体详情
	 *
	 * @param id 智能体ID
	 * @return 智能体实体，未找到时返回null
	 */
	Agent findById(Long id);

	/**
	 * 按状态查询智能体列表
	 *
	 * @param status 智能体状态，如"published"、"draft"等
	 * @return 符合条件的智能体列表
	 */
	List<Agent> findByStatus(String status);

	/**
	 * 根据关键字搜索智能体
	 *
	 * @param keyword 搜索关键字
	 * @return 匹配到的智能体列表
	 */
	List<Agent> search(String keyword);

	/**
	 * 保存（创建或更新）智能体
	 *
	 * @param agent 智能体实体
	 * @return 保存后的智能体实体
	 */
	Agent save(Agent agent);

	/**
	 * 根据ID删除智能体
	 *
	 * @param id 要删除的智能体ID
	 */
	void deleteById(Long id);

	/**
	 * 为智能体生成新的API Key
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	Agent generateApiKey(Long id);

	/**
	 * 重置智能体的API Key
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	Agent resetApiKey(Long id);

	/**
	 * 删除智能体的API Key
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	Agent deleteApiKey(Long id);

	/**
	 * 启用或禁用智能体的API Key
	 *
	 * @param id 智能体ID
	 * @param enabled true表示启用，false表示禁用
	 * @return 更新后的智能体实体
	 */
	Agent toggleApiKey(Long id, boolean enabled);

	/**
	 * 获取智能体API Key的脱敏信息
	 *
	 * @param id 智能体ID
	 * @return 脱敏后的API Key字符串
	 */
	String getApiKeyMasked(Long id);

}