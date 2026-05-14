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

import com.alibaba.cloud.ai.dataagent.connector.DbQueryParameter;
import com.alibaba.cloud.ai.dataagent.bo.schema.ForeignKeyInfoBO;
import com.alibaba.cloud.ai.dataagent.bo.schema.TableInfoBO;
import com.alibaba.cloud.ai.dataagent.constant.Constant;
import com.alibaba.cloud.ai.dataagent.constant.DocumentMetadataConstant;
import com.alibaba.cloud.ai.dataagent.enums.BizDataSourceTypeEnum;
import com.alibaba.cloud.ai.dataagent.util.JsonUtil;
import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import com.alibaba.cloud.ai.dataagent.connector.accessor.Accessor;
import com.alibaba.cloud.ai.dataagent.connector.accessor.AccessorFactory;
import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.dto.datasource.SchemaInitRequest;
import com.alibaba.cloud.ai.dataagent.dto.schema.ColumnDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.SchemaDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.TableDTO;
import com.alibaba.cloud.ai.dataagent.service.vectorstore.AgentVectorStoreService;
import com.alibaba.cloud.ai.dataagent.service.vectorstore.DynamicFilterService;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.alibaba.cloud.ai.dataagent.util.DocumentConverterUtil.convertColumnsToDocuments;
import static com.alibaba.cloud.ai.dataagent.util.DocumentConverterUtil.convertTablesToDocuments;

/**
 * 数据库 Schema 服务实现类（Schema Service Implementation）。
 * <p>
 * 实现了 {@link SchemaService} 接口，提供了数据库 Schema 初始化、表结构检索、
 * 外键关系处理和文档构建等完整功能。
 * <p>
 * 核心工作流程：
 * <ol>
 *   <li>获取数据源配置，通过 {@link Accessor} 访问数据库</li>
 *   <li>清理旧的 Schema 数据，避免脏数据残留</li>
 *   <li>提取外键关系、表和列的元信息</li>
 *   <li>对于大量表（>5），使用并行处理加速</li>
 *   <li>将结果转换为文档并存储到向量数据库</li>
 * </ol>
 * <p>
 * 在项目中的位置：位于 service/schema 层，是 Schema 管理和文档构建的核心实现。
 *
 * @author vlsmb
 */
@Slf4j
@Service
@AllArgsConstructor
public class SchemaServiceImpl implements SchemaService {

	/**
	 * 数据库操作专用线程池，用于并行处理大量表结构元数据。
	 * 使用独立线程池避免阻塞业务线程。
	 */
	private final ExecutorService dbOperationExecutor;

	/**
	 * 数据库访问器工厂，根据不同的数据库类型（MySQL、PostgreSQL 等）创建对应的访问器。
	 * 通过该工厂获取适配当前数据源类型的 {@link Accessor} 实例。
	 */
	private final AccessorFactory accessorFactory;

	/**
	 * 表元数据服务，负责批量获取和丰富表的列信息、样本数据和外键关系。
	 */
	private final TableMetadataService tableMetadataService;

	/**
	 * 批处理策略，用于将大量文档分批写入向量数据库，以控制 API 调用频率和内存占用。
	 */
	private final BatchingStrategy batchingStrategy;

	/**
	 * 动态过滤条件构造服务，用于根据 Agent ID 和向量类型构建向量检索过滤表达式。
	 */
	private final DynamicFilterService dynamicFilterService;

	/**
	 * DataAgent 系统配置属性，包含向量存储配置、并行度设置等参数。
	 */
	private final DataAgentProperties dataAgentProperties;

	/**
	 * 向量存储服务，用于将表和列的文档写入向量数据库以供后续检索。
	 */
	private final AgentVectorStoreService agentVectorStoreService;

	@Override
	public void buildSchemaFromDocuments(String agentId, List<Document> currentColumnDocuments,
			List<Document> tableDocuments, SchemaDTO schemaDTO) {
		// 创建可变列表副本，避免不可变集合异常
		List<Document> mutableColumnDocuments = new ArrayList<>(currentColumnDocuments);
		List<Document> mutableTableDocuments = new ArrayList<>(tableDocuments);

		// 从 tableDocuments 中提取 datasourceId
		Integer datasourceId = mutableTableDocuments.stream()
			.map(doc -> doc.getMetadata().get(Constant.DATASOURCE_ID))
			.filter(Objects::nonNull)
			.map(Object::toString)
			.map(Integer::valueOf)
			.findFirst()
			.orElse(null);

		// 如果外键关系是"订单表.订单ID=订单详情表.订单ID"，那么 relatedNamesFromForeignKeys
		// 将包含"订单表.订单ID"和"订单详情表.订单ID"
		Set<String> relatedNamesFromForeignKeys = extractRelatedNamesFromForeignKeys(mutableTableDocuments);

		// 通过外键加载缺失的表和列文档，确保 Schema 完整性
		List<String> missingTables = getMissingTableNamesWithForeignKeySet(mutableTableDocuments,
				relatedNamesFromForeignKeys);
		if (!missingTables.isEmpty() && datasourceId != null) {
			loadMissingTableDocuments(datasourceId, mutableTableDocuments, missingTables);
			loadMissingColDocForMissingTables(datasourceId, mutableColumnDocuments, missingTables);
		}

		// Build table list
		List<TableDTO> tableList = buildTableListFromDocuments(mutableTableDocuments);
		// Attach columns to corresponding tables
		attachColumnsToTables(mutableColumnDocuments, tableList);

		// Finally assemble SchemaDTO
		schemaDTO.setTable(tableList);

		// 提取并设置外键关系
		Set<String> foreignKeys = tableDocuments.stream()
			.map(doc -> (String) doc.getMetadata().getOrDefault("foreignKey", ""))
			.flatMap(fk -> Arrays.stream(fk.split("、")))
			.filter(StringUtils::isNotBlank)
			.collect(Collectors.toSet());
		schemaDTO.setForeignKeys(new ArrayList<>(foreignKeys));
	}

