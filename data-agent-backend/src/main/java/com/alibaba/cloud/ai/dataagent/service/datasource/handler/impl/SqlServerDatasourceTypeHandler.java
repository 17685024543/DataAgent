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
import com.alibaba.cloud.ai.dataagent.service.datasource.handler.DatasourceTypeHandler;
import org.springframework.stereotype.Component;

/**
 * SQL Server 数据库数据源类型处理器
 *
 * <p>负责处理 SQL Server 数据库数据源的类型标识。</p>
 *
 * <p>该处理器使用默认的连接 URL 构建逻辑（直接返回数据源中已配置的连接 URL），
 * 如需自定义连接 URL 格式，可重写 {@link #buildConnectionUrl(Datasource)} 方法。</p>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class SqlServerDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 SQL Server 数据库的类型名称
	 *
	 * @return {@code "sql_server"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.SQL_SERVER.getTypeName();
	}

}
