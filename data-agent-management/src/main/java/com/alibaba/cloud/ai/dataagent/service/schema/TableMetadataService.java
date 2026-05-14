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
package com.alibaba.cloud.ai.dataagent.service.schema;

import com.alibaba.cloud.ai.dataagent.bo.schema.ColumnInfoBO;
import com.alibaba.cloud.ai.dataagent.connector.DbQueryParameter;
import com.alibaba.cloud.ai.dataagent.bo.schema.ResultSetBO;
import com.alibaba.cloud.ai.dataagent.bo.schema.TableInfoBO;
import com.alibaba.cloud.ai.dataagent.util.SqlUtil;
import com.alibaba.cloud.ai.dataagent.connector.accessor.Accessor;
import com.alibaba.cloud.ai.dataagent.connector.accessor.AccessorFactory;
import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 表元数据服务（Table Metadata Service）。
 * <p>
 * 负责从数据库中获取表的列信息、样本数据，并丰富表对象的元数据。
 * 该服务在 Schema 初始化流程中被调用，为向量化存储提供结构化的表文档数据。
 * <p>
 * 在项目中的位置：位于 service/schema 层，被 {@link SchemaServiceImpl} 调用，
 * 通过 {@link Accessor} 访问数据库获取表结构信息。
 *
 * @author vlsmb
 */
@Slf4j
@Service
@AllArgsConstructor
public class TableMetadataService {

	/**
	 * 数据库访问器工厂，用于根据数据库配置创建对应的数据库访问器。
	 * 支持 MySQL、PostgreSQL 等多种数据库类型。
	 */
	private final AccessorFactory accessorFactory;

	/**
	 * Jackson 对象映射器，用于 Java 对象与 JSON 之间的序列化和反序列化。
	 * 在此主要用于将样本数据列表转换为 JSON 字符串存储。
	 */
	private final ObjectMapper objectMapper;

	/**
	 * 批量处理多个表的元数据，提高处理性能。
	 * <p>
	 * 处理流程：批量获取列信息 → 批量获取样本数据 → 逐表丰富元数据。
	 * 采用批量方式减少数据库访问次数，提升整体性能。
	 *
	 * @param tables       待处理的表信息列表，处理后每张表将包含列信息、样本数据、外键等完整元数据
	 * @param dbConfig     数据库连接配置
	 * @param foreignKeyMap 外键映射关系表，key 为表名，value 为外键关系字符串列表
	 * @throws Exception 获取列信息或样本数据失败时抛出异常
	 */
	public void batchEnrichTableMetadata(List<TableInfoBO> tables, DbConfigBO dbConfig,
			Map<String, List<String>> foreignKeyMap) throws Exception {

		// 1. 批量获取所有表的列信息
		Map<String, List<ColumnInfoBO>> tableColumnsMap = fetchTableColumns(tables, dbConfig);

		// 2. 批量获取所有表的列样本数据
		Map<String, Map<String, List<String>>> allTablesSampleData = batchGetSampleDataForTables(dbConfig,
				tableColumnsMap);

		// 3. 处理每个表的元数据（设置列信息、样本数据、主键、外键）
		enrichTablesWithMetadata(tables, tableColumnsMap, allTablesSampleData, foreignKeyMap);
	}

	/**
	 * 批量获取所有表的列信息，减少数据库查询次数。
	 *
	 * @param tables   表信息列表
	 * @param dbConfig 数据库配置
	 * @return 表名到列信息列表的映射（key: 表名, value: 列信息列表）
	 * @throws Exception 获取列信息失败时抛出异常
	 */
	private Map<String, List<ColumnInfoBO>> fetchTableColumns(List<TableInfoBO> tables, DbConfigBO dbConfig)
			throws Exception {
		// 存储表名到列信息的映射
		Map<String, List<ColumnInfoBO>> tableColumnsMap = new HashMap<>();
		// 根据数据库配置获取对应的数据库访问器
		Accessor accessor = accessorFactory.getAccessorByDbConfig(dbConfig);

		// 逐表查询列信息
		for (TableInfoBO table : tables) {
			// 构建查询参数，设置 schema 和目标表名
			DbQueryParameter tableDqp = DbQueryParameter.from(dbConfig)
				.setSchema(dbConfig.getSchema())
				.setTable(table.getName());
			// 执行 SHOW COLUMNS 查询获取列信息
			List<ColumnInfoBO> columnInfoBOS = accessor.showColumns(dbConfig, tableDqp);
			// 按表名缓存列信息
			tableColumnsMap.put(table.getName(), columnInfoBOS);
		}

		return tableColumnsMap;
	}

