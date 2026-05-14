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
package com.alibaba.cloud.ai.dataagent.controller;

import com.alibaba.cloud.ai.dataagent.dto.knowledge.businessknowledge.CreateBusinessKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.businessknowledge.UpdateBusinessKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.service.business.BusinessKnowledgeService;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import com.alibaba.cloud.ai.dataagent.vo.BusinessKnowledgeVO;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 业务知识管理控制器
 *
 * <p>管理业务知识（Business Knowledge），包括知识的新增、更新、删除、查询、召回状态更新、
 * 批量刷新向量存储、重试向量化等操作。业务知识用于构建智能体的 RAG 检索知识库。</p>
 *
 * <p>请求路径前缀: {@code /api/business-knowledge}</p>
 *
 * <p>输入格式: JSON 请求体或路径参数</p>
 * <p>输出格式: ApiResponse 封装的 JSON 响应</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.business.BusinessKnowledgeService
 */
@Slf4j
@RestController
@RequestMapping("/api/business-knowledge")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class BusinessKnowledgeController {

	/** 业务知识服务类，处理业务知识相关的业务逻辑 */
	private final BusinessKnowledgeService businessKnowledgeService;

	/**
	 * 查询业务知识列表
	 *
	 * <p>支持按关键字搜索或按 Agent ID 查询，优先根据关键字进行全文检索。</p>
	 *
	 * @param agentIdStr Agent ID（字符串形式）
	 * @param keyword    搜索关键字，可选参数
	 * @return 业务知识列表 ApiResponse
	 */
	@GetMapping
	public ApiResponse<List<BusinessKnowledgeVO>> list(@RequestParam(value = "agentId") String agentIdStr,
			@RequestParam(value = "keyword", required = false) String keyword) {
		log.info("Listing business knowledge for agent: {}, keyword: {}", agentIdStr, keyword);
		List<BusinessKnowledgeVO> result;
		Long agentId = Long.parseLong(agentIdStr);

		// 根据关键字搜索或按 Agent ID 查询
		if (StringUtils.hasText(keyword)) {
			result = businessKnowledgeService.searchKnowledge(agentId, keyword);
		}
		else {
			result = businessKnowledgeService.getKnowledge(agentId);
		}
		log.info("Found {} business knowledge entries for agent: {}", result.size(), agentId);
		return ApiResponse.success("success list businessKnowledge", result);
	}

	/**
	 * 根据 ID 获取业务知识详情
	 *
	 * @param id 业务知识主键 ID
	 * @return 业务知识详情 ApiResponse
	 */
	@GetMapping("/{id}")
	public ApiResponse<BusinessKnowledgeVO> get(@PathVariable(value = "id") Long id) {
		log.info("Getting business knowledge: {}", id);
		BusinessKnowledgeVO vo = businessKnowledgeService.getKnowledgeById(id);
		if (vo == null) {
			log.warn("Business knowledge not found: {}", id);
			return ApiResponse.error("businessKnowledge not found");
		}
		return ApiResponse.success("success get businessKnowledge", vo);
	}

	/**
	 * 创建业务知识
	 *
	 * @param knowledge 业务知识创建 DTO
	 * @return 创建结果 ApiResponse
	 */
	@PostMapping
	public ApiResponse<BusinessKnowledgeVO> create(@RequestBody @Validated CreateBusinessKnowledgeDTO knowledge) {
		log.info("Creating business knowledge for agent: {}", knowledge.getAgentId());
		BusinessKnowledgeVO vo = businessKnowledgeService.addKnowledge(knowledge);
		log.info("Created business knowledge: {}", vo.getId());
		return ApiResponse.success("success create businessKnowledge", vo);
	}

	/**
	 * 更新业务知识
	 *
	 * @param id       业务知识主键 ID
	 * @param knowledge 包含更新字段的 DTO
	 * @return 更新结果 ApiResponse
	 */
	@PutMapping("/{id}")
	public ApiResponse<BusinessKnowledgeVO> update(@PathVariable(value = "id") Long id,
			@RequestBody UpdateBusinessKnowledgeDTO knowledge) {
		log.info("Updating business knowledge: {}", id);
		BusinessKnowledgeVO vo = businessKnowledgeService.updateKnowledge(id, knowledge);
		log.info("Updated business knowledge: {}", id);
		return ApiResponse.success("success update businessKnowledge", vo);
	}

	/**
	 * 删除业务知识
	 *
	 * @param id 业务知识主键 ID
	 * @return 删除结果 ApiResponse
	 */
	@DeleteMapping("/{id}")
	public ApiResponse<Boolean> delete(@PathVariable(value = "id") Long id) {
		log.info("Deleting business knowledge: {}", id);
		if (businessKnowledgeService.getKnowledgeById(id) == null) {
			log.warn("Business knowledge not found for deletion: {}", id);
			return ApiResponse.error("businessKnowledge not found");
		}
		businessKnowledgeService.deleteKnowledge(id);
		log.info("Deleted business knowledge: {}", id);
		return ApiResponse.success("success delete businessKnowledge");
	}

	/**
	 * 更新业务知识的召回状态
	 *
	 * @param id       业务知识主键 ID
	 * @param isRecall 是否参与召回
	 * @return 更新结果 ApiResponse
	 */
	@PostMapping("/recall/{id}")
	public ApiResponse<Boolean> recallKnowledge(@PathVariable(value = "id") Long id,
			@RequestParam(value = "isRecall") Boolean isRecall) {
		log.info("Updating recall status for business knowledge: {}, isRecall: {}", id, isRecall);
		businessKnowledgeService.recallKnowledge(id, isRecall);
		log.info("Updated recall status for business knowledge: {}", id);
		return ApiResponse.success("success update recall businessKnowledge");
	}

	/**
	 * 批量刷新所有业务知识到向量存储
	 *
	 * <p>将指定 Agent 下所有业务知识重新写入向量存储，用于索引重建或数据同步。</p>
	 *
	 * @param agentId Agent ID
	 * @return 刷新结果 ApiResponse
	 */
	@PostMapping("/refresh-vector-store")
	public ApiResponse<Boolean> refreshAllKnowledgeToVectorStore(@RequestParam(value = "agentId") String agentId) {
		// 校验 agentId 不为空和空字符串
		if (!StringUtils.hasText(agentId)) {
			return ApiResponse.error("agentId cannot be empty");
		}

		try {
			businessKnowledgeService.refreshAllKnowledgeToVectorStore(agentId);
			return ApiResponse.success("success refresh vector store");
		}
		catch (Exception e) {
			log.error("Failed to refresh vector store for agentId: {}", agentId, e);
			return ApiResponse.error("Failed to refresh vector store");
		}
	}

	/**
	 * 重试指定业务知识的向量化操作
	 *
	 * <p>当向量化失败时，可调用此接口重新执行嵌入操作。</p>
	 *
	 * @param id 业务知识主键 ID
	 * @return 重试结果 ApiResponse
	 */
	@PostMapping("/retry-embedding/{id}")
	public ApiResponse<Boolean> retryEmbedding(@PathVariable(value = "id") Long id) {
		log.info("Retrying embedding for business knowledge: {}", id);
		businessKnowledgeService.retryEmbedding(id);
		log.info("Retried embedding for business knowledge: {}", id);
		return ApiResponse.success("success retry embedding");
	}

}
