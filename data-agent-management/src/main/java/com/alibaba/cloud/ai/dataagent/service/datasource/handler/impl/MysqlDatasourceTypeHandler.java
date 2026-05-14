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

import java.util.Locale;

/**
 * MySQL 数据库数据源类型处理器
 *
 * <p>负责处理 MySQL 数据库数据源的连接 URL 生成、连接测试 URL 规范化等功能。</p>
 *
 * <p>JDBC URL 格式：</p>
 * <pre>{@code jdbc:mysql://host:port/database?useUnicode=true&characterEncoding=utf-8&...}</pre>
 *
 * <p>在项目中的位置：datasource.handler.impl 包下，作为 {@link DatasourceTypeHandler} 的实现类</p>
 *
 * @author DataAgent Team
 */
@Component
public class MysqlDatasourceTypeHandler implements DatasourceTypeHandler {

	/**
	 * 返回 MySQL 数据库的类型名称
	 *
	 * @return {@code "mysql"}
	 */
	@Override
	public String typeName() {
		return BizDataSourceTypeEnum.MYSQL.getTypeName();
	}

	/**
	 * 构建 MySQL 数据库的 JDBC 连接 URL
	 *
	 * <p>如果缺少必要连接字段（主机、端口、数据库名），则直接返回已配置的连接 URL。</p>
	 *
	 * <p>URL 参数说明：
	 * <ul>
	 *   <li>useUnicode=true&amp;characterEncoding=utf-8：支持中文编码</li>
	 *   <li>zeroDateTimeBehavior=convertToNull：零日期时间自动转换为 null</li>
	 *   <li>transformedBitIsBoolean=true：BIT 类型映射为 Boolean</li>
	 *   <li>allowMultiQueries=true：允许在单条语句中执行多个 SQL</li>
	 *   <li>allowPublicKeyRetrieval=true：允许从服务器获取公钥</li>
	 *   <li>useSSL=false：默认不使用 SSL</li>
	 *   <li>serverTimezone=Asia/Shanghai：设置服务器时区为上海</li>
	 * </ul>
	 * </p>
	 *
	 * @param datasource 数据源实体
	 * @return MySQL 的 JDBC 连接 URL
	 */
	@Override
	public String buildConnectionUrl(Datasource datasource) {
		// 缺少必要连接字段时直接返回已有 URL
		if (!hasRequiredConnectionFields(datasource)) {
			return datasource.getConnectionUrl();
		}
		// 构建 MySQL JDBC URL，包含常用连接参数
		return String.format(
				"jdbc:mysql://%s:%d/%s?useUnicode=true&characterEncoding=utf-8&zeroDateTimeBehavior=convertToNull&transformedBitIsBoolean=true&allowMultiQueries=true&allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai",
				datasource.getHost(), datasource.getPort(), datasource.getDatabaseName());
	}

	/**
	 * 规范化 MySQL 连接测试 URL
	 *
	 * <p>确保测试 URL 中包含 serverTimezone 和 useSSL 参数，
	 * 避免因缺少这些参数导致连接测试失败。</p>
	 *
	 * @param datasource 数据源实体
	 * @param url        原始连接 URL
	 * @return 规范化后的测试 URL
	 */
	@Override
	public String normalizeTestUrl(Datasource datasource, String url) {
		String updated = url;
		String lowerUrl = updated.toLowerCase(Locale.ROOT);
		// 检查并补充 serverTimezone 参数
		if (!lowerUrl.contains("servertimezone=")) {
			updated = appendParam(updated, "serverTimezone", "Asia/Shanghai");
			lowerUrl = updated.toLowerCase(Locale.ROOT);
		}
		// 检查并补充 useSSL 参数
		if (!lowerUrl.contains("usessl=")) {
			updated = appendParam(updated, "useSSL", "false");
		}
		return updated;
	}

	/**
	 * 向 URL 追加查询参数
	 *
	 * <p>根据原始 URL 是否已包含查询参数，自动选择 {@code ?} 或 {@code &} 作为分隔符。</p>
	 *
	 * @param url   原始 URL
	 * @param key   参数名
	 * @param value 参数值
	 * @return 追加参数后的完整 URL
	 */
	private String appendParam(String url, String key, String value) {
		return url + (url.contains("?") ? "&" : "?") + key + "=" + value;
	}

}
