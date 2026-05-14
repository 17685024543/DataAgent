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
package com.alibaba.cloud.ai.dataagent.service.datasource.impl;

import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceMapper;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceTablesMapper;
import com.alibaba.cloud.ai.dataagent.service.datasource.AgentDatasourceService;
import com.alibaba.cloud.ai.dataagent.service.datasource.DatasourceService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 智能体与数据源关联服务实现类
 *
 * <p>实现智能体与数据源之间的关联管理，包括数据源初始化、关联关系绑定/解绑、
 * 激活状态切换、选中的表管理等操作。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，{@link AgentDatasourceService} 接口的唯一实现类</p>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>DatasourceService - 数据源管理服务</li>
 *   <li>AgentDatasourceMapper - AgentDatasource 数据库访问层</li>
 *   <li>AgentDatasourceTablesMapper - AgentDatasourceTables 数据库访问层</li>
 *   <li>WebClient - Python Agent 服务 HTTP 客户端，用于 schema 初始化</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
public class AgentDatasourceServiceImpl implements AgentDatasourceService {

	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);

	// 数据源管理服务，用于获取数据源信息和数据库配置
	private final DatasourceService datasourceService;

	// AgentDatasource 数据访问层
	private final AgentDatasourceMapper agentDatasourceMapper;

	// AgentDatasourceTables 数据访问层，用于管理智能体选中的表
	private final AgentDatasourceTablesMapper tablesMapper;

	// Python Agent 服务 HTTP 客户端
	private final WebClient webClient;

	public AgentDatasourceServiceImpl(DatasourceService datasourceService,
			AgentDatasourceMapper agentDatasourceMapper, AgentDatasourceTablesMapper tablesMapper,
			@Qualifier("agentServiceWebClientBuilder") WebClient.Builder webClientBuilder,
			@Value("${agent-service.url}") String agentServiceUrl) {
		this.datasourceService = datasourceService;
		this.agentDatasourceMapper = agentDatasourceMapper;
		this.tablesMapper = tablesMapper;
		this.webClient = webClientBuilder.baseUrl(agentServiceUrl).build();
	}

	/**
	 * 使用数据源初始化智能体的数据库 schema
	 *
	 * <p>根据指定的 agentId、datasourceId 和表列表，完成以下步骤：
	 * <ol>
	 *   <li>校验参数非空</li>
	 *   <li>查询数据源信息</li>
	 *   <li>生成数据库配置对象</li>
	 *   <li>调用 SchemaService 完成 schema 创建</li>
	 * </ol>
	 * </p>
	 *
	 * @param agentId   智能体ID
	 * @param datasourceId 数据源ID
	 * @param tables    要初始化的表名列表
	 * @return 初始化是否成功
	 */
	@Override
	public Boolean initializeSchemaForAgentWithDatasource(Long agentId, Integer datasourceId, List<String> tables) {
		// 校验必要参数
		Assert.notNull(agentId, "Agent ID cannot be null");
		Assert.notNull(datasourceId, "Datasource ID cannot be null");
		Assert.notEmpty(tables, "Tables cannot be empty");
		try {
			String agentIdStr = String.valueOf(agentId);
			log.info("Initializing schema for agent: {} with datasource: {}, tables: {}", agentIdStr, datasourceId,
					tables);

			// 委托给 Python Agent 服务完成 schema 初始化
			Map<String, Object> request = Map.of("agentId", agentId, "tables", tables);
			Boolean result = webClient.post()
				.uri("/api/datasource/{id}/init-schema", datasourceId)
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(request)
				.retrieve()
				.bodyToMono(Boolean.class)
				.timeout(REQUEST_TIMEOUT)
				.block();

			boolean success = Boolean.TRUE.equals(result);
			log.info("Schema initialization for agent {} with datasource {} result: {}", agentId, datasourceId, success);
			return success;
		}
		catch (Exception e) {
			log.error("Failed to initialize schema for agent: {} with datasource: {}", agentId, datasourceId, e);
			throw new RuntimeException("Failed to initialize schema for agent " + agentId + ": " + e.getMessage(), e);
		}
	}

	/**
	 * 获取智能体关联的所有数据源列表
	 *
	 * <p>由于 MyBatis Plus 不直接支持复杂联表查询的结果映射，
	 * 因此需要手动填充数据源信息和选中的表列表。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 智能体关联的数据源列表
	 */
	@Override
	public List<AgentDatasource> getAgentDatasource(Long agentId) {
		Assert.notNull(agentId, "Agent ID cannot be null");
		// 查询智能体关联的数据源（联表查询）
		List<AgentDatasource> adentDatasources = agentDatasourceMapper.selectByAgentIdWithDatasource(agentId);

		// 手动填充数据源信息（由于 MyBatis Plus 不直接支持复杂 join 查询结果映射）
		for (AgentDatasource agentDatasource : adentDatasources) {
			if (agentDatasource.getDatasourceId() != null) {
				Datasource datasource = datasourceService.getDatasourceById(agentDatasource.getDatasourceId());
				agentDatasource.setDatasource(datasource);
			}
			// 获取选中的数据表列表
			int id = agentDatasource.getId();
			List<String> tables = tablesMapper.getAgentDatasourceTables(id);
			agentDatasource.setSelectTables(Optional.ofNullable(tables).orElse(List.of()));
		}

		return adentDatasources;
	}

	/**
	 * 将数据源绑定到智能体
	 *
	 * <p>操作逻辑：
	 * <ol>
	 *   <li>先禁用该智能体下所有其他数据源（一个智能体只能启用一个数据源）</li>
	 *   <li>检查关联关系是否已存在</li>
	 *   <li>若存在则激活并清空旧表；若不存在则创建新关联</li>
	 * </ol>
	 * </p>
	 *
	 * <p>该方法使用 @Transactional 注解保证事务一致性</p>
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @return 绑定后的 AgentDatasource 实体
	 */
	@Override
	@Transactional
	public AgentDatasource addDatasourceToAgent(Long agentId, Integer datasourceId) {
		// 首先禁用该智能体下的所有其他数据源（一个智能体只能有一个激活的数据源）
		agentDatasourceMapper.disableAllByAgentId(agentId);

		// 检查关联是否已存在
		AgentDatasource existing = agentDatasourceMapper.selectByAgentIdAndDatasourceId(agentId, datasourceId);

		AgentDatasource result;
		if (existing != null) {
			// 如果已存在，则激活该关联
			agentDatasourceMapper.enableRelation(agentId, datasourceId);

			// 删除已有的选中表
			tablesMapper.removeAllTables(existing.getId());

			// 查询并返回更新后的关联记录
			result = agentDatasourceMapper.selectByAgentIdAndDatasourceId(agentId, datasourceId);
		}
		else {
			// 如果不存在，则创建新的关联记录
			AgentDatasource agentDatasource = new AgentDatasource(agentId, datasourceId);
			agentDatasource.setIsActive(1);
			agentDatasourceMapper.createNewRelationEnabled(agentId, datasourceId);
			result = agentDatasource;
		}
		// 设置选中表为空列表
		result.setSelectTables(List.of());
		return result;
	}

	/**
	 * 从智能体中移除数据源关联
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 */
	@Override
	public void removeDatasourceFromAgent(Long agentId, Integer datasourceId) {
		agentDatasourceMapper.removeRelation(agentId, datasourceId);
	}

	/**
	 * 切换智能体数据源的激活状态
	 *
	 * <p>启用数据源时会检查同一智能体下是否存在其他已激活的数据源，
	 * 如果存在则阻止操作并抛出异常。</p>
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @param isActive    true 表示激活，false 表示禁用
	 * @return 更新后的 AgentDatasource 实体
	 * @throws RuntimeException 当同一智能体下已存在其他激活数据源时
	 */
	@Override
	public AgentDatasource toggleDatasourceForAgent(Long agentId, Integer datasourceId, Boolean isActive) {
		// 如果要启用数据源，先检查该智能体下是否已存在其他激活的数据源
		if (isActive) {
			int activeCount = agentDatasourceMapper.countActiveByAgentIdExcluding(agentId, datasourceId);
			if (activeCount > 0) {
				throw new RuntimeException("同一智能体下只能启用一个数据源，请先禁用其他数据源后再启用此数据源");
			}
		}

		// 更新数据源的激活状态
		int updated = agentDatasourceMapper.updateRelation(agentId, datasourceId, isActive ? 1 : 0);

		if (updated == 0) {
			throw new RuntimeException("未找到相关的数据源关联记录");
		}

		// 返回更新后的关联记录
		return agentDatasourceMapper.selectByAgentIdAndDatasourceId(agentId, datasourceId);
	}

	/**
	 * 更新智能体关联数据源中选中的表
	 *
	 * <p>如果表列表为空，则删除所有已选表；否则更新为新的表列表。</p>
	 *
	 * <p>该方法使用 @Transactional 保证事务一致性</p>
	 *
	 * @param agentId     智能体ID
	 * @param datasourceId 数据源ID
	 * @param tables      选中的表名列表
	 */
	@Override
	@Transactional
	public void updateDatasourceTables(Long agentId, Integer datasourceId, List<String> tables) {
		// 参数校验
		if (agentId == null || datasourceId == null || tables == null) {
			throw new IllegalArgumentException("参数不能为空");
		}
		// 查询关联记录
		AgentDatasource datasource = agentDatasourceMapper.selectByAgentIdAndDatasourceId(agentId, datasourceId);
		if (datasource == null) {
			throw new IllegalArgumentException("未找到对应的数据源关联记录");
		}
		// 根据表列表是否为空执行删除或更新操作
		if (tables.isEmpty()) {
			tablesMapper.removeAllTables(datasource.getId());
		}
		else {
			tablesMapper.updateAgentDatasourceTables(datasource.getId(), tables);
		}
	}

}