	/**
	 * 为表设置完整的元数据信息，包括列信息、样本数据和外键。
	 *
	 * @param tables             表信息列表
	 * @param tableColumnsMap    表名到列信息的映射
	 * @param allTablesSampleData 表名到列样本数据的映射
	 * @param foreignKeyMap      外键映射关系
	 */
	private void enrichTablesWithMetadata(List<TableInfoBO> tables, Map<String, List<ColumnInfoBO>> tableColumnsMap,
			Map<String, Map<String, List<String>>> allTablesSampleData, Map<String, List<String>> foreignKeyMap) {

		for (TableInfoBO table : tables) {
			// 获取当前表的所有列信息
			List<ColumnInfoBO> columnInfoBOS = tableColumnsMap.get(table.getName());
			// 获取当前表的列样本数据，如果不存在则使用空 Map
			Map<String, List<String>> tableSampleData = allTablesSampleData.getOrDefault(table.getName(),
					new HashMap<>());

			// 处理列信息：设置列所属的表名和样本数据
			processColumnInfo(columnInfoBOS, table, tableSampleData);

			// 提取并设置表的主键信息
			setTablePrimaryKeys(table, columnInfoBOS);

			// 提取并设置表的外键信息
			setTableForeignKeys(table, foreignKeyMap);
		}
	}

	/**
	 * 为列设置所属的表名和样本数据。
	 *
	 * @param columnInfoBOS    列信息列表
	 * @param table            表信息
	 * @param tableSampleData  该表的列样本数据映射
	 */
	private void processColumnInfo(List<ColumnInfoBO> columnInfoBOS, TableInfoBO table,
			Map<String, List<String>> tableSampleData) {

		for (ColumnInfoBO columnInfoBO : columnInfoBOS) {
			// 设置列所属的表名，便于后续关联
			columnInfoBO.setTableName(table.getName());

			// 从样本数据中获取当前列的样本值列表
			List<String> sampleColumnValue = tableSampleData.getOrDefault(columnInfoBO.getName(), new ArrayList<>());
			// 设置列的样本数据
			setColumnSamples(columnInfoBO, sampleColumnValue);
		}

		// 将处理完成的列信息列表设置回 TableInfoBO，供后续使用
		table.setColumns(columnInfoBOS);
	}

	/**
	 * 将样本数据列表序列化为 JSON 字符串并设置到列信息中。
	 *
	 * @param columnInfoBO     列信息对象
	 * @param sampleColumnValue 样本数据列表
	 */
	private void setColumnSamples(ColumnInfoBO columnInfoBO, List<String> sampleColumnValue) {
		try {
			// 将样本数据列表序列化为 JSON 字符串（如 ["val1","val2","val3"]）
			columnInfoBO.setSamples(objectMapper.writeValueAsString(sampleColumnValue));
		}
		catch (JsonProcessingException e) {
			// 序列化失败时记录错误并设置默认空数组
			log.error("Failed to convert sample data {} to JSON: {}, set default empty", sampleColumnValue,
					e.getMessage());
			columnInfoBO.setSamples("[]");
		}
	}

	/**
	 * 提取并设置表的主键列信息。
	 *
	 * @param table        表信息对象
	 * @param columnInfoBOS 该表的所有列信息
	 */
	private void setTablePrimaryKeys(TableInfoBO table, List<ColumnInfoBO> columnInfoBOS) {
		// 从所有列中过滤出主键列
		List<ColumnInfoBO> primaryKeyColumns = columnInfoBOS.stream().filter(ColumnInfoBO::isPrimary).toList();

		if (!primaryKeyColumns.isEmpty()) {
			// 提取主键列名列表
			List<String> columnNames = primaryKeyColumns.stream()
				.map(ColumnInfoBO::getName)
				.collect(Collectors.toList());
			table.setPrimaryKeys(columnNames);
		}
		else {
			// 无主键时设置为空列表
			table.setPrimaryKeys(new ArrayList<>());
		}
	}

	/**
	 * 提取并设置表的外键信息。
	 *
	 * @param table        表信息对象
	 * @param foreignKeyMap 外键映射关系（key: 表名, value: 外键关系字符串列表）
	 */
	private void setTableForeignKeys(TableInfoBO table, Map<String, List<String>> foreignKeyMap) {
		// 从外键映射中获取当前表的外键关系，如果不存在则返回空列表
		List<String> foreignKeys = foreignKeyMap.getOrDefault(table.getName(), new ArrayList<>());
		// 使用顿号连接多个外键关系
		table.setForeignKey(String.join("、", foreignKeys));
	}

