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
package com.alibaba.cloud.ai.dataagent.service.nl2sql;

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.dto.prompt.SemanticConsistencyDTO;
import com.alibaba.cloud.ai.dataagent.dto.prompt.SqlGenerationDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.SchemaDTO;
import com.alibaba.cloud.ai.dataagent.prompt.PromptHelper;
import com.alibaba.cloud.ai.dataagent.service.llm.LlmService;
import com.alibaba.cloud.ai.dataagent.util.*;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.alibaba.cloud.ai.dataagent.prompt.PromptHelper.buildMixMacSqlDbPrompt;
import static com.alibaba.cloud.ai.dataagent.prompt.PromptHelper.buildMixSelectorPrompt;

/**
 * 自然语言转 SQL 服务实现类（NL2SQL Service Implementation）。
 * <p>
 * 实现了 {@link Nl2SqlService} 接口，提供了完整的 Text-to-SQL 能力，
 * 包括：SQL 生成、SQL 错误修复、语义一致性校验、表的粒度筛选（Fine Selection）。
 * <p>
 * 核心工作流程：
 * <ol>
 *   <li>接收用户自然语言查询和 Schema 信息</li>
 *   <li>通过 {@link PromptHelper} 构建对应的 LLM 提示词</li>
 *   <li>调用 {@link LlmService} 发起 LLM 请求</li>
 *   <li>对 LLM 响应进行解析和后处理</li>
 * </ol>
 * <p>
 * 在项目中的位置：位于 service/nl2sql 层，是整个查询链路中 Text-to-SQL 转换的核心实现。
 *
 * @author vlsmb
 */
@Slf4j
@Service
@AllArgsConstructor
public class Nl2SqlServiceImpl implements Nl2SqlService {

	/**
	 * LLM 服务实例，用于发起大语言模型调用。
	 * 通过该服务将构建好的提示词发送给 LLM 获取响应。
	 */
	public final LlmService llmService;

	/**
	 * JSON 解析工具，用于解析 LLM 返回的 JSON 格式响应。
	 */
	private final JsonParseUtil jsonParseUtil;

	/**
	 * 执行语义一致性校验。
	 * <p>
	 * 将 SQL 生成结果重新发送给 LLM，让模型判断生成的 SQL 是否与用户原始查询语义一致。
	 * 这是一种有效的 SQL 质量验证手段。
	 *
	 * @param semanticConsistencyDTO 语义一致性校验请求参数，包含待校验的 SQL 和用户原始查询
	 * @return 包含校验结果的聊天响应 Flux 流
	 */
	@Override
	public Flux<ChatResponse> performSemanticConsistency(SemanticConsistencyDTO semanticConsistencyDTO) {
		// 构建语义一致性校验提示词
		String semanticConsistencyPrompt = PromptHelper.buildSemanticConsistenPrompt(semanticConsistencyDTO);
		log.debug("semanticConsistencyPrompt as follows \n {} \n", semanticConsistencyPrompt);
		// 调用 LLM 执行校验
		return llmService.callUser(semanticConsistencyPrompt);
	}

