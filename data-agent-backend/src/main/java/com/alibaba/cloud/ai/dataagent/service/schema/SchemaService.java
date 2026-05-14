/*
 * Copyright 2026 the original author or authors.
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

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.dto.datasource.SchemaInitRequest;
import com.alibaba.cloud.ai.dataagent.dto.schema.SchemaDTO;
import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 数据库Schema服务接口
 *
 * 模块职责：提供数据库Schema的初始化、文档检索和Schema构建等核心功能
 * 依赖关系：被SQL生成和查询增强流程调用
 * 实现思路：将数据库元信息转换为可供LLM使用的结构化文档
 */
public interface SchemaService {

	/**
	 * 初始化数据库Schema
	 *
	 * @param datasourceId 数据源唯一标识
	 * @param schemaInitRequest Schema初始化请求参数
	 * @return true如果初始化成功
	 * @throws Exception 初始化过程中发生异常
	 */
	Boolean schema(Integer datasourceId, SchemaInitRequest schemaInitRequest) throws Exception;

	/**
	 * 根据数据源ID获取表的文档列表
	 *
	 * @param datasourceId 数据源唯一标识
	 * @param query 查询文本（用于向量相似度匹配）
	 * @return 匹配的表文档列表
	 */
	List<Document> getTableDocumentsByDatasource(Integer datasourceId, String query);

	/**
	 * 从数据库连接URL中提取数据库名称
	 *
	 * @param schemaDTO SchemaDTO对象
	 * @param dbConfig 数据库配置信息
	 */
	void extractDatabaseName(SchemaDTO schemaDTO, DbConfigBO dbConfig);

	/**
	 * 从列文档和表文档构建SchemaDTO对象
	 *
	 * @param agentId Agent唯一标识
	 * @param columnDocumentList 列文档列表
	 * @param tableDocuments 表文档列表
	 * @param schemaDTO 待组装的SchemaDTO对象
	 */
	void buildSchemaFromDocuments(String agentId, List<Document> columnDocumentList, List<Document> tableDocuments,
			SchemaDTO schemaDTO);

	/**
	 * 根据数据源ID和表名列表获取表文档
	 *
	 * @param datasourceId 数据源唯一标识
	 * @param tableNames 需要检索的表名列表
	 * @return 匹配的表文档列表
	 */
	List<Document> getTableDocuments(Integer datasourceId, List<String> tableNames);

	/**
	 * 根据数据源ID和表名列表获取列文档
	 *
	 * @param datasourceId 数据源唯一标识
	 * @param tableNames 需要检索列信息的表名列表
	 * @return 匹配的列文档列表
	 */
	List<Document> getColumnDocumentsByTableName(Integer datasourceId, List<String> tableNames);

}