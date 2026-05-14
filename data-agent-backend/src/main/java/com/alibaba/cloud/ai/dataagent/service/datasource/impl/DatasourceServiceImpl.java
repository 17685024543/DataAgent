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

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import com.alibaba.cloud.ai.dataagent.entity.LogicalRelation;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceMapper;
import com.alibaba.cloud.ai.dataagent.mapper.DatasourceMapper;
import com.alibaba.cloud.ai.dataagent.mapper.LogicalRelationMapper;
import com.alibaba.cloud.ai.dataagent.service.datasource.DatasourceService;
import com.alibaba.cloud.ai.dataagent.service.datasource.handler.DatasourceTypeHandler;
import com.alibaba.cloud.ai.dataagent.service.datasource.handler.registry.DatasourceTypeHandlerRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 数据源管理服务实现类
 *
 * <p>实现数据源（Datasource）的完整生命周期管理，包括：
 * <ul>
 *   <li>数据源的创建、更新、删除</li>
 *   <li>连接测试</li>
 *   <li>数据源的表和字段查询</li>
 *   <li>逻辑外键关系管理</li>
 * </ul>
 * </p>
 *
 * <p>在项目中的位置：data-agent-service 层，{@link DatasourceService} 接口的唯一实现类</p>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>DatasourceMapper - 数据源数据库访问层</li>
 *   <li>AgentDatasourceMapper - 智能体数据源关联访问层</li>
 *   <li>LogicalRelationMapper - 逻辑外键关系访问层</li>
 *   <li>DatasourceTypeHandlerRegistry - 数据源类型处理器注册表</li>
 * </ul>
 * </p>
 *
 * <p>TODO: 检查 Mapper 的返回值以验证操作是否成功执行（或对 Mapper 进行 AOP 增强）</p>
 *
 * @author DataAgent Team
 */
// TODO: 检查Mapper的返回值，判断是否执行成功（或者对Mapper进行AOP）
@Slf4j
@Service
public class DatasourceServiceImpl implements DatasourceService {

	/**
	 * Python Agent 服务调用超时时间
	 */
	private static final Duration AGENT_SERVICE_TIMEOUT = Duration.ofSeconds(30);

	// 数据源 Mapper，用于数据库 CRUD 操作
	private final DatasourceMapper datasourceMapper;

	// AgentDatasource Mapper，用于智能体-数据源关联关系操作
	private final AgentDatasourceMapper agentDatasourceMapper;

	// 逻辑外键关系 Mapper
	private final LogicalRelationMapper logicalRelationMapper;

	// 数据源类型处理器注册表，用于获取不同类型的处理器
	private final DatasourceTypeHandlerRegistry datasourceTypeHandlerRegistry;

	// WebClient builder，用于调用 Python Agent 服务
	@Qualifier("agentServiceWebClientBuilder")
	private final WebClient.Builder webClientBuilder;

	// 是否启用 Python Agent 服务代理
	@Value("${agent-service.enabled:false}")
	private boolean agentServiceEnabled;

	// Python Agent 服务的 base URL
	@Value("${agent-service.url:http://localhost:8000}")
	private String agentServiceUrl;

	public DatasourceServiceImpl(DatasourceMapper datasourceMapper, AgentDatasourceMapper agentDatasourceMapper,
			LogicalRelationMapper logicalRelationMapper, DatasourceTypeHandlerRegistry datasourceTypeHandlerRegistry,
			@Qualifier("agentServiceWebClientBuilder") WebClient.Builder webClientBuilder) {
		this.datasourceMapper = datasourceMapper;
		this.agentDatasourceMapper = agentDatasourceMapper;
		this.logicalRelationMapper = logicalRelationMapper;
		this.datasourceTypeHandlerRegistry = datasourceTypeHandlerRegistry;
		this.webClientBuilder = webClientBuilder;
	}

