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
package com.alibaba.cloud.ai.dataagent.service.hybrid.fusion;

import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 检索结果融合策略接口（Fusion Strategy）。
 * <p>
 * 定义了将来自不同检索源（如向量检索、关键词检索）的文档结果进行融合排序的统一方法，
 * 以在多路召回场景下对结果进行去重和重新排序。
 * <p>
 * 在项目中的位置：位于混合检索链路中，由 {@link com.alibaba.cloud.ai.dataagent.service.hybrid.retrieval.AbstractHybridRetrievalStrategy}
 * 在向量检索和关键词检索完成后调用，对多路结果进行融合。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
/*融合策略接口*/
public interface FusionStrategy {

	/**
	 * 对多个检索结果列表进行融合排序。
	 * <p>
	 * 将来自不同检索源的文档列表合并、去重并重新排序，返回最终的 TopK 个文档。
	 *
	 * @param topK        返回结果数量上限
	 * @param resultLists 多个检索结果列表（每个列表来自一个检索源）
	 * @return 融合排序后的文档列表
	 */
	@SuppressWarnings("unchecked")
	List<Document> fuseResults(int topK, List<Document>... resultLists);

}
