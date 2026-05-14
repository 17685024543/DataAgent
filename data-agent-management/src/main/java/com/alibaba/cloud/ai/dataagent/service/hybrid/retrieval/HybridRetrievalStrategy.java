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
import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 混合检索策略接口（Hybrid Retrieval Strategy）。
 * <p>
 * 定义了执行混合检索的标准方法，将向量检索与关键词检索结合，以提高检索的召回率和准确率。
 * <p>
 * 在项目中的位置：位于混合检索链路中，由 {@link AgentVectorStoreServiceImpl#search} 在启用混合检索时调用。
 * 具体实现包括 {@link DefaultHybridRetrievalStrategy} 和 {@link ElasticsearchHybridRetrievalStrategy}。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
public interface HybridRetrievalStrategy {

	/**
	 * 执行混合检索，查询指定 Agent 下特定向量类型的文档。
	 * <p>
	 * 该方法同时使用向量相似度和关键词匹配进行检索，并通过融合策略（FusionStrategy）将结果合并排序。
	 *
	 * @param request 混合搜索请求，包含查询文本、向量类型、TopK、过滤条件等参数
	 * @return 混合检索后的文档列表
	 */
	List<Document> retrieve(HybridSearchRequest request);

}