	/**
	 * 获取所有数据源列表
	 *
	 * @return 所有数据源的列表
	 */
	@Override
	public List<Datasource> getAllDatasource() {
		return datasourceMapper.selectAll();
	}

	/**
	 * 按状态获取数据源列表
	 *
	 * @param status 数据源状态，如 "active"、"inactive"
	 * @return 符合条件的数据源列表
	 */
	@Override
	public List<Datasource> getDatasourceByStatus(String status) {
		return datasourceMapper.selectByStatus(status);
	}

	/**
	 * 按类型获取数据源列表
	 *
	 * @param type 数据源类型，如 "mysql"、"postgresql"、"hive" 等
	 * @return 符合条件的数据源列表
	 */
	@Override
	public List<Datasource> getDatasourceByType(String type) {
		return datasourceMapper.selectByType(type);
	}

	/**
	 * 根据ID获取数据源详情
	 *
	 * @param id 数据源ID
	 * @return 数据源实体，未找到时返回 null
	 */
	@Override
	public Datasource getDatasourceById(Integer id) {
		return datasourceMapper.selectById(id);
	}

	/**
	 * 创建新数据源
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>通过数据源类型处理器生成连接 URL（如有需要）</li>
	 *   <li>设置默认状态（status="active", testStatus="unknown"）</li>
	 *   <li>设置默认用户名和密码（空字符串）</li>
	 *   <li>插入数据库</li>
	 * </ol>
	 * </p>
	 *
	 * @param datasource 数据源实体对象
	 * @return 创建后的数据源实体
	 */
	@Override
	public Datasource createDatasource(Datasource datasource) {
		// 通过类型处理器生成连接 URL
		DatasourceTypeHandler handler = datasourceTypeHandlerRegistry.getRequired(datasource.getType());
		String connectionUrl = handler.resolveConnectionUrl(datasource);
		if (StringUtils.isNotBlank(connectionUrl)) {
			datasource.setConnectionUrl(connectionUrl);
		}

		// 设置默认状态值
		if (datasource.getStatus() == null) {
			datasource.setStatus("active");
		}
		if (datasource.getTestStatus() == null) {
			datasource.setTestStatus("unknown");
		}

		// 设置默认凭据值
		if (datasource.getPassword() == null) {
			datasource.setPassword("");
		}
		if (datasource.getUsername() == null) {
			datasource.setUsername("");
		}

		// 插入数据库记录
		datasourceMapper.insert(datasource);
		return datasource;
	}

	/**
	 * 更新数据源信息
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>重新生成连接 URL</li>
	 *   <li>设置默认用户名和密码（如果为空）</li>
	 *   <li>更新数据库记录</li>
	 * </ol>
	 * </p>
	 *
	 * @param id         数据源ID
	 * @param datasource 更新后的数据源实体
	 * @return 更新后的数据源实体
	 */
	@Override
	public Datasource updateDatasource(Integer id, Datasource datasource) {
		// 重新生成连接 URL
		DatasourceTypeHandler handler = datasourceTypeHandlerRegistry.getRequired(datasource.getType());
		String connectionUrl = handler.resolveConnectionUrl(datasource);
		if (StringUtils.isNotBlank(connectionUrl)) {
			datasource.setConnectionUrl(connectionUrl);
		}
		// 设置 ID 以确保更新正确的记录
		datasource.setId(id);

		// 设置默认凭据值
		if (datasource.getPassword() == null) {
			datasource.setPassword("");
		}
		if (datasource.getUsername() == null) {
			datasource.setUsername("");
		}

		// 更新数据库记录
		datasourceMapper.updateById(datasource);
		return datasource;
	}

	/**
	 * 删除数据源
	 *
	 * <p>采用先删除关联关系再删除数据源的事务性操作，确保数据一致性。</p>
	 *
	 * @param id 数据源ID
	 */
	@Override
	@Transactional
	public void deleteDatasource(Integer id) {
		// 首先删除该数据源与所有智能体的关联关系
		agentDatasourceMapper.deleteAllByDatasourceId(id);

		// 然后删除数据源本身
		datasourceMapper.deleteById(id);
	}

