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
 * Oracle 数据库数据源类型处理器
 *
 * <p>负责处理 Oracle 数据库数据源的连接 URL 生成、Schema 提取和测试 URL 规范化。</p>
 *
 * <p>JDBC URL 格式：{@code jdbc:oracle:thin:@host:port/serviceName}</p>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class OracleDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 Oracle 数据库的类型名称
	 *
	 * @return {@code "oracle"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.ORACLE.getTypeName();
	}

	/**
	 * 构建 Oracle 数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少必要连接字段（主机、端口、数据库名/服务名），则直接返回已配置的连接 URL。</p>
	 *
	 * <p>JDBC URL 格式：{@code jdbc:oracle:thin:@host:port/serviceName}</p>
	 *
	 * @param datasource 数据源实体
	 * @return Oracle 的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}
		// 构建 Oracle JDBC URL，使用 SID 连接格式
		return String.format("jdbc:oracle:thin:@%s:%d/%s", datasource.getHost(), datasource.getPort(),
				datasource.getDatabaseName());
	}

	/**
	 * 规范化 Oracle 连接测试 URL
	 *
	 * <p>Oracle 数据库基本连接无需额外参数，直接返回原始 URL。</p>
	 *
	 * @param datasource 数据源实体
	 * @param url        原始连接 URL
	 * @return 原始 URL（无需规范化）
	 */
	@Override
	public String normalizeTestUrl(Datasource datasource, String url) {
		// Oracle 基本连接不需要额外参数
		return url;
	}

	/**
	 * 提取 Oracle 数据库的 Schema 名称
	 *
	 * <p>databaseName 字段存储格式为 "serviceName|schemaName"，使用 "|" 分隔。
	 * 该方法提取分隔符后的 schema 名称部分。</p>
	 *
	 * <p>如果没有提供 schema 名称（不包含 "|" 分隔符），则返回 null，
	 * 此时 Oracle JDBC 驱动会使用当前用户名作为默认 schema。</p>
	 *
	 * @param datasource 数据源实体
	 * @return schema 名称，如果未指定则返回 null
	 */
	@Override
	public String extractSchemaName(Datasource datasource) {
		// Oracle 的 databaseName 存储格式为 "serviceName|schemaName"
		String databaseName = datasource.getDatabaseName();
		if (databaseName != null && databaseName.contains("|")) {
			String[] parts = databaseName.split("\\|");
			if (parts.length == 2) {
				return parts[1]; // 返回 schema 名称部分
			}
		}
		// 如果没有指定 schema，返回 null，由 OracleJdbcDdl.getSchema() 使用 getUserName() 获取
		return null;
	}

}
