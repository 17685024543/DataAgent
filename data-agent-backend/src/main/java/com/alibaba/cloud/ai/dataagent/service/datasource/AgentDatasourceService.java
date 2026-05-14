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
package com.alibaba.cloud.ai.dataagent.service.datasource;

import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import java.util.List;

/**
 * 智能体与数据源关联服务接口
 *
 * <p>该接口定义了智能体（Agent）与数据源（Datasource）之间的关联关系管理操作，
 * 包括数据源的绑定、解绑、激活/禁用切换以及表级权限管理等。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，隶属于数据源管理模块</p>
 *
 * <p>主要功能：
 * <ul>
 *   <li>初始化智能体数据源对应的数据库模式</li>
 *   <li>查询智能体关联的数据源列表</li>
 *   <li>绑定/解绑数据源到智能体</li>
 *   <li>切换数据源激活状态（一个智能体同时只能激活一个数据源）</li>
 *   <li>更新智能体选中的数据库表</li>
 * </ul>
 * </p>
 *
 * <p>输入：智能体ID、数据源ID、表名列表等</p>
 * <p>输出：AgentDatasource 实体对象、操作结果布尔值</p>
 *
 * @author DataAgent Team
 */
public interface AgentDatasourceService {

	/**
	 * 使用数据源初始化智能体的数据库模式（Schema）
	 *
	 * <p>根据指定的数据源和表列表，为智能体初始化对应的数据库 schema。</p>
	 *
	 * @param agentId   智能体ID，不能为空
	 * @param datasourceId 数据源ID，不能为空
	 * @param tables    需要初始化的表名列表，不能为空
	 * @return 初始化是否成功
	 */
	Boolean initializeSchemaForAgentWithDatasource(Long agentId, Integer datasourceId, List<String> tables);

	/**
	 * 获取智能体关联的所有数据源列表
	 *
	 * @param agentId 智能体ID
	 * @return 数据源关联列表
	 */
	List<AgentDatasource> getAgentDatasource(Long agentId);

	/**
	 * 获取智能体当前激活的数据源
	 *
	 * <p>从智能体关联的数据源列表中筛选出激活状态（isActive != 0）的记录，
	 * 如果不存在激活的数据源则抛出异常。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 当前激活的 AgentDatasource 实体
	 * @throws IllegalStateException 当智能体没有激活的数据源时抛出
	 */
	default AgentDatasource getCurrentAgentDatasource(Long agentId) {
		return getAgentDatasource(agentId).stream()
			.filter(a -> a.getIsActive() != 0)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("Agent " + agentId + " has no active datasource"));
	}

	/**
	 * 将数据源绑定到智能体
	 *
	 * <p>如果该数据源已关联则激活它；否则创建新的关联记录。
	 * 一个智能体同时只能有一个激活状态的数据源。</p>
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @return 绑定后的 AgentDatasource 实体
	 */
	AgentDatasource addDatasourceToAgent(Long agentId, Integer datasourceId);

	/**
	 * 从智能体中移除数据源关联
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 */
	void removeDatasourceFromAgent(Long agentId, Integer datasourceId);

	/**
	 * 切换智能体数据源的激活状态
	 *
	 * <p>启用数据源时会检查同一智能体下是否已存在其他激活的数据源，
	 * 如果存在则抛出异常（一个智能体只能启用一个数据源）。</p>
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @param isActive    true 表示激活，false 表示禁用
	 * @return 更新后的 AgentDatasource 实体
	 */
	AgentDatasource toggleDatasourceForAgent(Long agentId, Integer datasourceId, Boolean isActive);

	/**
	 * 更新智能体关联数据源中选中的表
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @param tables      选中的表名列表
	 */
	void updateDatasourceTables(Long agentId, Integer datasourceId, List<String> tables);

}