	/**
	 * 更新数据源的测试状态
	 *
	 * @param id         数据源ID
	 * @param testStatus 测试状态，如 "success"、"failed" 等
	 */
	@Override
	public void updateTestStatus(Integer id, String testStatus) {
		datasourceMapper.updateTestStatusById(id, testStatus);
	}

	/**
	 * 测试数据源连接
	 *
	 * <p>当 agent-service.enabled=true 时，委托给 Python Agent 服务的
	 * POST /datasource/test 接口；否则使用本地连接池进行 ping 测试。</p>
	 *
	 * @param id 数据源ID
	 * @return 连接测试是否成功
	 */
	@Override
	public boolean testConnection(Integer id) {
		Datasource datasource = getDatasourceById(id);
		if (datasource == null) {
			return false;
		}

		// Delegate to Python Agent service (connector package removed during Python migration)
		if (agentServiceEnabled) {
			try {
				WebClient client = webClientBuilder.baseUrl(agentServiceUrl).build();
				Map<String, Object> requestBody = Map.of("datasourceId", id);
				Boolean result = client.post()
					.uri("/api/datasource/test")
					.contentType(MediaType.APPLICATION_JSON)
					.bodyValue(requestBody)
					.retrieve()
					.bodyToMono(Boolean.class)
					.timeout(AGENT_SERVICE_TIMEOUT)
					.block();
				boolean success = Boolean.TRUE.equals(result);
				updateTestStatus(id, success ? "success" : "failed");
				log.info("Datasource {} test connection via Agent service result: {}", id, success);
				return success;
			}
			catch (Exception ex) {
				log.warn("Python Agent service testConnection failed for datasource {}: {}", id, ex.getMessage());
			}
		}

		// TODO: Local connection test removed - connector package deleted during Python migration.
		// Enable agent-service.enabled=true and configure Python Agent service for connection testing.
		log.warn("Connection test unavailable for datasource {}: agent-service not enabled and local connector removed", id);
		updateTestStatus(id, "failed");
		return false;
	}

	/**
	 * 获取数据源关联的智能体列表（已废弃）
	 *
	 * @deprecated 请使用 {@link AgentDatasourceService#getAgentDatasource(Long)} 方法替代
	 */
	@Override
	@Deprecated
	public List<AgentDatasource> getAgentDatasource(Long agentId) {
		List<AgentDatasource> adentDatasources = agentDatasourceMapper.selectByAgentIdWithDatasource(agentId);

		// 手动填充数据源信息（由于 MyBatis Plus 不直接支持复杂 join 查询结果映射）
		for (AgentDatasource agentDatasource : adentDatasources) {
			if (agentDatasource.getDatasourceId() != null) {
				Datasource datasource = datasourceMapper.selectById(agentDatasource.getDatasourceId());
				agentDatasource.setDatasource(datasource);
			}
		}

		return adentDatasources;
	}

