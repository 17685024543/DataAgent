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

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import com.alibaba.cloud.ai.dataagent.entity.LogicalRelation;
import java.util.List;

/**
 * 数据源管理服务接口
 *
 * <p>该接口定义了数据源（Datasource）的完整生命周期管理操作，包括查询、创建、更新、删除、
 * 连接测试、表/字段查询、逻辑外键管理等。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，是数据源管理的核心接口</p>
 *
 * <p>主要功能：
 * <ul>
 *   <li>数据源 CRUD 操作</li>
 *   <li>数据源按状态/类型条件查询</li>
 *   <li>数据源连接测试</li>
 *   <li>获取数据源下的表列表和字段列表</li>
 *   <li>数据源的逻辑外键关系管理</li>
 *   <li>获取数据源的数据库配置信息</li>
 * </ul>
 * </p>
 *
 * <p>输入：Datasource 实体、数据源ID、状态/类型等查询条件</p>
 * <p>输出：Datasource 实体列表、DbConfigBO 配置对象、LogicalRelation 外键关系等</p>
 *
 * @author DataAgent Team
 */
public interface DatasourceService {

	/**
	 * 获取所有数据源列表
	 *
	 * @return 数据源列表
	 */
	List<Datasource> getAllDatasource();

	/**
	 * 按状态获取数据源列表
	 *
	 * @param status 数据源状态，如 "active"、"inactive" 等
	 * @return 符合条件的数据源列表
	 */
	List<Datasource> getDatasourceByStatus(String status);

	/**
	 * 按类型获取数据源列表
	 *
	 * @param type 数据源类型，如 "mysql"、"postgresql" 等
	 * @return 符合条件的数据源列表
	 */
	List<Datasource> getDatasourceByType(String type);

	/**
	 * 根据ID获取数据源详情
	 *
	 * @param id 数据源ID
	 * @return 数据源实体，未找到时返回 null
	 */
	Datasource getDatasourceById(Integer id);

	/**
	 * 创建新数据源
	 *
	 * <p>会自动根据数据源类型生成对应的 JDBC 连接 URL，并设置默认的状态和测试状态。</p>
	 *
	 * @param datasource 数据源实体对象
	 * @return 创建后的数据源实体（包含自动生成的ID等字段）
	 */
	Datasource createDatasource(Datasource datasource);

	/**
	 * 更新数据源信息
	 *
	 * <p>更新操作会重新生成连接 URL。</p>
	 *
	 * @param id         数据源ID
	 * @param datasource 更新后的数据源实体
	 * @return 更新后的数据源实体
	 */
	Datasource updateDatasource(Integer id, Datasource datasource);

	/**
	 * 删除数据源
	 *
	 * <p>会先删除与该数据源关联的所有智能体绑定关系，再删除数据源本身。</p>
	 *
	 * @param id 数据源ID
	 */
	void deleteDatasource(Integer id);

	/**
	 * 更新数据源的测试状态
	 *
	 * @param id         数据源ID
	 * @param testStatus 测试状态，如 "success"、"failed"、"unknown"
	 */
	void updateTestStatus(Integer id, String testStatus);

	/**
	 * 测试数据源连接
	 *
	 * <p>通过 ping 方式测试数据源连接是否可用，并自动更新测试状态。</p>
	 *
	 * @param id 数据源ID
	 * @return 连接是否成功
	 */
	boolean testConnection(Integer id);

	/**
	 * 获取数据源关联的智能体列表（已废弃）
	 *
	 * @deprecated 请使用 {@link AgentDatasourceService} 中的方法替代
	 */
	@Deprecated
	List<AgentDatasource> getAgentDatasource(Long agentId);

	/**
	 * 获取指定数据源下的所有表名
	 *
	 * @param datasourceId 数据源ID
	 * @return 表名列表
	 * @throws Exception 获取表列表失败时抛出
	 */
	List<String> getDatasourceTables(Integer datasourceId) throws Exception;

	/**
	 * 获取数据源表的字段列表
	 *
	 * @param datasourceId 数据源ID
	 * @param tableName    表名
	 * @return 字段名列表
	 * @throws Exception 获取字段列表失败时抛出
	 */
	List<String> getTableColumns(Integer datasourceId, String tableName) throws Exception;

	/**
	 * 获取数据源的数据库配置信息
	 *
	 * @param datasource 数据源实体
	 * @return 数据库配置对象（DbConfigBO）
	 */
	DbConfigBO getDbConfig(Datasource datasource);

	/**
	 * 获取数据源的逻辑外键列表
	 *
	 * @param datasourceId 数据源ID
	 * @return 逻辑外键关系列表
	 */
	List<LogicalRelation> getLogicalRelations(Integer datasourceId);

	/**
	 * 添加逻辑外键关系
	 *
	 * <p>添加前会检查是否已存在相同的外键关系，避免重复。</p>
	 *
	 * @param datasourceId     数据源ID
	 * @param logicalRelation  逻辑外键关系实体
	 * @return 添加后的逻辑外键关系实体
	 */
	LogicalRelation addLogicalRelation(Integer datasourceId, LogicalRelation logicalRelation);

	/**
	 * 更新逻辑外键关系
	 *
	 * @param datasourceId       数据源ID
	 * @param relationId         逻辑外键ID
	 * @param logicalRelation    更新后的逻辑外键关系实体
	 * @return 更新后的逻辑外键关系实体
	 */
	LogicalRelation updateLogicalRelation(Integer datasourceId, Integer relationId, LogicalRelation logicalRelation);

	/**
	 * 删除逻辑外键关系
	 *
	 * @param datasourceId       数据源ID
	 * @param logicalRelationId  逻辑外键ID
	 */
	void deleteLogicalRelation(Integer datasourceId, Integer logicalRelationId);

	/**
	 * 批量保存逻辑外键关系
	 *
	 * <p>采用全量替换策略：先删除数据源原有的所有外键关系，再插入新的外键列表。
	 * 支持去重处理，相同的外键关系只会保留一条。</p>
	 *
	 * @param datasourceId       数据源ID
	 * @param logicalRelations   新的逻辑外键关系列表
	 * @return 保存后的逻辑外键关系列表
	 */
	List<LogicalRelation> saveLogicalRelations(Integer datasourceId, List<LogicalRelation> logicalRelations);

}
