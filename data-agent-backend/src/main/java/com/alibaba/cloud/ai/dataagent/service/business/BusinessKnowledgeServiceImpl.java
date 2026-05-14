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
package com.alibaba.cloud.ai.dataagent.service.business;

import com.alibaba.cloud.ai.dataagent.constant.DocumentMetadataConstant;
import com.alibaba.cloud.ai.dataagent.enums.EmbeddingStatus;
import com.alibaba.cloud.ai.dataagent.converter.BusinessKnowledgeConverter;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.businessknowledge.CreateBusinessKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.businessknowledge.UpdateBusinessKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.entity.BusinessKnowledge;
import com.alibaba.cloud.ai.dataagent.mapper.BusinessKnowledgeMapper;
import com.alibaba.cloud.ai.dataagent.service.knowledge.KnowledgeEmbeddingClient;
import com.alibaba.cloud.ai.dataagent.vo.BusinessKnowledgeVO;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@AllArgsConstructor
public class BusinessKnowledgeServiceImpl implements BusinessKnowledgeService {

	private final BusinessKnowledgeMapper businessKnowledgeMapper;

	private final BusinessKnowledgeConverter businessKnowledgeConverter;

	private final KnowledgeEmbeddingClient knowledgeEmbeddingClient;

	@Override
	public List<BusinessKnowledgeVO> getKnowledge(Long agentId) {
		List<BusinessKnowledge> businessKnowledges = businessKnowledgeMapper.selectByAgentId(agentId);
		if (CollectionUtils.isEmpty(businessKnowledges)) {
			return Collections.emptyList();
		}
		return businessKnowledges.stream().map(businessKnowledgeConverter::toVo).toList();
	}

	@Override
	public List<BusinessKnowledgeVO> getAllKnowledge() {
		List<BusinessKnowledge> businessKnowledges = businessKnowledgeMapper.selectAll();
		if (CollectionUtils.isEmpty(businessKnowledges)) {
			return Collections.emptyList();
		}
		return businessKnowledges.stream().map(businessKnowledgeConverter::toVo).toList();
	}

	@Override
	public List<BusinessKnowledgeVO> searchKnowledge(Long agentId, String keyword) {
		List<BusinessKnowledge> businessKnowledges = businessKnowledgeMapper.searchInAgent(agentId, keyword);
		if (CollectionUtils.isEmpty(businessKnowledges)) {
			return Collections.emptyList();
		}
		return businessKnowledges.stream().map(businessKnowledgeConverter::toVo).toList();
	}