	/**
	 * 获取指定数据源下的所有表名
	 *
	 * <p>当 agent-service.enabled=true 时，委托给 Python Agent 服务的
	 * POST /datasource/{id}/tables 接口；否则使用本地数据库访问器查询。</p>
	 *
	 * @param datasourceId 数据源ID
	 * @return 数据源下的所有表名列表
	 * @throws Exception 查询表列表失败时抛出
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<String> getDatasourceTables(Integer datasourceId) throws Exception {
		log.info("Getting tables for datasource: {}", datasourceId);

		Datasource datasource = this.getDatasourceById(datasourceId);
		if (datasource == null) {
			throw new RuntimeException("Datasource not found with id: " + datasourceId);
		}

		// Delegate to Python Agent service (connector package removed during Python migration)
		if (agentServiceEnabled) {
			WebClient client = webClientBuilder.baseUrl(agentServiceUrl).build();
			List<String> tables = client.post()
				.uri("/api/datasource/{id}/tables", datasourceId)
				.contentType(MediaType.APPLICATION_JSON)
				.retrieve()
				.bodyToMono(List.class)
				.timeout(AGENT_SERVICE_TIMEOUT)
				.block();
			if (tables != null) {
				log.info("Found {} tables for datasource {} via Agent service", tables.size(), datasourceId);
				return tables;
			}
		}

		// TODO: Local fallback removed - connector package deleted during Python migration.
		// Enable agent-service.enabled=true and configure Python Agent service.
		throw new RuntimeException("Cannot get tables: agent-service not enabled and local connector removed");
	}

	/**
	 * 获取数据源的数据库配置
	 *
	 * <p>通过数据源类型处理器将数据源实体转换为数据库配置对象。</p>
	 *
	 * @param datasource 数据源实体
	 * @return 数据库配置对象（DbConfigBO）
	 */
	@Override
	public DbConfigBO getDbConfig(Datasource datasource) {
		DatasourceTypeHandler handler = datasourceTypeHandlerRegistry.getRequired(datasource.getType());
		return handler.toDbConfig(datasource);
	}

	/**
	 * 获取数据源表的字段列表
	 *
	 * <p>当 agent-service.enabled=true 时，委托给 Python Agent 服务的
	 * POST /datasource/{id}/tables/{table}/columns 接口；否则使用本地数据库访问器查询。</p>
	 *
	 * @param datasourceId 数据源ID
	 * @param tableName    要查询的表名
	 * @return 指定表的字段名列表
	 * @throws Exception 查询字段列表失败时抛出
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<String> getTableColumns(Integer datasourceId, String tableName) throws Exception {
		log.info("Getting columns for table: {} in datasource: {}", tableName, datasourceId);

		Datasource datasource = this.getDatasourceById(datasourceId);
		if (datasource == null) {
			throw new RuntimeException("Datasource not found with id: " + datasourceId);
		}

		// Delegate to Python Agent service (connector package removed during Python migration)
		if (agentServiceEnabled) {
			WebClient client = webClientBuilder.baseUrl(agentServiceUrl).build();
			List<String> columns = client.post()
				.uri("/api/datasource/{id}/tables/{table}/columns", datasourceId, tableName)
				.contentType(MediaType.APPLICATION_JSON)
				.retrieve()
				.bodyToMono(List.class)
				.timeout(AGENT_SERVICE_TIMEOUT)
				.block();
			if (columns != null) {
				log.info("Found {} columns for table {} in datasource {} via Agent service", columns.size(),
						tableName, datasourceId);
				return columns;
			}
		}

		// TODO: Local fallback removed - connector package deleted during Python migration.
		// Enable agent-service.enabled=true and configure Python Agent service.
		throw new RuntimeException("Cannot get columns: agent-service not enabled and local connector removed");
	}

	/**
	 * 获取数据源的逻辑外键列表
	 *
	 * @param datasourceId 数据源ID
	 * @return 逻辑外键关系列表
	 */
	@Override
	public List<LogicalRelation> getLogicalRelations(Integer datasourceId) {
		log.info("Getting logical relations for datasource: {}", datasourceId);
		return logicalRelationMapper.selectByDatasourceId(datasourceId);
	}