	/**
	 * 根据用户查询生成 SQL 语句。
	 * <p>
	 * 支持两种生成模式：<br>
	 * 1. <b>SQL 修复模式</b>：当已有 SQL 时，使用专业的 SQL 错误修复提示词进行修正<br>
	 * 2. <b>新建生成模式</b>：当无现有 SQL 时，从零开始生成新的 SQL 语句
	 *
	 * @param sqlGenerationDTO SQL 生成请求参数，包含用户查询描述、已有 SQL（可能为 null）、目标数据库方言等
	 * @return 生成的 SQL 文本内容 Flux 流
	 */
	@Override
	public Flux<String> generateSql(SqlGenerationDTO sqlGenerationDTO) {
		// 获取已有 SQL（如果有）
		String sql = sqlGenerationDTO.getSql();
		log.info("Generating SQL for query: {}, hasExistingSql: {}, dialect: {}",
				sqlGenerationDTO.getExecutionDescription(), StringUtils.hasText(sql), sqlGenerationDTO.getDialect());

		Flux<String> newSqlFlux;
		if (sql != null && !sql.isEmpty()) {
			// 已有 SQL：使用专业的 SQL 错误修复提示词进行修正
			log.debug("Using SQL error fixer for existing SQL: {}", sql);
			String errorFixerPrompt = PromptHelper.buildSqlErrorFixerPrompt(sqlGenerationDTO);
			log.debug("SQL error fixer prompt as follows \n {} \n", errorFixerPrompt);
			newSqlFlux = llmService.toStringFlux(llmService.callUser(errorFixerPrompt));
			log.info("SQL error fixing completed");
		}
		else {
			// 无现有 SQL：从零开始生成新的 SQL
			log.debug("Generating new SQL from scratch");
			String prompt = PromptHelper.buildNewSqlGeneratorPrompt(sqlGenerationDTO);
			log.debug("New SQL generator prompt as follows \n {} \n", prompt);
			// 使用 system 提示词模式，传递完整的 Schema 和查询信息
			newSqlFlux = llmService.toStringFlux(llmService.callSystem(prompt));
			log.info("New SQL generation completed");
		}

		return newSqlFlux;
	}

	/**
	 * 内部方法：根据 LLM 建议进行表的精细筛选。
	 * <p>
	 * 让 LLM 基于已有关联建议（advice）从 Schema 中选出最相关的表，
	 * 返回标准 JSON 格式的表名列表。
	 *
	 * @param schemaDTO                数据库 Schema 信息
	 * @param sqlGenerateSchemaMissingAdvice LLM 之前给出的需要补充的表建议
	 * @param resultConsumer           筛选结果消费者，接收选出的表名集合
	 * @return 包含 LLM 响应的 Flux 流
	 */
	private Flux<ChatResponse> fineSelect(SchemaDTO schemaDTO, String sqlGenerateSchemaMissingAdvice,
			Consumer<Set<String>> resultConsumer) {
		log.debug("Fine selecting tables based on advice: {}", sqlGenerateSchemaMissingAdvice);
		// 构建 Schema 信息文本（脱敏处理）
		String schemaInfo = buildMixMacSqlDbPrompt(schemaDTO, true);
		// 构建提示词：要求 LLM 只返回建议中提到的表名，格式为 JSON 数组
		String prompt = " 建议：" + sqlGenerateSchemaMissingAdvice
				+ " \n 请按照建议进行返回相关表的名称，只返回建议中提到的表名，返回格式为：[\"a\",\"b\",\"c\"] \n " + schemaInfo;
		log.debug("Built table selection with advice prompt as follows \n {} \n", prompt);

		// 用于累积流式响应中的文本内容
		StringBuilder sb = new StringBuilder();
		return llmService.callUser(prompt).doOnNext(r -> {
			// 逐段累积 LLM 返回的文本
			String text = r.getResult().getOutput().getText();
			sb.append(text);
		}).doOnComplete(() -> {
			// 流式响应完成，解析累积的 JSON 文本
			String content = sb.toString();
			if (!content.trim().isEmpty()) {
				// 提取 JSON 数组文本
				String jsonContent = MarkdownParserUtil.extractText(content);
				List<String> tableList;
				try {
					// 反序列化为 List<String>
					tableList = JsonUtil.getObjectMapper().readValue(jsonContent, new TypeReference<List<String>>() {
					});
				}
				catch (Exception e) {
					log.error("Failed to parse table selection response: {}", jsonContent, e);
					throw new IllegalStateException(jsonContent);
				}
				if (tableList != null && !tableList.isEmpty()) {
					// 转换为小写并去重
					Set<String> selectedTables = tableList.stream()
						.map(String::toLowerCase)
						.collect(Collectors.toSet());
					log.debug("Selected {} tables based on advice: {}", selectedTables.size(), selectedTables);
					resultConsumer.accept(selectedTables);
				}
			}
			// 如果 LLM 未返回有效表名，传递空集合
			log.debug("No tables selected based on advice");
			resultConsumer.accept(new HashSet<>());
		});
	}

