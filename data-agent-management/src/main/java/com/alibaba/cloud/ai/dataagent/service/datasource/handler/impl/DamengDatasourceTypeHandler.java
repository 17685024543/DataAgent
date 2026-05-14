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
 * 达梦数据库数据源类型处理器
 *
 * <p>负责处理达梦（DM）数据库数据源的连接 URL 生成和类型标识。</p>
 *
 * <p>JDBC URL 格式：{@code jdbc:dm://host:port}</p>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class DamengDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回达梦数据库的类型名称
	 *
	 * @return {@code "dameng"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.DAMENG.getTypeName();
	}

	/**
	 * 构建达梦数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少主机、端口等必要连接字段，则直接返回数据源中已配置的连接 URL。</p>
	 *
	 * <p>JDBC URL 格式：{@code jdbc:dm://host:port}</p>
	 *
	 * @param datasource 数据源实体
	 * @return 达梦数据库的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}
		// 构建达梦 JDBC URL
		return String.format("jdbc:dm://%s:%d", datasource.getHost(), datasource.getPort());
	}

}
