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
package com.alibaba.cloud.ai.dataagent.service.datasource.handler;

import com.alibaba.cloud.ai.dataagent.enums.DbAccessTypeEnum;
import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import org.springframework.util.StringUtils;

/**
 * 数据源类型处理器接口
 *
 * <p>定义了不同数据库类型（MySQL、PostgreSQL、Oracle、Hive 等）的统一处理规范，
 * 每种数据库类型都有对应的实现类。通过该接口屏蔽不同数据库之间的差异，
 * 为上层提供统一的数据源配置、连接 URL 生成等功能。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，datasource.handler 包下</p>
 *
 * <p>核心能力：
 * <ul>
 *   <li>获取数据源类型名称</li>
 *   <li>生成 JDBC 连接 URL</li>
 *   <li>将数据源实体转换为数据库配置对象（DbConfigBO）</li>
 *   <li>提取数据库 schema 名称</li>
 *   <li>规范化测试连接 URL</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
public interface DatasourceTypeHandler {

	/**
	 * 获取数据源类型名称
	 *
	 * <p>每个实现类返回对应的类型标识，如 "mysql"、"postgresql"、"oracle" 等。</p>
	 *
	 * @return 数据源类型名称
	 */
	String typeName();

	/**
	 * 获取连接类型
	 *
	 * <p>默认返回 JDBC 类型（{@link DbAccessTypeEnum#JDBC}），
	 * 特殊类型（如 SSH 隧道）可重写此方法。</p>
	 *
	 * @return 连接类型代码
	 */
	default String connectionType() {
		return DbAccessTypeEnum.JDBC.getCode();
	}

	/**
	 * 获取方言类型
	 *
	 * <p>默认与数据源类型名称相同，部分数据库可自定义方言标识。</p>
	 *
	 * @return 方言类型
	 */
	default String dialectType() {
		return typeName();
	}

	/**
	 * 判断当前处理器是否支持指定类型
	 *
	 * @param type 待匹配的数据源类型名称
	 * @return true 如果支持该类型（不区分大小写）
	 */
	default boolean supports(String type) {
		return typeName().equalsIgnoreCase(type);
	}

	/**
	 * 检查数据源是否包含必要的连接字段
	 *
	 * <p>默认检查 host、port、databaseName 是否均不为空。
	 * 各类型处理器可根据实际需求重写此方法。</p>
	 *
	 * @param datasource 数据源实体
	 * @return true 如果包含所有必要字段
	 */
	default boolean hasRequiredConnectionFields(Datasource datasource) {
		return datasource.getHost() != null && datasource.getPort() != null && datasource.getDatabaseName() != null;
	}

	/**
	 * 构建 JDBC 连接 URL
	 *
	 * <p>如果数据源未提供主机/端口/数据库名等必要字段，
	 * 则直接返回已配置的连接 URL（如果有）。</p>
	 *
	 * @param datasource 数据源实体
	 * @return 构建的 JDBC 连接 URL
	 */
	default String buildConnectionUrl(Datasource datasource) {
		return datasource.getConnectionUrl();
	}

	/**
	 * 解析并获取连接 URL
	 *
	 * <p>如果数据源已配置连接 URL 则直接返回，否则调用 {@link #buildConnectionUrl(Datasource)} 生成。</p>
	 *
	 * @param datasource 数据源实体
	 * @return 最终的连接 URL
	 */
	default String resolveConnectionUrl(Datasource datasource) {
		String existing = datasource.getConnectionUrl();
		if (StringUtils.hasText(existing)) {
			return existing;
		}
		return buildConnectionUrl(datasource);
	}

	/**
	 * 提取数据库 schema 名称
	 *
	 * <p>默认返回 datasource.getDatabaseName()，部分数据库（如 Oracle）可能存储了
	 * "serviceName|schemaName" 格式的数据，需要特殊处理。</p>
	 *
	 * @param datasource 数据源实体
	 * @return schema 名称
	 */
	default String extractSchemaName(Datasource datasource) {
		return datasource.getDatabaseName();
	}

	/**
	 * 将数据源实体转换为数据库配置对象
	 *
	 * <p>生成统一的 {@link DbConfigBO} 对象，包含 URL、用户名、密码、连接类型、方言类型和 schema 信息。</p>
	 *
	 * @param datasource 数据源实体
	 * @return 数据库配置对象
	 */
	default DbConfigBO toDbConfig(Datasource datasource) {
		DbConfigBO config = new DbConfigBO();
		config.setUrl(resolveConnectionUrl(datasource));
		config.setUsername(datasource.getUsername());
		config.setPassword(datasource.getPassword());
		config.setConnectionType(connectionType());
		config.setDialectType(dialectType());
		config.setSchema(extractSchemaName(datasource));
		return config;
	}

	/**
	 * 规范化用于连接测试的 URL
	 *
	 * <p>部分数据库在测试连接时需要添加特定参数（如时区、SSL 设置等），
	 * 各类型处理器可重写此方法进行定制化处理。</p>
	 *
	 * @param datasource 数据源实体
	 * @param url        原始连接 URL
	 * @return 规范化后的测试 URL
	 */
	default String normalizeTestUrl(Datasource datasource, String url) {
		return url;
	}

}