	@Override
	public BusinessKnowledgeVO getKnowledgeById(Long id) {
		BusinessKnowledge businessKnowledge = businessKnowledgeMapper.selectById(id);
		if (businessKnowledge == null) {
			return null;
		}
		return businessKnowledgeConverter.toVo(businessKnowledge);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public BusinessKnowledgeVO addKnowledge(CreateBusinessKnowledgeDTO knowledgeDTO) {
		BusinessKnowledge entity = businessKnowledgeConverter.toEntityForCreate(knowledgeDTO);

		// 插入数据库
		if (businessKnowledgeMapper.insert(entity) <= 0) {
			throw new RuntimeException("Failed to add knowledge to database");
		}

		// 委托给 Python Agent 服务执行嵌入
		try {
			entity.setEmbeddingStatus(EmbeddingStatus.PROCESSING);
			businessKnowledgeMapper.updateById(entity);

			Map<String, Object> request = buildBusinessEmbedRequest(entity);
			String result = knowledgeEmbeddingClient.embed(request);
			if (result != null) {
				entity.setEmbeddingStatus(EmbeddingStatus.COMPLETED);
				entity.setErrorMsg(null);
			}
			else {
				entity.setEmbeddingStatus(EmbeddingStatus.FAILED);
				entity.setErrorMsg("Agent service embedding returned null");
			}
			businessKnowledgeMapper.updateById(entity);
		}
		catch (Exception e) {
			String errorMsg = "Failed to embed via Agent service: " + e.getMessage();
			entity.setEmbeddingStatus(EmbeddingStatus.FAILED);
			entity.setErrorMsg(errorMsg);
			businessKnowledgeMapper.updateById(entity);
			log.error("Failed to add knowledge via Agent service for id: {}, error: {}", entity.getId(), errorMsg);
		}
		return businessKnowledgeConverter.toVo(entity);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public BusinessKnowledgeVO updateKnowledge(Long id, UpdateBusinessKnowledgeDTO knowledgeDTO) {
		// 从数据库获取原始数据
		BusinessKnowledge knowledge = businessKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			throw new RuntimeException("Knowledge not found with id: " + id);
		}
		// 更新属性
		knowledge.setBusinessTerm(knowledgeDTO.getBusinessTerm());
		knowledge.setDescription(knowledgeDTO.getDescription());
		if (StringUtils.hasText(knowledgeDTO.getSynonyms()))
			knowledge.setSynonyms(knowledgeDTO.getSynonyms());

		// 设置初始状态为处理中
		knowledge.setEmbeddingStatus(EmbeddingStatus.PROCESSING);

		// 先更新数据库
		if (businessKnowledgeMapper.updateById(knowledge) <= 0) {
			throw new RuntimeException("Failed to update knowledge in database");
		}

		// 委托给 Python Agent 服务执行嵌入更新
		try {
			Map<String, Object> request = buildBusinessEmbedRequest(knowledge);
			String result = knowledgeEmbeddingClient.embed(request);
			if (result != null) {
				knowledge.setEmbeddingStatus(EmbeddingStatus.COMPLETED);
				knowledge.setErrorMsg(null);
			}
			else {
				knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
				knowledge.setErrorMsg("Agent service embedding returned null");
			}
			businessKnowledgeMapper.updateById(knowledge);
		}
		catch (Exception e) {
			String errorMsg = "Failed to update via Agent service: " + e.getMessage();
			knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
			knowledge.setErrorMsg(errorMsg);
			businessKnowledgeMapper.updateById(knowledge);
			log.error("Failed to update vector store via Agent service for knowledge id: {}, error: {}", id, errorMsg);
		}
		return businessKnowledgeConverter.toVo(knowledge);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public void deleteKnowledge(Long id) {
		// 从数据库获取原始数据
		BusinessKnowledge knowledge = businessKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			log.warn("Knowledge not found with id: " + id);
			return;
		}

		// 委托给 Python Agent 服务删除向量
		try {
			Map<String, Object> request = buildBusinessDeleteVectorRequest(knowledge);
			knowledgeEmbeddingClient.deleteVector(request);
		}
		catch (Exception e) {
			log.error("Agent service vector deletion failed for business knowledge {}: {}", id, e.getMessage());
		}

		if (businessKnowledgeMapper.logicalDelete(id, 1) <= 0) {
			throw new RuntimeException("Failed to logically delete knowledge from database");
		}
	}

	/**
	 * 向量库中的知识向量更新（通过 Python Agent 服务）
	 */
	private void syncToVectorStore(BusinessKnowledge knowledge) {
		// 先删除旧的向量数据
		Map<String, Object> deleteRequest = buildBusinessDeleteVectorRequest(knowledge);
		knowledgeEmbeddingClient.deleteVector(deleteRequest);

		// 添加新的向量数据
		Map<String, Object> embedRequest = buildBusinessEmbedRequest(knowledge);
		knowledgeEmbeddingClient.embed(embedRequest);

		log.info("Successfully updated vector store for knowledge id: {}", knowledge.getId());
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public void recallKnowledge(Long id, Boolean isRecall) {
		// 从数据库获取原始数据
		BusinessKnowledge knowledge = businessKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			throw new RuntimeException("Knowledge not found with id: " + id);
		}

		// 更新数据库即可，不需要更新向量库，Python Agent 服务的混合检索会根据 isRecall 字段过滤
		knowledge.setIsRecall(isRecall ? 1 : 0);
		businessKnowledgeMapper.updateById(knowledge);

	}

	@Override
	public void refreshAllKnowledgeToVectorStore(String agentId) throws Exception {
		// 先删除该 agent 下所有 BUSINESS_TERM 类型的向量
		Map<String, Object> deleteRequest = new HashMap<>();
		deleteRequest.put("agentId", agentId);
		deleteRequest.put("vectorType", DocumentMetadataConstant.BUSINESS_TERM);
		knowledgeEmbeddingClient.deleteVector(deleteRequest);

		// 获取所有 isRecall 等于 1 且未逻辑删除的 BusinessKnowledge
		List<BusinessKnowledge> allKnowledge = businessKnowledgeMapper.selectAll();
		List<BusinessKnowledge> recalledKnowledge = allKnowledge.stream()
			.filter(knowledge -> knowledge.getIsRecall() != null && knowledge.getIsRecall() == 1)
			.filter(knowledge -> knowledge.getIsDeleted() == null || knowledge.getIsDeleted() == 0)
			.filter(knowledge -> agentId.equals(knowledge.getAgentId().toString()))
			.toList();

		// 委托给 Python Agent 服务批量嵌入
		if (!recalledKnowledge.isEmpty()) {
			List<Map<String, Object>> items = recalledKnowledge.stream().map(knowledge -> {
				Map<String, Object> item = new HashMap<>();
				item.put("knowledgeId", knowledge.getId());
				item.put("agentId", knowledge.getAgentId());
				item.put("businessTerm", knowledge.getBusinessTerm());
				item.put("description", knowledge.getDescription());
				item.put("synonyms", knowledge.getSynonyms());
				item.put("vectorType", DocumentMetadataConstant.BUSINESS_TERM);
				return item;
			}).toList();

			Map<String, Object> batchRequest = new HashMap<>();
			batchRequest.put("agentId", agentId);
			batchRequest.put("items", items);
			knowledgeEmbeddingClient.batchEmbed(batchRequest);
		}
	}

	@Override
	public void retryEmbedding(Long id) {
		BusinessKnowledge knowledge = businessKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			throw new RuntimeException("BusinessKnowledge not found with id: " + id);
		}

		if (knowledge.getEmbeddingStatus().equals(EmbeddingStatus.PROCESSING)) {
			throw new RuntimeException("BusinessKnowledge is processing, please wait.");
		}

		// 非召回的不处理
		if (knowledge.getIsRecall() == null || knowledge.getIsRecall() == 0) {
			throw new RuntimeException("BusinessKnowledge is not recalled, please recall it first.");
		}

		// 委托给 Python Agent 服务执行嵌入重试
		try {
			knowledge.setEmbeddingStatus(EmbeddingStatus.PROCESSING);
			businessKnowledgeMapper.updateById(knowledge);

			Map<String, Object> request = buildBusinessEmbedRequest(knowledge);
			String result = knowledgeEmbeddingClient.embed(request);
			if (result != null) {
				knowledge.setEmbeddingStatus(EmbeddingStatus.COMPLETED);
				knowledge.setErrorMsg(null);
			}
			else {
				knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
				knowledge.setErrorMsg("Agent service embedding returned null");
			}
			businessKnowledgeMapper.updateById(knowledge);
		}
		catch (Exception e) {
			knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
			String errorMsg = e.getMessage() != null && e.getMessage().length() > 200
					? e.getMessage().substring(0, 200) : e.getMessage();
			knowledge.setErrorMsg(errorMsg);
			businessKnowledgeMapper.updateById(knowledge);
			throw new RuntimeException("重试失败: " + e.getMessage());
		}
	}

	/**
	 * 构建业务知识嵌入请求体，用于调用 Python Agent 服务。
	 *
	 * @param knowledge 业务知识实体
	 * @return 请求体 Map
	 */
	private Map<String, Object> buildBusinessEmbedRequest(BusinessKnowledge knowledge) {
		Map<String, Object> request = new HashMap<>();
		request.put("knowledgeId", knowledge.getId());
		request.put("agentId", knowledge.getAgentId());
		request.put("businessTerm", knowledge.getBusinessTerm());
		request.put("description", knowledge.getDescription());
		request.put("synonyms", knowledge.getSynonyms());
		request.put("vectorType", DocumentMetadataConstant.BUSINESS_TERM);
		return request;
	}

	/**
	 * 构建业务知识删除向量请求体，用于调用 Python Agent 服务。
	 *
	 * @param knowledge 业务知识实体
	 * @return 请求体 Map
	 */
	private Map<String, Object> buildBusinessDeleteVectorRequest(BusinessKnowledge knowledge) {
		Map<String, Object> request = new HashMap<>();
		request.put("knowledgeId", knowledge.getId());
		request.put("agentId", knowledge.getAgentId());
		request.put("vectorType", DocumentMetadataConstant.BUSINESS_TERM);
		return request;
	}

}