	/**
	 * 添加逻辑外键关系
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>设置外键对应的数据源ID</li>
	 *   <li>检查是否存在相同的外键关系（防止重复添加）</li>
	 *   <li>插入新的外键记录</li>
	 * </ol>
	 * </p>
	 *
	 * @param datasourceId     数据源ID
	 * @param logicalRelation  逻辑外键关系实体
	 * @return 添加后的逻辑外键关系实体
	 */
	@Override
	public LogicalRelation addLogicalRelation(Integer datasourceId, LogicalRelation logicalRelation) {
		log.info("Adding logical relation for datasource: {}", datasourceId);

		// 设置数据源 ID 到外键实体
		logicalRelation.setDatasourceId(datasourceId);

		// 检查是否已存在相同的外键关系
		int exists = logicalRelationMapper.checkExists(datasourceId, logicalRelation.getSourceTableName(),
				logicalRelation.getSourceColumnName(), logicalRelation.getTargetTableName(),
				logicalRelation.getTargetColumnName());

		if (exists > 0) {
			throw new RuntimeException("该逻辑外键关系已存在");
		}

		// 插入新外键记录
		logicalRelationMapper.insert(logicalRelation);
		log.info("Logical relation added successfully with id: {}", logicalRelation.getId());

		return logicalRelation;
	}

	/**
	 * 更新逻辑外键关系
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>验证外键记录是否存在且属于指定数据源</li>
	 *   <li>设置更新后的外键 ID 和数据源 ID</li>
	 *   <li>执行更新操作</li>
	 * </ol>
	 * </p>
	 *
	 * @param datasourceId       数据源ID
	 * @param logicalRelationId  要更新的逻辑外键ID
	 * @param logicalRelation    更新后的逻辑外键关系实体
	 * @return 更新后的逻辑外键关系实体
	 */
	@Override
	public LogicalRelation updateLogicalRelation(Integer datasourceId, Integer logicalRelationId,
			LogicalRelation logicalRelation) {
		log.info("Updating logical relation: {} for datasource: {}", logicalRelationId, datasourceId);

		// 验证外键是否存在且属于该数据源
		LogicalRelation existingRelation = logicalRelationMapper.selectById(logicalRelationId);
		if (existingRelation == null) {
			throw new RuntimeException("逻辑外键不存在，ID: " + logicalRelationId);
		}

		if (!existingRelation.getDatasourceId().equals(datasourceId)) {
			throw new RuntimeException("逻辑外键不属于指定的数据源");
		}

		// 设置更新后的 ID 和数据源 ID
		logicalRelation.setId(logicalRelationId);
		logicalRelation.setDatasourceId(datasourceId);

		// 执行更新
		int updated = logicalRelationMapper.updateById(logicalRelation);
		if (updated == 0) {
			throw new RuntimeException("更新逻辑外键失败");
		}

		log.info("Logical relation updated successfully: {}", logicalRelationId);

		// 返回更新后的数据
		return logicalRelationMapper.selectById(logicalRelationId);
	}

	/**
	 * 删除逻辑外键关系
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>验证外键记录是否存在且属于指定数据源</li>
	 *   <li>执行删除操作</li>
	 * </ol>
	 * </p>
	 *
	 * @param datasourceId       数据源ID
	 * @param logicalRelationId  要删除的逻辑外键ID
	 */
	@Override
	public void deleteLogicalRelation(Integer datasourceId, Integer logicalRelationId) {
		log.info("Deleting logical relation: {} for datasource: {}", logicalRelationId, datasourceId);

		// 验证外键是否属于该数据源
		LogicalRelation logicalRelation = logicalRelationMapper.selectById(logicalRelationId);
		if (logicalRelation == null) {
			throw new RuntimeException("逻辑外键不存在，ID: " + logicalRelationId);
		}

		if (!logicalRelation.getDatasourceId().equals(datasourceId)) {
			throw new RuntimeException("逻辑外键不属于指定的数据源");
		}

		// 删除外键记录
		int deleted = logicalRelationMapper.deleteById(logicalRelationId);
		if (deleted == 0) {
			throw new RuntimeException("删除逻辑外键失败");
		}

		log.info("Logical relation deleted successfully: {}", logicalRelationId);
	}