	/**
	 * 根据 LLM 分析和证据信息进行 Schema 的精细筛选。
	 * <p>
	 * 这是一个两阶段的筛选过程：
	 * <ol>
	 *   <li>首先让 LLM 基于证据和 Schema 信息选出相关表</li>
	 *   <li>如果有补充建议（schemaMissingAdvice），再进行第二轮精细筛选</li>
	 * </ol>
	 * 筛选完成后，从 schemaDTO 中移除不相关的表，只保留被选中的表。
	 *
	 * @param schemaDTO                包含所有表信息的 Schema DTO，筛选后会直接修改此对象
	 * @param query                    用户原始查询文本
	 * @param evidence                 证据/上下文信息（如 RAG 召回结果）
	 * @param sqlGenerateSchemaMissingAdvice LLM 给出的需要补充的 Schema 建议
	 * @param specificDbConfig         特定数据库配置（URL 等）
	 * @param dtoConsumer              筛选完成后的回调消费者
	 * @return 筛选过程的聊天响应 Flux 流
	 */
	@Override
	public Flux<ChatResponse> fineSelect(SchemaDTO schemaDTO, String query, String evidence,
			String sqlGenerateSchemaMissingAdvice, DbConfigBO specificDbConfig, Consumer<SchemaDTO> dtoConsumer) {
		log.debug("Fine selecting schema for query: {} with evidences and specificDbConfig: {}", query,
				specificDbConfig != null ? specificDbConfig.getUrl() : "default");

		// 构建精细筛选提示词
		String prompt = buildMixSelectorPrompt(evidence, query, schemaDTO);
		log.debug("Built schema fine selection prompt as follows \n {} \n", prompt);

		// 存储第一轮 LLM 响应中选出的表名
		Set<String> selectedTables = new HashSet<>();

		// 级联处理：第一轮筛选 → 可选的第二轮建议补充 → 最终结果回调
		return FluxUtil.<ChatResponse, String>cascadeFlux(llmService.callUser(prompt), content -> {
			Flux<ChatResponse> nextFlux;
			if (sqlGenerateSchemaMissingAdvice != null) {
				// 第一轮有补充建议时，发起第二轮精细筛选
				log.debug("Adding tables from schema missing advice");
				nextFlux = this.fineSelect(schemaDTO, sqlGenerateSchemaMissingAdvice, selectedTables::addAll);
			}
			else {
				// 无补充建议，直接跳过
				nextFlux = Flux.empty();
			}
			return nextFlux.doOnComplete(() -> {
				if (!content.trim().isEmpty()) {
					// 解析第一轮 LLM 响应中的表名列表
					String jsonContent = MarkdownParserUtil.extractText(content);
					List<String> tableList;
					try {
						tableList = jsonParseUtil.tryConvertToObject(jsonContent, new TypeReference<List<String>>() {
						});
					}
					catch (Exception e) {
						// 某些场景下 LLM 可能抛出异常（如要求提供 Schema 信息等）
						// TODO 目前异常接口直接返回500，未返回异常信息，后续优化将异常返回给用户
						log.error("Failed to parse fine selection response: {}", jsonContent, e);
						throw new IllegalStateException(jsonContent);
					}
					if (tableList != null && !tableList.isEmpty()) {
						// 合并两轮筛选结果（小写去重）
						selectedTables.addAll(tableList.stream().map(String::toLowerCase).collect(Collectors.toSet()));
						if (schemaDTO.getTable() != null) {
							int originalTableCount = schemaDTO.getTable().size();
							// 从 schemaDTO 中移除未被选中的表
							schemaDTO.getTable()
								.removeIf(table -> !selectedTables.contains(table.getName().toLowerCase()));
							int finalTableCount = schemaDTO.getTable().size();
							log.debug("Fine selection completed: {} -> {} tables, selected tables: {}",
									originalTableCount, finalTableCount, selectedTables);
						}
					}
				}
				// 将筛选后的 Schema 传递给下游消费者
				dtoConsumer.accept(schemaDTO);
			});
		}, flux -> flux.map(ChatResponseUtil::getText)
			.collect(StringBuilder::new, StringBuilder::append)
			.map(StringBuilder::toString));
	}

}