	@Override
	public Boolean schema(Integer datasourceId, SchemaInitRequest schemaInitRequest) throws Exception {
		log.info("Starting schema initialization for datasource: {}", datasourceId);
		DbConfigBO config = schemaInitRequest.getDbConfig();
		DbQueryParameter dqp = DbQueryParameter.from(config)
			.setSchema(config.getSchema())
			.setTables(schemaInitRequest.getTables());

		try {
			// 根据当前 DbConfig 获取对应的数据库访问器（MySQL/PostgreSQL 等）
			Accessor dbAccessor = accessorFactory.getAccessorByDbConfig(config);

			// 清理该数据源下已有的旧 Schema 数据，防止脏数据残留
			log.info("Clearing existing schema data for datasource: {}", datasourceId);
			clearSchemaDataForDatasource(datasourceId);
			log.debug("Successfully cleared existing schema data for datasource: {}", datasourceId);

			// 提取外键关系信息
			log.debug("Fetching foreign keys for datasource: {}", datasourceId);
			List<ForeignKeyInfoBO> foreignKeys = dbAccessor.showForeignKeys(config, dqp);
			log.info("Found {} foreign keys for datasource: {}", foreignKeys.size(), datasourceId);

			// 构建外键映射表，便于后续快速查找
			Map<String, List<String>> foreignKeyMap = buildForeignKeyMap(foreignKeys);
			log.debug("Built foreign key map with {} entries for datasource: {}", foreignKeyMap.size(), datasourceId);

			// 获取数据库中所有表的基本信息
			log.debug("Fetching tables for datasource: {}", datasourceId);
			List<TableInfoBO> tables = dbAccessor.fetchTables(config, dqp);
			log.info("Found {} tables for datasource: {}", tables.size(), datasourceId);

			// 根据表数量选择处理策略：大量表使用并行，小量表使用批量处理
			if (tables.size() > 5) {
				// 对于大量表，使用并行处理以提升性能
				log.info("Processing {} tables in parallel mode for datasource: {}", tables.size(), datasourceId);
				processTablesInParallel(tables, config, foreignKeyMap);
			}
			else {
				// 对于少量表，使用批量处理减少线程开销
				log.info("Processing {} tables in batch mode for datasource: {}", tables.size(), datasourceId);
				tableMetadataService.batchEnrichTableMetadata(tables, config, foreignKeyMap);
			}

			log.info("Successfully processed all tables for datasource: {}", datasourceId);

			// 将处理后的表结构转换为文档对象
			// 转换列文档
			List<Document> columnDocs = convertColumnsToDocuments(datasourceId, tables);
			// 转换表文档
			List<Document> tableDocs = convertTablesToDocuments(datasourceId, tables);

			// 存储文档到向量数据库
			log.info("Storing {} columns and {} tables for datasource: {}",
					columnDocs.size(), tableDocs.size(), datasourceId);
			storeSchemaDocuments(datasourceId, columnDocs, tableDocs);
			log.info("Successfully stored all documents for datasource: {}", datasourceId);
			return true;
		}
		catch (Exception e) {
			log.error("Failed to process schema for datasource: {}", datasourceId, e);
			return false;
		}
	}

	/**
	 * 并行处理表元数据，提高大量表时的处理性能。
	 * <p>
	 * 根据 CPU 核心数确定并行度，将表分批后使用 CompletableFuture 异步处理。
	 *
	 * @param tables       表信息列表
	 * @param config       数据库配置
	 * @param foreignKeyMap 外键映射关系
	 * @throws Exception 处理失败时抛出异常
	 */
	private void processTablesInParallel(List<TableInfoBO> tables, DbConfigBO config,
			Map<String, List<String>> foreignKeyMap) throws Exception {

		// 根据 CPU 核心数确定并行度，但不超过表的数量
		int parallelism = Math.min(Runtime.getRuntime().availableProcessors() * 2, tables.size());
		// 计算每个批次的大小
		int batchSize = (int) Math.ceil((double) tables.size() / parallelism);

		log.info("Processing {} tables in parallel with parallelism: {}, batch size: {}",
				tables.size(), parallelism, batchSize);
		// 将表列表分成多个批次
		List<List<TableInfoBO>> tableBatches = partitionList(tables, batchSize);

		// 使用 CompletableFuture 进行更精细的并行控制，使用专用线程池
		List<CompletableFuture<Void>> futures = tableBatches.stream().map(batch -> CompletableFuture.runAsync(() -> {
			try {
				log.debug("Processing batch of {} tables", batch.size());

				// 批量处理当前批次的表（获取列信息、样本数据、外键等）
				tableMetadataService.batchEnrichTableMetadata(batch, config, foreignKeyMap);
				log.debug("Successfully processed batch of {} tables", batch.size());
			}
			catch (Exception e) {
				log.error("Failed to process batch of tables", e);
				throw new CompletionException(e);
			}
		}, dbOperationExecutor)).toList();

		// 等待所有并行任务完成，并统一处理异常
		try {
			CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
			log.info("All parallel batches completed successfully");
		}
		catch (CompletionException e) {
			log.error("Parallel processing failed", e);
			throw new Exception(e.getCause());
		}
	}