	/**
	 * 批量获取多个表的样本数据，减少数据库查询次数。
	 * <p>
	 * 对每个表的每一列执行一次 SELECT TOP 5 查询，获取该列的样本值。
	 *
	 * @param dbConfig         数据库配置
	 * @param tableColumnsMap  表名到列信息的映射
	 * @return 表名到列样本数据的嵌套映射（key: 表名, value: {key: 列名, value: 样本值列表}）
	 */
	private Map<String, Map<String, List<String>>> batchGetSampleDataForTables(DbConfigBO dbConfig,
			Map<String, List<ColumnInfoBO>> tableColumnsMap) {

		// 外层 Map 键: 表名，值: 该表的列样本数据 Map
		// 内层 Map 键: 列名，值: 该列的样本数据列表（最多 3 条，每条长度不超过 100 字符）
		// 示例数据: {"users": {"id": ["1", "2", "3"], "name": ["张三", "李四", "王五"]}}
		Map<String, Map<String, List<String>>> result = new HashMap<>();
		// 根据数据库配置获取对应的访问器
		Accessor accessor = accessorFactory.getAccessorByDbConfig(dbConfig);

		// 为每个表的所有数据列生成样本数据
		for (Map.Entry<String, List<ColumnInfoBO>> entry : tableColumnsMap.entrySet()) {
			String tableName = entry.getKey();
			List<ColumnInfoBO> columns = entry.getValue();

			if (columns.isEmpty()) {
				// 空列列表时跳过，使用空 Map 作为默认值
				result.put(tableName, new HashMap<>());
				continue;
			}

			// 查询当前表的样本数据
			Map<String, List<String>> tableSampleData = fetchTableSampleData(dbConfig, accessor, tableName, columns);
			result.put(tableName, tableSampleData);
		}

		return result;
	}

	/**
	 * 查询单个表的所有列的样本数据。
	 * <p>
	 * 构建批量查询 SQL，一次性获取多个列的样本数据（每列最多 5 条记录）。
	 *
	 * @param dbConfig  数据库配置
	 * @param accessor  数据库访问器
	 * @param tableName 表名
	 * @param columns   列信息列表
	 * @return 列名到样本数据的映射
	 */
	private Map<String, List<String>> fetchTableSampleData(DbConfigBO dbConfig, Accessor accessor, String tableName,
			List<ColumnInfoBO> columns) {

		try {
			// 将所有列名拼接为逗号分隔的字符串
			String columnNames = columns.stream().map(ColumnInfoBO::getName).collect(Collectors.joining(", "));
			// 构建 SELECT SQL 语句，每个列最多取 5 条样本数据
			String sql = SqlUtil.buildSelectSql(dbConfig.getDialectType(), tableName, columnNames, 5);

			// 构建查询参数
			DbQueryParameter batchParam = new DbQueryParameter();
			batchParam.setSchema(dbConfig.getSchema());
			batchParam.setSql(sql);

			// 执行 SQL 查询并获取结果集
			ResultSetBO resultSet = accessor.executeSqlAndReturnObject(dbConfig, batchParam);
			log.info("Embedding for table: {}, result size: {}", tableName, resultSet.getData().size());

			// 处理并格式化结果集
			return processResultSet(resultSet, columns);
		}
		catch (Exception e) {
			// 查询失败时记录日志并返回空 Map，避免阻塞整体流程
			log.error("Failed to fetch sample data for table: {},use empty map as default value", tableName, e);
			return new HashMap<>();
		}
	}

	/**
	 * 处理查询结果集，提取并格式化样本数据。
	 *
	 * @param resultSet 查询结果集
	 * @param columns   列信息列表
	 * @return 格式化后的列样本数据映射
	 */
	private Map<String, List<String>> processResultSet(ResultSetBO resultSet, List<ColumnInfoBO> columns) {
		Map<String, List<String>> tableSampleData = new HashMap<>();

		// 处理空结果集
		if (resultSet == null || resultSet.getData() == null) {
			return tableSampleData;
		}

		// 从每一行数据中提取各列的样本值
		for (Map<String, String> row : resultSet.getData()) {
			extractSampleDataFromRow(row, columns, tableSampleData);
		}

		// 对样本数据进行过滤和限制
		return filterAndLimitSampleData(tableSampleData);
	}

	/**
	 * 从单行数据中提取所有目标列的值。
	 * <p>
	 * 跳过值为 null 的列，将非 null 值转为字符串存储。
	 *
	 * @param row            数据行（列名到值的映射）
	 * @param columns        目标列信息列表
	 * @param tableSampleData 存储结果的列样本数据映射
	 */
	private void extractSampleDataFromRow(Map<String, String> row, List<ColumnInfoBO> columns,
			Map<String, List<String>> tableSampleData) {
		for (ColumnInfoBO column : columns) {
			String columnName = column.getName();
			Object value = row.get(columnName);
			// 只处理非 null 值
			if (value != null) {
				// 按列名分组收集样本值
				tableSampleData.computeIfAbsent(columnName, k -> new ArrayList<>()).add(String.valueOf(value));
			}
		}
	}

	/**
	 * 过滤和限制每列的样本数据数量。
	 * <p>
	 * 规则：<ul>
	 *   <li>过滤掉 null 值</li>
	 *   <li>去重</li>
	 *   <li>每列最多保留 3 条样本</li>
	 *   <li>每条样本长度不超过 100 字符</li>
	 * </ul>
	 *
	 * @param tableSampleData 原始样本数据
	 * @return 过滤后的样本数据
	 */
	private Map<String, List<String>> filterAndLimitSampleData(Map<String, List<String>> tableSampleData) {
		tableSampleData.replaceAll((col, samples) -> samples.stream()
			.filter(Objects::nonNull)
			.distinct()
			.limit(3)
			.filter(s -> s.length() <= 100)
			.collect(Collectors.toList()));

		return tableSampleData;
	}

}
