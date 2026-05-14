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
 * Hive 数据库数据源类型处理器
 *
 * <p>负责处理 Hive 数据库数据源的连接 URL 生成和类型标识。</p>
 *
 * <p>JDBC URL 格式：{@code jdbc:hive2://host:port/database}</p>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class HiveDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 Hive 数据库的类型名称
	 *
	 * @return {@code "hive"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.HIVE.getTypeName();
	}

	/**
	 * 构建 Hive 数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少必要连接字段（主机、端口、数据库名），则直接返回已配置的连接 URL。</p>
	 *
	 * <p>JDBC URL 格式：{@code jdbc:hive2://host:port/database}</p>
	 *
	 * @param datasource 数据源实体
	 * @return Hive 的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}

		// 构建 Hive JDBC URL
		return String.format("jdbc:hive2://%s:%d/%s", datasource.getHost(), datasource.getPort(),
				datasource.getDatabaseName());
	}

	/**
	 * 规范化 Hive 连接测试 URL
	 *
	 * <p>Hive 数据库无需额外参数，直接返回原始 URL。</p>
	 *
	 * @param datasource 数据源实体
	 * @param url        原始连接 URL
	 * @return 原始 URL（无需规范化）
	 */
	@Override
	public String normalizeTestUrl(Datasource datasource, String url) {
		return url;
	}

}