	/**
	 * 将列表按指定大小分批。
	 *
	 * @param list     原始列表
	 * @param batchSize 每批次大小
	 * @param <T>      列表元素类型
	 * @return 分批后的子列表集合
	 */
	private <T> List<List<T>> partitionList(List<T> list, int batchSize) {
		List<List<T>> partitions = new ArrayList<>();
		for (int i = 0; i < list.size(); i += batchSize) {
			partitions.add(list.subList(i, Math.min(i + batchSize, list.size())));
		}
		return partitions;
	}

	/**
	 * 将表和列文档批量存储到向量数据库。
	 * <p>
	 * 使用配置的批处理策略进行分批写入，避免一次性写入过多导致限流。
	 *
	 * @param datasourceId 数据源 ID
	 * @param columns      列文档列表
	 * @param tables       表文档列表
	 */
	protected void storeSchemaDocuments(Integer datasourceId, List<Document> columns, List<Document> tables) {
		// 串行去批写入，并行流的时候有 API 限速了
		List<List<Document>> columnBatches = batchingStrategy.batch(columns);
		for (List<Document> batch : columnBatches) {
			agentVectorStoreService.addDocuments(datasourceId.toString(), batch);
		}
		List<List<Document>> tableBatches = batchingStrategy.batch(tables);
		for (List<Document> batch : tableBatches) {
			agentVectorStoreService.addDocuments(datasourceId.toString(), batch);
		}

	}

	/**
	 * 构建外键映射表。
	 * <p>
	 * 将外键信息转换为以表名为 key、外键关系字符串为 value 的映射，
	 * 外键格式为 "表名.列名=引用表名.引用列名"。
	 *
	 * @param foreignKeys 外键信息列表
	 * @return 外键映射表
	 */
	protected Map<String, List<String>> buildForeignKeyMap(List<ForeignKeyInfoBO> foreignKeys) {
		Map<String, List<String>> map = new HashMap<>();
		for (ForeignKeyInfoBO fk : foreignKeys) {
			// 构建外键关系字符串，如 "orders.order_id=order_details.order_id"
			String key = fk.getTable() + "." + fk.getColumn() + "=" + fk.getReferencedTable() + "."
					+ fk.getReferencedColumn();

			// 正向和反向都建立映射，便于后续通过任意表名查找相关外键
			map.computeIfAbsent(fk.getTable(), k -> new ArrayList<>()).add(key);
			map.computeIfAbsent(fk.getReferencedTable(), k -> new ArrayList<>()).add(key);
		}
		return map;
	}

	/**
	 * 清除指定数据源下的旧 Schema 数据。
	 * <p>
	 * 删除该数据源下所有已存储的列和表文档，为重新初始化做准备。
	 *
	 * @param datasourceId 数据源唯一标识
	 * @throws Exception 删除过程中发生异常
	 */
	protected void clearSchemaDataForDatasource(Integer datasourceId) throws Exception {
		// 构建列类型的元数据过滤条件
		Map<String, Object> metadata = new HashMap<>();
		metadata.put(Constant.DATASOURCE_ID, datasourceId.toString());
		metadata.put(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.COLUMN);

		// 删除列文档
		agentVectorStoreService.deleteDocumentsByMetadata(metadata);

		// 切换为表类型并删除表文档
		metadata.put(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE);
		agentVectorStoreService.deleteDocumentsByMetadata(metadata);
	}

