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
 * H2 内存数据库数据源类型处理器
 *
 * <p>负责处理 H2 内存数据库数据源的连接 URL 生成和类型标识。</p>
 *
 * <p>主要用于开发和测试环境，JDBC URL 格式：</p>
 * <pre>{@code jdbc:h2:mem:databaseName;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=true;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE}</pre>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class H2DatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 H2 数据库的类型名称
	 *
	 * @return {@code "h2"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.H2.getTypeName();
	}

	/**
	 * 构建 H2 内存数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少必要连接字段（如数据库名），则直接返回已配置的连接 URL。</p>
	 *
	 * <p>URL 参数说明：
	 * <ul>
	 *   <li>DB_CLOSE_DELAY=-1：数据库在最后一个连接关闭后不自动删除</li>
	 *   <li>DATABASE_TO_LOWER=true：表名和字段名自动转为小写</li>
	 *   <li>MODE=MySQL：兼容 MySQL 语法</li>
	 *   <li>DB_CLOSE_ON_EXIT=FALSE：JVM 退出时不自动关闭数据库</li>
	 * </ul>
	 * </p>
	 *
	 * @param datasource 数据源实体
	 * @return H2 数据库的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}
		// 构建 H2 内存数据库 JDBC URL
		return String.format(
				"jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=true;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE",
				datasource.getDatabaseName());
	}

}
