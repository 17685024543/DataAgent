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
package com.alibaba.cloud.ai.dataagent.service.hybrid.retrieval;

import com.alibaba.cloud.ai.dataagent.dto.search.HybridSearchRequest;
import com.alibaba.cloud.ai.dataagent.service.hybrid.fusion.FusionStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;

/**
 * 混合检索策略抽象基类（Abstract Hybrid Retrieval Strategy）。
 * <p>
 * 实现了标准的混合检索模板方法：先并行执行向量检索和关键词检索，再通过融合策略（FusionStrategy）对结果进行合并排序。
 * 子类只需实现 {@link #getDocumentsByKeywords} 方法来提供关键词检索能力。
 * <p>
 * 模板方法流程：
 * <ol>
 *   <li>异步执行向量相似度检索</li>
 *   <li>异步执行关键词检索（由子类实现）</li>
 *   <li>等待两个检索任务均完成</li>
 *   <li>使用融合策略对结果进行合并排序</li>
 * </ol>
 * <p>
 * 如果向量数据库本身支持混合检索（如 Milvus、Elasticsearch 企业版），子类可以重写 {@link #retrieve} 方法跳过此模板流程。
 * <p>
 * 在项目中的位置：作为抽象基类被 {@link DefaultHybridRetrievalStrategy} 和 {@link ElasticsearchHybridRetrievalStrategy} 继承。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
@Slf4j
public abstract class AbstractHybridRetrievalStrategy implements HybridRetrievalStrategy {

	/**
	 * 异步任务执行器，用于并行执行向量检索和关键词检索。
	 */
	protected final ExecutorService executorService;

	/**
	 * 底层向量数据库，用于执行向量相似度检索。
	 */
	protected final VectorStore vectorStore;

	/**
	 * 融合策略，用于将向量检索和关键词检索的结果进行合并排序。
	 */
	protected final FusionStrategy fusionStrategy;

	/**
	 * 构造函数，初始化混合检索策略所需的组件。
	 *
	 * @param executorService 异步任务执行器
	 * @param vectorStore     向量数据库
	 * @param fusionStrategy  融合策略
	 */
	protected AbstractHybridRetrievalStrategy(ExecutorService executorService, VectorStore vectorStore,
			FusionStrategy fusionStrategy) {
		this.executorService = executorService;
		this.vectorStore = vectorStore;
		this.fusionStrategy = fusionStrategy;
		log.info(
				"Initialized AbstractHybridRetrievalStrategy with executorService: {}, vectorStore: {}, fusionStrategy: {}",
				executorService, vectorStore, fusionStrategy);
	}

	/**
	 * 混合检索模板方法。
	 * <p>
	 * 使用 CompletableFuture 并行执行向量检索和关键词检索，然后通过融合策略合并结果。
	 * 如果向量库原生支持混合检索（如 Milvus、ES 企业版），子类可直接重写此方法。
	 *
	 * @param request 混合搜索请求
	 * @return 融合排序后的文档列表
	 */
	@Override
	public List<Document> retrieve(HybridSearchRequest request) {

		// 将请求转换为纯向量检索请求格式
		SearchRequest vectorSearchRequest = request.toVectorSearchRequest();

		// 异步执行向量搜索
		CompletableFuture<List<Document>> vectorSearchFuture = CompletableFuture.supplyAsync(() -> {
			List<Document> vectorResults = vectorStore.similaritySearch(vectorSearchRequest);
			log.debug("Vector Search completed. Found {} documents for SearchRequest: {}", vectorResults.size(),
					vectorSearchRequest);
			return vectorResults;
		}, executorService);

		// 异步执行关键词搜索（由子类提供具体实现）
		CompletableFuture<List<Document>> keywordSearchFuture = CompletableFuture.supplyAsync(() -> {
			List<Document> results = getDocumentsByKeywords(request);
			log.debug("Keyword Search completed. Found {} documents, with query: {}", results.size(),
					request.getQuery());
			return results;
		}, executorService);

		try {
			// 等待向量搜索完成
			List<Document> vectorResults = vectorSearchFuture.get();

			// 等待关键词搜索完成
			List<Document> keywordResults = keywordSearchFuture.get();

			// 使用融合策略对两路结果进行合并排序
			List<Document> finalDocuments = fusionStrategy.fuseResults(request.getTopK(), vectorResults,
					keywordResults);
			log.debug("Fusion completed. Found {} documents", finalDocuments.size());
			return finalDocuments;
		}
		catch (InterruptedException e) {
			// 搜索被中断时恢复中断状态并抛出运行时异常
			Thread.currentThread().interrupt();
			throw new RuntimeException("Search operation interrupted", e);
		}
		catch (ExecutionException e) {
			throw new RuntimeException("Error during parallel search execution", e);
		}

	}

	/**
	 * 关键词检索方法，由子类实现。
	 * <p>
	 * 不同的向量数据库可能有不同的关键词检索能力。对于不支持关键词检索的数据库，
	 * 可以返回空列表（此时混合检索退化为纯向量检索）。
	 *
	 * @param request 混合搜索请求
	 * @return 关键词检索结果文档列表
	 */
	public abstract List<Document> getDocumentsByKeywords(HybridSearchRequest request);

}
