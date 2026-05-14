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
package com.alibaba.cloud.ai.dataagent.service.datasource.handler.impl;

import com.alibaba.cloud.ai.dataagent.enums.BizDataSourceTypeEnum;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import com.alibaba.cloud.ai.dataagent.service.datasource.handler.DatasourceTypeHandler;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL 数据库数据源类型处理器
 *
 * <p>负责处理 PostgreSQL 数据库数据源的连接 URL 生成和 Schema 提取。</p>
 *
 * <p>JDBC URL 格式：</p>
 * <pre>{@code jdbc:postgresql://host:port/database?useUnicode=true&characterEncoding=utf-8&useSSL=false&serverTimezone=Asia/Shanghai}</pre>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class PostgreSqlDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 PostgreSQL 数据库的类型名称
	 *
	 * @return {@code "postgresql"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.POSTGRESQL.getTypeName();
	}

	/**
	 * 构建 PostgreSQL 数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少必要连接字段（主机、端口、数据库名），则直接返回已配置的连接 URL。</p>
	 *
	 * <p>databaseName 支持 "database|schema" 格式，此时只取 database 部分用于构建 URL。</p>
	 *
	 * @param datasource 数据源实体
	 * @return PostgreSQL 的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}
		// 提取数据库名（格式为 "database|schema"，只取 database 部分）
		String databaseName = datasource.getDatabaseName();
		if (databaseName != null && databaseName.contains("|")) {
			databaseName = databaseName.split("\\|")[0];
		}
		// 构建 PostgreSQL JDBC URL，包含常用连接参数
		return String.format(
				"jdbc:postgresql://%s:%d/%s?useUnicode=true&characterEncoding=utf-8&useSSL=false&serverTimezone=Asia/Shanghai",
				datasource.getHost(), datasource.getPort(), databaseName);
	}

	/**
	 * 提取 PostgreSQL 数据库的 Schema 名称
	 *
	 * <p>databaseName 字段支持 "database|schema" 格式，该方法提取 "|" 后面的 schema 部分。
	 * 如果未提供 schema，则直接返回 databaseName。</p>
	 *
	 * @param datasource 数据源实体
	 * @return schema 名称，如果未指定则返回 databaseName
	 */
	@Override
	public String extractSchemaName(Datasource datasource) {
		// databaseName 格式为 "database|schema"，提取 schema 部分
		String databaseName = datasource.getDatabaseName();
		if (databaseName != null && databaseName.contains("|")) {
			String[] parts = databaseName.split("\\|");
			return parts.length > 1 ? parts[1] : parts[0];
		}
		return databaseName;
	}

}
