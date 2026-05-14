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
package com.alibaba.cloud.ai.dataagent.service.vectorstore;

import com.alibaba.cloud.ai.dataagent.constant.Constant;
import com.alibaba.cloud.ai.dataagent.constant.DocumentMetadataConstant;
import com.alibaba.cloud.ai.dataagent.mapper.AgentKnowledgeMapper;
import com.alibaba.cloud.ai.dataagent.mapper.BusinessKnowledgeMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 动态过滤条件构造服务（Dynamic Filter Service）。
 * <p>
 * 根据 Agent ID、向量类型和业务数据，动态构建向量数据库的过滤表达式（Filter Expression），
 * 用于在向量检索时精准过滤目标文档。
 * <p>
 * 核心逻辑：
 * <ul>
 *   <li>根据向量类型选择不同的数据表进行查询</li>
 *   <li>对于 AGENT_KNOWLEDGE 类型，查询 MySQL 获取启用的知识库文档 ID 列表</li>
 *   <li>对于 BUSINESS_TERM 类型，查询 MySQL 获取需要召回的业务术语 ID 列表</li>
 *   <li>将数据库查询结果转换为向量库的 IN 过滤条件</li>
 * </ul>
 * <p>
 * 在项目中的位置：位于向量检索链路中，被 {@link AgentVectorStoreServiceImpl#search} 调用，
 * 作为检索前的过滤条件构建环节。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
@Slf4j
@Component
@AllArgsConstructor
public class DynamicFilterService {

	/**
	 * 智能体知识映射器，用于查询 agent_knowledge 表中启用状态的知识文档 ID。
	 */
	private final AgentKnowledgeMapper agentKnowledgeMapper;

	/**
	 * 业务知识映射器，用于查询 business_knowledge 表中需要召回的业务术语 ID。
	 */
	private final BusinessKnowledgeMapper businessKnowledgeMapper;

	/**
	 * 构建动态过滤表达式。
	 * <p>
	 * 根据 Agent ID 和向量类型组合基础过滤条件，并根据向量类型追加额外的业务逻辑过滤：
	 * <ul>
	 *   <li>AGENT_KNOWLEDGE：查询 MySQL 获取启用状态的知识文档 ID 列表</li>
	 *   <li>BUSINESS_TERM：查询 MySQL 获取需要召回的业务术语 ID 列表</li>
	 *   <li>其他类型：仅使用 agentId + vectorType 基础过滤</li>
	 * </ul>
	 *
	 * @param agentId   Agent 唯一标识
	 * @param vectorType 向量类型（如 TABLE、COLUMN、AGENT_KNOWLEDGE、BUSINESS_TERM）
	 * @return 组合后的过滤表达式，如果无有效数据则返回 null
	 */
	public Filter.Expression buildDynamicFilter(String agentId, String vectorType) {
		FilterExpressionBuilder b = new FilterExpressionBuilder();
		List<Filter.Expression> conditions = new ArrayList<>();

		// 必须条件：Agent ID 和向量类型匹配
		conditions.add(b.eq(Constant.AGENT_ID, agentId).build());
		conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, vectorType).build());

		switch (vectorType) {

			case DocumentMetadataConstant.AGENT_KNOWLEDGE:
				// 场景 A: 知识库文档 -> 需要查 MySQL 获取启用状态的知识 ID 列表
				List<Integer> validIds = agentKnowledgeMapper.selectRecalledKnowledgeIds(Integer.valueOf(agentId));

				if (validIds.isEmpty()) {
					log.warn("Agent {} has no recalled knowledge documents. Returning empty filter signal.", agentId);
					return null;
				}
				else {
					// 加入 ID 过滤：只检索已启用的知识文档
					conditions.add(b.in(DocumentMetadataConstant.DB_AGENT_KNOWLEDGE_ID, validIds.toArray()).build());
				}
				break;

			case DocumentMetadataConstant.BUSINESS_TERM:
				// 场景 B: 业务知识 -> 查询 business_knowledge 表获取需要召回的术语 ID
				List<Long> recalledBusinessKnowledgeIds = businessKnowledgeMapper
					.selectRecalledKnowledgeIds(Long.valueOf(agentId));

				if (recalledBusinessKnowledgeIds.isEmpty()) {
					log.warn("Agent {} has no recalled business terms. Returning empty filter signal.", agentId);
					return null;
				}
				else {
					// 添加 ID 过滤：只检索已启用的业务术语
					conditions
						.add(b.in(DocumentMetadataConstant.DB_BUSINESS_TERM_ID, recalledBusinessKnowledgeIds.toArray())
							.build());
				}
				break;

			default:
				// 其他类型（如 TABLE/COLUMN），默认只用 agentId + vectorType 过滤，不做额外处理
				log.debug("Using default filter for type: {}", vectorType);
				break;
		}

		// 组合所有条件为 AND 表达式
		return combineWithAnd(conditions);
	}

	/**
	 * 将多个过滤条件用 AND 逻辑运算符连接起来。
	 * <p>
	 * 处理逻辑：
	 * <ol>
	 *   <li>条件列表为空或 null 时返回 null</li>
	 *   <li>只有一个条件时直接返回，无需拼接 AND</li>
	 *   <li>多个条件时从左到右两两组合</li>
	 * </ol>
	 *
	 * @param conditions 过滤条件列表
	 * @return 组合后的 AND 表达式，条件为空时返回 null
	 */
	public static Filter.Expression combineWithAnd(List<Filter.Expression> conditions) {
		// 1. 判空
		if (conditions == null || conditions.isEmpty()) {
			return null;
		}

		// 2. 如果只有一个条件，直接返回，不用拼 AND
		if (conditions.size() == 1) {
			return conditions.get(0);
		}

		// 3. 核心逻辑：循环两两拼接
		// 初始结果是第一个条件
		Filter.Expression result = conditions.get(0);

		// 从第二个条件开始遍历
		for (int i = 1; i < conditions.size(); i++) {
			Filter.Expression nextCondition = conditions.get(i);

			// 手动创建 Expression 对象
			// 结构：(Result AND Next)
			result = new Filter.Expression(Filter.ExpressionType.AND, // 指定操作符
					result, // 左节点 (累加的结果)
					nextCondition // 右节点 (当前条件)
			);
		}

		return result;
	}

	/**
	 * 将键值对映射转换为过滤表达式字符串。
	 * <p>
	 * 支持的值类型：String（自动转义）、Number、Boolean、Enum。
	 * 键名必须只包含字母、数字和下划线。
	 *
	 * @param filterMap 过滤条件键值对
	 * @return 格式化后的过滤表达式字符串，如 "key1 == 'value1' && key2 == 100"
	 * @throws IllegalArgumentException 如果键名包含非法字符
	 */
	public static String buildFilterExpressionString(Map<String, Object> filterMap) {
		if (filterMap == null || filterMap.isEmpty()) {
			return null;
		}

		// 验证键名是否合法（只包含字母、数字和下划线）
		for (String key : filterMap.keySet()) {
			if (!key.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
				throw new IllegalArgumentException("Invalid key name: " + key
						+ ". Keys must start with a letter or underscore and contain only alphanumeric characters and underscores.");
			}
		}

		return filterMap.entrySet().stream().map(entry -> {
			String key = entry.getKey();
			Object value = entry.getValue();

			// 处理空值
			if (value == null) {
				return key + " == null";
			}

			// 根据值的类型决定如何格式化
			if (value instanceof String) {
				// 转义字符串中的特殊字符
				String escapedValue = escapeStringLiteral((String) value);
				return key + " == '" + escapedValue + "'";
			}
			else if (value instanceof Number) {
				// 数字类型直接使用
				return key + " == " + value;
			}
			else if (value instanceof Boolean) {
				// 布尔值使用小写形式
				return key + " == " + ((Boolean) value).toString().toLowerCase();
			}
			else if (value instanceof Enum) {
				// 枚举类型，转换为字符串并转义
				String enumValue = ((Enum<?>) value).name();
				String escapedValue = escapeStringLiteral(enumValue);
				return key + " == '" + escapedValue + "'";
			}
			else {
				// 其他类型尝试转换为字符串并转义
				String stringValue = value.toString();
				String escapedValue = escapeStringLiteral(stringValue);
				return key + " == '" + escapedValue + "'";
			}
		}).collect(Collectors.joining(" && "));
	}

	/**
	 * 转义字符串字面量中的特殊字符。
	 * <p>
	 * 处理反斜杠、单引号、换行符、回车符、制表符等特殊字符的转义。
	 *
	 * @param input 原始字符串
	 * @return 转义后的字符串
	 */
	public static String escapeStringLiteral(String input) {
		if (input == null) {
			return "";
		}

		// 转义反斜杠和单引号
		String escaped = input.replace("\\", "\\\\").replace("'", "\\'");

		// 转义其他特殊字符
		escaped = escaped.replace("\n", "\\n")
			.replace("\r", "\\r")
			.replace("\t", "\\t")
			.replace("\b", "\\b")
			.replace("\f", "\\f");

		return escaped;
	}

	/**
	 * 构建用于表检索的过滤表达式。
	 * <p>
	 * 过滤条件包含：datasourceId 匹配、vectorType 为 TABLE，以及可选的表名列表过滤。
	 *
	 * @param datasourceId 数据源 ID
	 * @param tableNames   要检索的表名列表，可以为空
	 * @return 过滤表达式，如果表名列表为空则返回 null
	 */
	public Filter.Expression buildFilterExpressionForSearchTables(Integer datasourceId,
			List<String> tableNames) {
		FilterExpressionBuilder b = new FilterExpressionBuilder();
		List<Filter.Expression> conditions = new ArrayList<>();

		// 1. 基础条件：datasourceId
		conditions.add(b.eq(Constant.DATASOURCE_ID, datasourceId.toString()).build());

		// 2. 基础条件：vectorType = TABLE
		conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE).build());

		// 3. 动态条件：表名列表 IN 查询
		if (tableNames != null && !tableNames.isEmpty()) {
			conditions.add(b.in(DocumentMetadataConstant.NAME, tableNames.toArray()).build());
		}
		else {
			log.warn("Table names list is empty. Returning empty filter signal.");
			return null;
		}
		return combineWithAnd(conditions);
	}

	/**
	 * 构建用于列检索的过滤表达式。
	 * <p>
	 * 过滤条件包含：datasourceId 匹配、vectorType 为 COLUMN，以及上游表名列表过滤。
	 *
	 * @param datasourceId   数据源 ID
	 * @param upstreamTableNames 上游表名列表
	 * @return 过滤表达式
	 * @throws IllegalArgumentException 如果上游表名列表为空
	 */
	public Filter.Expression buildFilterExpressionForSearchColumns(Integer datasourceId,
			List<String> upstreamTableNames) {
		if (upstreamTableNames == null || upstreamTableNames.isEmpty()) {
			log.warn("Upstream table names list is empty. Returning empty filter signal.");
			return null;
		}

		FilterExpressionBuilder b = new FilterExpressionBuilder();
		List<Filter.Expression> conditions = new ArrayList<>();

		// 1. DatasourceId 条件
		conditions.add(b.eq(Constant.DATASOURCE_ID, datasourceId.toString()).build());

		// 2. VectorType 条件
		conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.COLUMN).build());

		// 3. TableName 条件
		conditions.add(b.in(DocumentMetadataConstant.TABLE_NAME, upstreamTableNames.toArray()).build());

		return combineWithAnd(conditions);
	}

}
