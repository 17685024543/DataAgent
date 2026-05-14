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
package com.alibaba.cloud.ai.dataagent.service.knowledge;

import com.alibaba.cloud.ai.dataagent.enums.KnowledgeType;
import com.alibaba.cloud.ai.dataagent.entity.AgentKnowledge;
import com.alibaba.cloud.ai.dataagent.service.file.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * 智能体知识的向量资源和文件资源管理
 *
 * <p>向量删除操作委托给 Python Agent 服务（通过 {@link KnowledgeEmbeddingClient}），
 * 文件删除操作保留 Java 端 {@link FileStorageService} 逻辑。</p>
 */
@Slf4j
@Component
public class AgentKnowledgeResourceManager {

	private final FileStorageService fileStorageService;

	private final KnowledgeEmbeddingClient knowledgeEmbeddingClient;

	public AgentKnowledgeResourceManager(FileStorageService fileStorageService,
			KnowledgeEmbeddingClient knowledgeEmbeddingClient) {
		this.fileStorageService = fileStorageService;
		this.knowledgeEmbeddingClient = knowledgeEmbeddingClient;
	}

	/**
	 * 从向量存储中删除知识（委托给 Python Agent 服务）
	 * @param agentId 代理ID
	 * @param knowledgeId 知识ID
	 * @return 是否删除成功（如果资源不存在也视为成功，实现等幂操作）
	 */
	public boolean deleteFromVectorStore(Integer agentId, Integer knowledgeId) {
		try {
			Map<String, Object> request = new HashMap<>();
			request.put("agentId", agentId);
			request.put("knowledgeId", knowledgeId);

			String result = knowledgeEmbeddingClient.deleteVector(request);
			if (result != null) {
				log.info("Successfully deleted knowledge from vector store via Agent service, knowledgeId: {}",
						knowledgeId);
				return true;
			}
			else {
				log.warn("Agent service returned null for vector deletion, knowledgeId: {}", knowledgeId);
				return false;
			}
		}
		catch (Exception e) {
			// 检查是否是资源不存在的错误，如果是则视为删除成功（等幂操作）
			if (e.getMessage() != null && (e.getMessage().contains("not found")
					|| e.getMessage().contains("does not exist") || e.getMessage().contains("already deleted"))) {
				log.info("Vector data already deleted or not found for knowledgeId: {}, treating as success",
						knowledgeId);
				return true;
			}
			else {
				log.error("Failed to delete knowledge from vector store, knowledgeId: {}", knowledgeId, e);
				return false;
			}
		}
	}

	/**
	 * 执行知识向量化并存储到向量库（委托给 Python Agent 服务）
	 * @param knowledge 知识对象
	 */
	public void doEmbedingToVectorStore(AgentKnowledge knowledge) {
		try {
			Map<String, Object> request = new HashMap<>();
			request.put("agentId", knowledge.getAgentId());
			request.put("knowledgeId", knowledge.getId());
			request.put("content", knowledge.getContent());
			request.put("title", knowledge.getTitle());
			request.put("type", knowledge.getType() != null ? knowledge.getType().name() : null);
			request.put("filePath", knowledge.getFilePath());

			String result = knowledgeEmbeddingClient.embed(request);
			log.info("Successfully embedded knowledge via Agent service, knowledgeId: {}, result: {}",
					knowledge.getId(), result);
		}
		catch (Exception e) {
			log.error("Failed to embed knowledge via Agent service, knowledgeId: {}", knowledge.getId(), e);
			throw new RuntimeException("Embedding failed: " + e.getMessage(), e);
		}
	}

	/**
	 * 删除知识文件
	 * @param knowledge 知识对象
	 * @return 是否删除成功（如果不是文档类型或文件不存在也视为成功）
	 */
	public boolean deleteKnowledgeFile(AgentKnowledge knowledge) {
		// 只有文档类型且有文件路径的知识才需要删除文件
		if (!KnowledgeType.DOCUMENT.equals(knowledge.getType()) || !StringUtils.hasText(knowledge.getFilePath())) {
			log.info("Not a document type or no file path, knowledgeId: {}, treating as success", knowledge.getId());
			return true;
		}

		try {
			boolean fileDeleted = fileStorageService.deleteFile(knowledge.getFilePath());
			if (fileDeleted) {
				log.info("Successfully deleted knowledge file, filePath: {}", knowledge.getFilePath());
				return true;
			}
			else {
				log.error("Failed to delete knowledge file, filePath: {}", knowledge.getFilePath());
				return false;
			}

		}
		catch (Exception e) {
			// 检查是否是文件不存在的错误，如果是则视为删除成功（等幂操作）
			if (e.getMessage() != null
					&& (e.getMessage().contains("not found") || e.getMessage().contains("does not exist")
							|| e.getMessage().contains("already deleted") || e.getMessage().contains("No such file"))) {
				log.info("File already deleted or not found, filePath: {}, treating as success",
						knowledge.getFilePath());
				return true;
			}
			else {
				log.error("Exception when deleting knowledge file, filePath: {}", knowledge.getFilePath(), e);
				return false;
			}
		}
	}

}