	@Override
	public List<Document> getTableDocumentsByDatasource(Integer datasourceId, String query) {
		Assert.notNull(datasourceId, "datasourceId cannot be null");
		// 获取表检索的配置参数
		int tableTopK = dataAgentProperties.getVectorStore().getTableTopkLimit();
		double tableThreshold = dataAgentProperties.getVectorStore().getTableSimilarityThreshold();

		// 构建过滤表达式：按数据源 ID 和向量类型过滤
		FilterExpressionBuilder b = new FilterExpressionBuilder();
		List<Filter.Expression> conditions = new ArrayList<>();

		conditions.add(b.eq(Constant.DATASOURCE_ID, datasourceId.toString()).build());
		conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE).build());

		Filter.Expression filterExpression = DynamicFilterService.combineWithAnd(conditions);

		// 执行向量检索
		SearchRequest searchRequest = SearchRequest.builder()
			.query(query)
			.topK(tableTopK)
			.similarityThreshold(tableThreshold)
			.filterExpression(filterExpression)
			.build();

		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression, tableTopK);
	}

	/**
	 * 获取通过外键关联但在当前文档列表中缺失的表名。
	 *
	 * @param tableDocuments   当前已加载的表文档列表
	 * @param foreignKeySet    外键涉及的表.列名称集合
	 * @return 缺失的表名列表
	 */
	private List<String> getMissingTableNamesWithForeignKeySet(List<Document> tableDocuments,
			Set<String> foreignKeySet) {
		// 提取已有文档中的表名集合
		Set<String> uniqueTableNames = tableDocuments.stream()
			.map(doc -> (String) doc.getMetadata().get("name"))
			.collect(Collectors.toSet());

		// 遍历外键集合，找出不在已有文档中的表
		Set<String> missingTables = new HashSet<>();
		for (String key : foreignKeySet) {
			String[] parts = key.split("\\.");
			if (parts.length == 2) {
				String tableName = parts[0];
				if (!uniqueTableNames.contains(tableName)) {
					missingTables.add(tableName);
				}
			}
		}
		return new ArrayList<>(missingTables);
	}

	/**
	 * 加载缺失的表文档。
	 * <p>
	 * 通过外键关联发现的缺失表，从数据库中检索并添加到文档列表中。
	 *
	 * @param datasourceId    数据源 ID
	 * @param tableDocuments  当前表文档列表（会被修改）
	 * @param missingTableNames 缺失的表名列表
	 */
	private void loadMissingTableDocuments(Integer datasourceId, List<Document> tableDocuments,
			List<String> missingTableNames) {
		// 从向量存储中检索缺失的表文档
		List<Document> foundTableDocs = this.getTableDocuments(datasourceId, missingTableNames);
		if (foundTableDocs.size() > missingTableNames.size())
			log.error("When we search missing tables:{},  more than expected tables for datasource: {}",
					missingTableNames, datasourceId);

		// 将检索到的文档按去重规则添加到现有列表
		if (!foundTableDocs.isEmpty()) {
			addUniqueDocuments(tableDocuments, foundTableDocs, DocumentMetadataConstant.TABLE, missingTableNames);
		}
	}

	/**
	 * 加载缺失表的列文档。
	 *
	 * @param datasourceId     数据源 ID
	 * @param curColDocs       当前列文档列表（会被修改）
	 * @param missingTableNames 缺失的表名列表
	 */
	private void loadMissingColDocForMissingTables(Integer datasourceId, List<Document> curColDocs,
			List<String> missingTableNames) {
		// 检索缺失表下的所有列文档
		List<Document> foundColumnDocs = this.getColumnDocumentsByTableName(datasourceId, missingTableNames);
		if (!foundColumnDocs.isEmpty()) {
			// 使用公共方法添加去重后的文档
			addUniqueDocuments(curColDocs, foundColumnDocs, DocumentMetadataConstant.COLUMN, missingTableNames);
		}
	}

	/**
	 * 添加去重后的文档到现有文档列表中。
	 * <p>
	 * 通过 Document 的 ID 进行去重，避免重复添加相同文档。
	 *
	 * @param existingDocs 现有文档列表
	 * @param newDocs      待添加的新文档列表
	 * @param docType      文档类型（用于日志输出，如 "TABLE" 或 "COLUMN"）
	 * @param context      上下文信息（用于日志输出）
	 */
	private void addUniqueDocuments(List<Document> existingDocs, List<Document> newDocs, String docType,
			Object context) {
		// 通过 Document 的 ID 来去重
		Set<String> existingDocIds = existingDocs.stream().map(Document::getId).collect(Collectors.toSet());

		// 只添加 ID 不存在的新文档
		List<Document> uniqueNewDocs = newDocs.stream().filter(doc -> !existingDocIds.contains(doc.getId())).toList();

		if (!uniqueNewDocs.isEmpty()) {
			existingDocs.addAll(uniqueNewDocs);
			log.debug("Added {} {} documents for context: {}", uniqueNewDocs.size(), docType, context);
		}
		else {
			log.debug("No new {} documents to add for context: {}", docType, context);
		}
	}

	/**
	 * 从 Document 列表构建 TableDTO 列表。
	 * <p>
	 * 从每个表文档的元数据中提取表名、描述和主键信息，组装为 TableDTO 对象。
	 *
	 * @param documents 表文档列表
	 * @return TableDTO 列表
	 */
	protected List<TableDTO> buildTableListFromDocuments(List<Document> documents) {
		List<TableDTO> tableList = new ArrayList<>();
		for (Document doc : documents) {
			Map<String, Object> meta = doc.getMetadata();
			TableDTO dto = new TableDTO();
			// 设置表名
			dto.setName((String) meta.get("name"));
			// 设置表描述
			dto.setDescription((String) meta.get("description"));
			// 处理主键信息（可能为 List 或 String 两种格式）
			if (meta.containsKey("primaryKey")) {
				Object primaryKeyObj = meta.get("primaryKey");
				if (primaryKeyObj instanceof List) {
					@SuppressWarnings("unchecked")
					List<String> primaryKeys = (List<String>) primaryKeyObj;
					dto.setPrimaryKeys(primaryKeys);
				}
				else if (primaryKeyObj instanceof String) {
					String primaryKey = (String) primaryKeyObj;
					if (StringUtils.isNotBlank(primaryKey)) {
						dto.setPrimaryKeys(List.of(primaryKey));
					}
				}
			}
			tableList.add(dto);
		}
		return tableList;
	}

	/**
	 * 从外键关系中提取相关的表名和列名。
	 * <p>
	 * 解析外键字符串（如 "订单表.订单ID=订单详情表.订单ID"），
	 * 提取所有参与外键关联的 "表名.列名" 组合。
	 *
	 * @param tableDocuments 表文档列表
	 * @return "tableName.columnName" 格式的相关名称集合
	 */
	protected Set<String> extractRelatedNamesFromForeignKeys(List<Document> tableDocuments) {
		Set<String> result = new HashSet<>();

		for (Document doc : tableDocuments) {
			String foreignKeyStr = (String) doc.getMetadata().getOrDefault("foreignKey", "");
			if (StringUtils.isNotBlank(foreignKeyStr)) {
				// 外键格式："表1.列1=表2.列2"，按顿号分隔可能有多组
				Arrays.stream(foreignKeyStr.split("、")).forEach(pair -> {
					String[] parts = pair.split("=");
					if (parts.length == 2) {
						result.add(parts[0].trim());
						result.add(parts[1].trim());
					}
				});
			}
		}

		return result;
	}

	/**
	 * 将列文档关联到对应的表中。
	 * <p>
	 * 根据列文档中的 tableName 字段，将列信息添加到对应 TableDTO 的 column 列表中。
	 * 同时解析样本数据并设置到 ColumnDTO 中。
	 *
	 * @param columns     列文档列表
	 * @param tableList   表 DTO 列表
	 */
	private void attachColumnsToTables(List<Document> columns, List<TableDTO> tableList) {
		if (CollectionUtils.isEmpty(columns)) {
			return;
		}

		for (Document columnDoc : columns) {
			Map<String, Object> meta = columnDoc.getMetadata();
			ColumnDTO columnDTO = new ColumnDTO();
			// 设置列名
			columnDTO.setName((String) meta.get("name"));
			// 设置列描述
			columnDTO.setDescription((String) meta.get("description"));
			// 设置数据类型
			columnDTO.setType((String) meta.get("type"));

			// 解析样本数据（JSON 数组字符串格式）
			String samplesStr = (String) meta.get("samples");
			if (StringUtils.isNotBlank(samplesStr)) {
				try {
					List<String> samples = JsonUtil.getObjectMapper()
						.readValue(samplesStr, new TypeReference<List<String>>() {
						});
					columnDTO.setData(samples);
				}
				catch (Exception e) {
					log.error("Failed to parse samples: {}", samplesStr, e);
				}
			}

			// 将列关联到对应的表（通过 tableName 匹配）
			String tableName = (String) meta.get("tableName");
			tableList.stream()
				.filter(t -> t.getName().equals(tableName))
				.findFirst()
				.ifPresent(dto -> dto.getColumn().add(columnDTO));
		}
	}

	/**
	 * 从数据库连接 URL 中提取数据库名称。
	 * <p>
	 * 支持两种数据库方言：
	 * <ul>
	 *   <li>MySQL：从 JDBC URL 中通过正则表达式解析数据库名</li>
	 *   <li>PostgreSQL：直接使用配置中的 schema 名称</li>
	 * </ul>
	 *
	 * @param schemaDTO SchemaDTO 对象，提取到的数据库名将设置到此对象中
	 * @param dbConfig  数据库配置信息，包含 URL 或 schema
	 */
	@Override
	public void extractDatabaseName(SchemaDTO schemaDTO, DbConfigBO dbConfig) {
		// 正则匹配 MySQL JDBC URL 中的数据库名
		String pattern = ":\\d+/([^/?&]+)";
		if (BizDataSourceTypeEnum.isMysqlDialect(dbConfig.getDialectType())) {
			Pattern regex = Pattern.compile(pattern);
			Matcher matcher = regex.matcher(dbConfig.getUrl());
			if (matcher.find()) {
				schemaDTO.setName(matcher.group(1));
			}
		}
		else if (BizDataSourceTypeEnum.isPgDialect(dbConfig.getDialectType())) {
			// PostgreSQL 使用 schema 名称作为数据库名
			schemaDTO.setName(dbConfig.getSchema());
		}
	}

	@Override
	public List<Document> getTableDocuments(Integer datasourceId, List<String> tableNames) {
		Assert.notNull(datasourceId, "DatasourceId cannot be null.");
		if (tableNames.isEmpty())
			return Collections.emptyList();
		// 通过元数据过滤查找目标表
		Filter.Expression filterExpression = DynamicFilterService.buildFilterExpressionForSearchTables(datasourceId,
				tableNames);
		if (filterExpression == null) {
			log.error("FilterExpression is null.This should not happen when tableNames is not Empty, ");
			return Collections.emptyList();
		}
		// TopK = 表数量 + 5（预留余量）
		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression, tableNames.size() + 5);
	}

	@Override
	public List<Document> getColumnDocumentsByTableName(Integer datasourceId, List<String> tableNames) {
		Assert.notNull(datasourceId, "DatasourceId cannot be null.");
		if (tableNames.isEmpty()) {
			log.warn("TableNames is empty.We need talbeNames to search their columns");
			return Collections.emptyList();
		}
		// 构建列检索过滤条件
		Filter.Expression filterExpression = dynamicFilterService.buildFilterExpressionForSearchColumns(datasourceId,
				tableNames);
		if (filterExpression == null) {
			log.error("FilterExpression is null.This should not happen when tableNames is not Empty, ");
			return Collections.emptyList();
		}
		// TopK = 表数量 × 每表最大预估列数，确保能覆盖所有列
		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression,
				tableNames.size() * dataAgentProperties.getMaxColumnsPerTable());
	}

}

		// Build table list
		List<TableDTO> tableList = buildTableListFromDocuments(mutableTableDocuments);
		// Attach columns to corresponding tables
		attachColumnsToTables(mutableColumnDocuments, tableList);

		// Finally assemble SchemaDTO
		schemaDTO.setTable(tableList);

		Set<String> foreignKeys = tableDocuments.stream()
			.map(doc -> (String) doc.getMetadata().getOrDefault("foreignKey", ""))
			.flatMap(fk -> Arrays.stream(fk.split("、")))
			.filter(StringUtils::isNotBlank)
			.collect(Collectors.toSet());
		schemaDTO.setForeignKeys(new ArrayList<>(foreignKeys));
	}

	@Override
	public Boolean schema(Integer datasourceId, SchemaInitRequest schemaInitRequest) throws Exception {
		log.info("Starting schema initialization for datasource: {}", datasourceId);
		DbConfigBO config = schemaInitRequest.getDbConfig();
		DbQueryParameter dqp = DbQueryParameter.from(config)
			.setSchema(config.getSchema())
			.setTables(schemaInitRequest.getTables());

		try {
			// 根据当前DbConfig获取Accessor
			Accessor dbAccessor = accessorFactory.getAccessorByDbConfig(config);

			// 清理旧数据
			log.info("Clearing existing schema data for datasource: {}", datasourceId);
			clearSchemaDataForDatasource(datasourceId);
			log.debug("Successfully cleared existing schema data for datasource: {}", datasourceId);

			// 处理外键
			log.debug("Fetching foreign keys for datasource: {}", datasourceId);
			List<ForeignKeyInfoBO> foreignKeys = dbAccessor.showForeignKeys(config, dqp);
			log.info("Found {} foreign keys for datasource: {}", foreignKeys.size(), datasourceId);

			Map<String, List<String>> foreignKeyMap = buildForeignKeyMap(foreignKeys);
			log.debug("Built foreign key map with {} entries for datasource: {}", foreignKeyMap.size(), datasourceId);

			// 处理表和列
			log.debug("Fetching tables for datasource: {}", datasourceId);
			List<TableInfoBO> tables = dbAccessor.fetchTables(config, dqp);
			log.info("Found  tables for datasource: {}", tables.size(), datasourceId);

			if (tables.size() > 5) {
				// 对于大量表，使用并行处理
				log.info("Processing {} tables in parallel mode for datasource: {}", tables.size(), datasourceId);
				processTablesInParallel(tables, config, foreignKeyMap);
			}
			else {
				// 对于少量表，使用批量处理
				log.info("Processing {} tables in batch mode for datasource: {}", tables.size(), datasourceId);
				tableMetadataService.batchEnrichTableMetadata(tables, config, foreignKeyMap);
			}

			log.info("Successfully processed all tables for datasource: {}", datasourceId);

			// 转换为文档
			List<Document> columnDocs = convertColumnsToDocuments(datasourceId, tables);
			List<Document> tableDocs = convertTablesToDocuments(datasourceId, tables);

			// 存储文档
			log.info("Storing  columns and {} tables for datasource: {}", columnDocs.size(), tableDocs.size(),
					datasourceId);
			storeSchemaDocuments(datasourceId, columnDocs, tableDocs);
			log.info("Successfully stored all documents for datasource: {}", datasourceId);
			return true;
		}
		catch (Exception e) {
			log.error("Failed to process schema for datasource: {}", datasourceId, e);
			return false;
		}
	}

	/**
	 * 并行处理表元数据，提高大量表时的处理性能
	 * @param tables 表列表
	 * @param config 数据库配置
	 * @param foreignKeyMap 外键映射
	 * @throws Exception 处理失败时抛出异常
	 */
	private void processTablesInParallel(List<TableInfoBO> tables, DbConfigBO config,
			Map<String, List<String>> foreignKeyMap) throws Exception {

		// 根据CPU核心数确定并行度，但不超过表的数量
		int parallelism = Math.min(Runtime.getRuntime().availableProcessors() * 2, tables.size());
		int batchSize = (int) Math.ceil((double) tables.size() / parallelism);

		log.info("Processing {} tables in parallel with parallelism: {}, batch size: {}", tables.size(), parallelism,
				batchSize);
		// 将表分成多个批次
		List<List<TableInfoBO>> tableBatches = partitionList(tables, batchSize);

		// 使用CompletableFuture进行更精细的并行控制，使用专用线程池
		List<CompletableFuture<Void>> futures = tableBatches.stream().map(batch -> CompletableFuture.runAsync(() -> {
			try {
				log.debug("Processing batch of {} tables", batch.size());

				// 批量处理当前批次的表
				tableMetadataService.batchEnrichTableMetadata(batch, config, foreignKeyMap);
				log.debug("Successfully processed batch of {} tables", batch.size());
			}
			catch (Exception e) {
				log.error("Failed to process batch of tables", e);
				throw new CompletionException(e);
			}
		}, dbOperationExecutor)).toList();

		// 等待所有任务完成，并处理异常
		try {
			CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
			log.info("All parallel batches completed successfully");
		}
		catch (CompletionException e) {
			log.error("Parallel processing failed", e);
			throw new Exception(e.getCause());
		}
	}

	/**
	 * 将列表分成指定大小的子列表
	 * @param list 原始列表
	 * @param batchSize 批次大小
	 * @param <T> 列表元素类型
	 * @return 分批后的列表
	 */
	private <T> List<List<T>> partitionList(List<T> list, int batchSize) {
		List<List<T>> partitions = new ArrayList<>();
		for (int i = 0; i < list.size(); i += batchSize) {
			partitions.add(list.subList(i, Math.min(i + batchSize, list.size())));
		}
		return partitions;
	}

	protected void storeSchemaDocuments(Integer datasourceId, List<Document> columns, List<Document> tables) {
		// 串行去批写入，并行流的时候有API限速了
		List<List<Document>> columnBatches = batchingStrategy.batch(columns);
		for (List<Document> batch : columnBatches) {
			agentVectorStoreService.addDocuments(datasourceId.toString(), batch);
		}
		List<List<Document>> tableBatches = batchingStrategy.batch(tables);
		for (List<Document> batch : tableBatches) {
			agentVectorStoreService.addDocuments(datasourceId.toString(), batch);
		}

	}

	protected Map<String, List<String>> buildForeignKeyMap(List<ForeignKeyInfoBO> foreignKeys) {
		Map<String, List<String>> map = new HashMap<>();
		for (ForeignKeyInfoBO fk : foreignKeys) {
			String key = fk.getTable() + "." + fk.getColumn() + "=" + fk.getReferencedTable() + "."
					+ fk.getReferencedColumn();

			map.computeIfAbsent(fk.getTable(), k -> new ArrayList<>()).add(key);
			map.computeIfAbsent(fk.getReferencedTable(), k -> new ArrayList<>()).add(key);
		}
		return map;
	}

	protected void clearSchemaDataForDatasource(Integer datasourceId) throws Exception {
		// 检查是否有文档需要删除
		Map<String, Object> metadata = new HashMap<>();
		metadata.put(Constant.DATASOURCE_ID, datasourceId.toString());
		metadata.put(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.COLUMN);

		agentVectorStoreService.deleteDocumentsByMetadata(metadata);

		metadata.put(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE);
		agentVectorStoreService.deleteDocumentsByMetadata(metadata);
	}

	@Override
	public List<Document> getTableDocumentsByDatasource(Integer datasourceId, String query) {
		Assert.notNull(datasourceId, "datasourceId cannot be null");
		int tableTopK = dataAgentProperties.getVectorStore().getTableTopkLimit();
		double tableThreshold = dataAgentProperties.getVectorStore().getTableSimilarityThreshold();

		// 构建过滤表达式
		FilterExpressionBuilder b = new FilterExpressionBuilder();
		List<Filter.Expression> conditions = new ArrayList<>();

		conditions.add(b.eq(Constant.DATASOURCE_ID, datasourceId.toString()).build());
		conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE).build());

		Filter.Expression filterExpression = DynamicFilterService.combineWithAnd(conditions);

		// 执行向量检索
		SearchRequest searchRequest = SearchRequest.builder()
			.query(query)
			.topK(tableTopK)
			.similarityThreshold(tableThreshold)
			.filterExpression(filterExpression)
			.build();

		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression, tableTopK);
	}

	private List<String> getMissingTableNamesWithForeignKeySet(List<Document> tableDocuments,
			Set<String> foreignKeySet) {
		Set<String> uniqueTableNames = tableDocuments.stream()
			.map(doc -> (String) doc.getMetadata().get("name"))
			.collect(Collectors.toSet());

		Set<String> missingTables = new HashSet<>();
		for (String key : foreignKeySet) {
			String[] parts = key.split("\\.");
			if (parts.length == 2) {
				String tableName = parts[0];
				if (!uniqueTableNames.contains(tableName)) {
					missingTables.add(tableName);
				}
			}
		}
		return new ArrayList<>(missingTables);
	}

	private void loadMissingTableDocuments(Integer datasourceId, List<Document> tableDocuments,
			List<String> missingTableNames) {
		// 加载缺失的表文档
		List<Document> foundTableDocs = this.getTableDocuments(datasourceId, missingTableNames);
		if (foundTableDocs.size() > missingTableNames.size())
			log.error("When we search missing tables:{},  more than expected tables for datasource: {}",
					missingTableNames, datasourceId);

		if (!foundTableDocs.isEmpty()) {
			// 使用公共方法添加去重后的文档
			addUniqueDocuments(tableDocuments, foundTableDocs, DocumentMetadataConstant.TABLE, missingTableNames);
		}
	}

	private void loadMissingColDocForMissingTables(Integer datasourceId, List<Document> curColDocs,
			List<String> missingTableNames) {
		// 加载缺失的列文档
		List<Document> foundColumnDocs = this.getColumnDocumentsByTableName(datasourceId, missingTableNames);
		if (!foundColumnDocs.isEmpty()) {
			// 使用公共方法添加去重后的文档
			addUniqueDocuments(curColDocs, foundColumnDocs, DocumentMetadataConstant.COLUMN, missingTableNames);
		}
	}

	/**
	 * 添加去重后的文档到现有文档列表中
	 * @param existingDocs 现有文档列表
	 * @param newDocs 待添加的新文档列表
	 * @param docType 文档类型（用于日志输出）
	 * @param context 上下文信息（用于日志输出）
	 */
	private void addUniqueDocuments(List<Document> existingDocs, List<Document> newDocs, String docType,
			Object context) {
		// 通过Document的id来去重
		Set<String> existingDocIds = existingDocs.stream().map(Document::getId).collect(Collectors.toSet());

		// 只添加ID不存在的文档
		List<Document> uniqueNewDocs = newDocs.stream().filter(doc -> !existingDocIds.contains(doc.getId())).toList();

		if (!uniqueNewDocs.isEmpty()) {
			existingDocs.addAll(uniqueNewDocs);
			log.debug("Added {} {} documents for context: {}", uniqueNewDocs.size(), docType, context);
		}
		else {
			log.debug("No new {} documents to add for context: {}", docType, context);
		}
	}

	/**
	 * Build table list from documents
	 * @param documents document list
	 * @return table list
	 */
	protected List<TableDTO> buildTableListFromDocuments(List<Document> documents) {
		List<TableDTO> tableList = new ArrayList<>();
		for (Document doc : documents) {
			Map<String, Object> meta = doc.getMetadata();
			TableDTO dto = new TableDTO();
			dto.setName((String) meta.get("name"));
			dto.setDescription((String) meta.get("description"));
			if (meta.containsKey("primaryKey")) {
				Object primaryKeyObj = meta.get("primaryKey");
				if (primaryKeyObj instanceof List) {
					@SuppressWarnings("unchecked")
					List<String> primaryKeys = (List<String>) primaryKeyObj;
					dto.setPrimaryKeys(primaryKeys);
				}
				else if (primaryKeyObj instanceof String) {
					String primaryKey = (String) primaryKeyObj;
					if (StringUtils.isNotBlank(primaryKey)) {
						dto.setPrimaryKeys(List.of(primaryKey));
					}
				}
			}
			tableList.add(dto);
		}
		return tableList;
	}

	/**
	 * Extract related table and column names from foreign key relationships
	 * @param tableDocuments table document list
	 * @return set of related names in format "tableName.columnName"
	 */
	protected Set<String> extractRelatedNamesFromForeignKeys(List<Document> tableDocuments) {
		Set<String> result = new HashSet<>();

		for (Document doc : tableDocuments) {
			String foreignKeyStr = (String) doc.getMetadata().getOrDefault("foreignKey", "");
			if (StringUtils.isNotBlank(foreignKeyStr)) {
				Arrays.stream(foreignKeyStr.split("、")).forEach(pair -> {
					String[] parts = pair.split("=");
					if (parts.length == 2) {
						result.add(parts[0].trim());
						result.add(parts[1].trim());
					}
				});
			}
		}

		return result;
	}

	/**
	 * Attach column documents to corresponding tables
	 */
	private void attachColumnsToTables(List<Document> columns, List<TableDTO> tableList) {
		if (CollectionUtils.isEmpty(columns)) {
			return;
		}

		for (Document columnDoc : columns) {
			Map<String, Object> meta = columnDoc.getMetadata();
			ColumnDTO columnDTO = new ColumnDTO();
			columnDTO.setName((String) meta.get("name"));
			columnDTO.setDescription((String) meta.get("description"));
			columnDTO.setType((String) meta.get("type"));

			String samplesStr = (String) meta.get("samples");
			if (StringUtils.isNotBlank(samplesStr)) {
				try {
					List<String> samples = JsonUtil.getObjectMapper()
						.readValue(samplesStr, new TypeReference<List<String>>() {
						});
					columnDTO.setData(samples);
				}
				catch (Exception e) {
					log.error("Failed to parse samples: {}", samplesStr, e);
				}
			}

			String tableName = (String) meta.get("tableName");
			tableList.stream()
				.filter(t -> t.getName().equals(tableName))
				.findFirst()
				.ifPresent(dto -> dto.getColumn().add(columnDTO));
		}
	}

	/**
	 * Extract database name
	 * @param schemaDTO SchemaDTO
	 * @param dbConfig Database configuration
	 */
	@Override
	public void extractDatabaseName(SchemaDTO schemaDTO, DbConfigBO dbConfig) {
		String pattern = ":\\d+/([^/?&]+)";
		if (BizDataSourceTypeEnum.isMysqlDialect(dbConfig.getDialectType())) {
			Pattern regex = Pattern.compile(pattern);
			Matcher matcher = regex.matcher(dbConfig.getUrl());
			if (matcher.find()) {
				schemaDTO.setName(matcher.group(1));
			}
		}
		else if (BizDataSourceTypeEnum.isPgDialect(dbConfig.getDialectType())) {
			schemaDTO.setName(dbConfig.getSchema());
		}
	}

	@Override
	public List<Document> getTableDocuments(Integer datasourceId, List<String> tableNames) {
		Assert.notNull(datasourceId, "DatasourceId cannot be null.");
		if (tableNames.isEmpty())
			return Collections.emptyList();
		// 通过元数据过滤查找目标表
		Filter.Expression filterExpression = DynamicFilterService.buildFilterExpressionForSearchTables(datasourceId,
				tableNames);
		if (filterExpression == null) {
			log.error("FilterExpression is null.This should not happen when tableNames is not Empty, ");
			return Collections.emptyList();
		}
		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression, tableNames.size() + 5);
	}

	@Override
	public List<Document> getColumnDocumentsByTableName(Integer datasourceId, List<String> tableNames) {
		Assert.notNull(datasourceId, "DatasourceId cannot be null.");
		if (tableNames.isEmpty()) {
			log.warn("TableNames is empty.We need talbeNames to search their columns");
			return Collections.emptyList();
		}
		Filter.Expression filterExpression = dynamicFilterService.buildFilterExpressionForSearchColumns(datasourceId,
				tableNames);
		if (filterExpression == null) {
			log.error("FilterExpression is null.This should not happen when tableNames is not Empty, ");
			return Collections.emptyList();
		}
		// 通过元数据过滤查找目标表下的所有列
		// TopK=表数量×最大预估列数
		return agentVectorStoreService.getDocumentsOnlyByFilter(filterExpression,
				tableNames.size() * dataAgentProperties.getMaxColumnsPerTable());
	}

}