	/**
	 * 批量保存数据源的逻辑外键关系
	 *
	 * <p>采用全量替换策略：
	 * <ol>
	 *   <li>删除数据源现有的所有外键关系</li>
	 *   <li>对传入的外键列表进行去重处理</li>
	 *   <li>根据 ID 判断执行更新或插入操作</li>
	 * </ol>
	 * </p>
	 *
	 * @param datasourceId       数据源ID
	 * @param logicalRelations   新的逻辑外键关系列表（将替换原有全部记录）
	 * @return 保存后的逻辑外键关系列表
	 */
	@Override
	@Transactional
	public List<LogicalRelation> saveLogicalRelations(Integer datasourceId, List<LogicalRelation> logicalRelations) {
		log.info("Saving {} logical relations for datasource: {}", logicalRelations.size(), datasourceId);

		// 获取现有的所有外键关系
		List<LogicalRelation> existingRelations = logicalRelationMapper.selectByDatasourceId(datasourceId);
		Map<Integer, LogicalRelation> existingMap = existingRelations.stream()
			.collect(Collectors.toMap(LogicalRelation::getId, relation -> relation));

		// 收集传入列表中已存在的 ID
		Set<Integer> incomingIds = logicalRelations.stream()
			.map(LogicalRelation::getId)
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());

		// 删除不在传入列表中的旧外键记录
		int deletedCount = 0;
		for (LogicalRelation existing : existingRelations) {
			if (!incomingIds.contains(existing.getId())) {
				logicalRelationMapper.deleteById(existing.getId());
				deletedCount++;
				log.info("Deleted logical relation: {} -> {}", existing.getSourceTableName(),
						existing.getTargetTableName());
			}
		}
		log.info("Deleted {} logical relations for datasource: {}", deletedCount, datasourceId);

		// 去重检查：避免传入列表中存在重复的外键关系
		List<LogicalRelation> uniqueRelations = new ArrayList<>();
		Set<String> seen = new HashSet<>();

		for (LogicalRelation logicalRelation : logicalRelations) {
			// 用 sourceTable|sourceColumn|targetTable|targetColumn 作为唯一键
			String key = logicalRelation.getSourceTableName() + "|" + logicalRelation.getSourceColumnName() + "|"
					+ logicalRelation.getTargetTableName() + "|" + logicalRelation.getTargetColumnName();

			if (!seen.contains(key)) {
				seen.add(key);
				uniqueRelations.add(logicalRelation);
			}
			else {
				log.warn("跳过重复的逻辑外键: {} -> {}", logicalRelation.getSourceTableName(),
						logicalRelation.getTargetTableName());
			}
		}

		int duplicateCount = logicalRelations.size() - uniqueRelations.size();
		if (duplicateCount > 0) {
			log.warn("检测到并去重了 {} 条重复的逻辑外键", duplicateCount);
		}

		// 插入或更新去重后的外键列表
		int insertedCount = 0;
		int updatedCount = 0;
		for (LogicalRelation logicalRelation : uniqueRelations) {
			logicalRelation.setDatasourceId(datasourceId);

			if (logicalRelation.getId() != null && existingMap.containsKey(logicalRelation.getId())) {
				// 记录已存在，执行更新
				logicalRelationMapper.updateById(logicalRelation);
				updatedCount++;
				log.debug("Updated logical relation: {} -> {}", logicalRelation.getSourceTableName(),
						logicalRelation.getTargetTableName());
			}
			else {
				// 新记录，执行插入
				logicalRelation.setId(null);
				logicalRelationMapper.insert(logicalRelation);
				insertedCount++;
				log.debug("Inserted logical relation: {} -> {}", logicalRelation.getSourceTableName(),
						logicalRelation.getTargetTableName());
			}
		}

		log.info("Saved logical relations for datasource {}: {} inserted, {} updated, {} deleted", datasourceId,
				insertedCount, updatedCount, deletedCount);

		// 返回最新的外键关系列表
		return logicalRelationMapper.selectByDatasourceId(datasourceId);
	}

}
