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

import com.alibaba.cloud.ai.dataagent.enums.EmbeddingStatus;
import com.alibaba.cloud.ai.dataagent.enums.KnowledgeType;
import com.alibaba.cloud.ai.dataagent.converter.AgentKnowledgeConverter;
import com.alibaba.cloud.ai.dataagent.vo.PageResult;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.AgentKnowledgeQueryDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.CreateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.UpdateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.entity.AgentKnowledge;
import com.alibaba.cloud.ai.dataagent.event.AgentKnowledgeDeletionEvent;
import com.alibaba.cloud.ai.dataagent.event.AgentKnowledgeEmbeddingEvent;
import com.alibaba.cloud.ai.dataagent.mapper.AgentKnowledgeMapper;
import com.alibaba.cloud.ai.dataagent.service.file.FileStorageService;
import com.alibaba.cloud.ai.dataagent.vo.AgentKnowledgeVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能体知识管理服务实现类（Agent Knowledge Service Implementation）。
 * <p>
 * 实现了 {@link AgentKnowledgeService} 接口，提供了知识创建、更新、删除、
 * 分页查询、召回状态管理和嵌入重试等完整功能。
 * <p>
 * 核心工作流程：
 * <ol>
 *   <li>创建知识：文件存储 → 数据库插入 → 发布嵌入事件</li>
 *   <li>删除知识：软删除标记 → 发布删除事件 → 异步清理文件和向量数据</li>
 *   <li>嵌入重试：状态重置 → 重新发布嵌入事件</li>
 * </ol>
 * <p>
 * 在项目中的位置：位于 service/knowledge 层，是知识管理的核心实现。
 *
 * @author vlsmb
 */
@Slf4j
@Service
public class AgentKnowledgeServiceImpl implements AgentKnowledgeService {

	/**
	 * 知识文件在对象存储中的根路径前缀。
	 */
	private static final String AGENT_KNOWLEDGE_FILE_PATH = "agent-knowledge";

	/**
	 * 知识数据访问映射器，用于操作 agent_knowledge 表。
	 */
	private final AgentKnowledgeMapper agentKnowledgeMapper;

	/**
	 * 文件存储服务，用于保存和管理知识相关的文件资源。
	 */
	private final FileStorageService fileStorageService;

	/**
	 * 知识实体与视图对象之间的转换器。
	 */
	private final AgentKnowledgeConverter agentKnowledgeConverter;

	/**
	 * Spring 应用事件发布器，用于发布知识创建、删除、嵌入等事件。
	 */
	private final ApplicationEventPublisher eventPublisher;

	/**
	 * Python Agent 服务的知识嵌入 HTTP 客户端。
	 */
	private final KnowledgeEmbeddingClient knowledgeEmbeddingClient;

	/**
	 * 是否启用 Python Agent 服务代理。
	 */
	@Value("${agent-service.enabled:false}")
	private boolean agentServiceEnabled;

	public AgentKnowledgeServiceImpl(AgentKnowledgeMapper agentKnowledgeMapper,
			FileStorageService fileStorageService, AgentKnowledgeConverter agentKnowledgeConverter,
			ApplicationEventPublisher eventPublisher, KnowledgeEmbeddingClient knowledgeEmbeddingClient) {
		this.agentKnowledgeMapper = agentKnowledgeMapper;
		this.fileStorageService = fileStorageService;
		this.agentKnowledgeConverter = agentKnowledgeConverter;
		this.eventPublisher = eventPublisher;
		this.knowledgeEmbeddingClient = knowledgeEmbeddingClient;
	}

	@Override
	public AgentKnowledgeVO getKnowledgeById(Integer id) {
		// 根据主键查询知识记录
		AgentKnowledge agentKnowledge = agentKnowledgeMapper.selectById(id);
		// 转换为视图对象返回
		return agentKnowledge == null ? null : agentKnowledgeConverter.toVo(agentKnowledge);
	}

	@Override
	@Transactional
	public AgentKnowledgeVO createKnowledge(CreateKnowledgeDTO createKnowledgeDto) {
		String storagePath = null;
		// 创建前参数校验
		checkCreateKnowledgeDto(createKnowledgeDto);

		// DOCUMENT 类型的知识需要先将文件保存到磁盘
		if (createKnowledgeDto.getType().equals(KnowledgeType.DOCUMENT.getCode())) {
			try {
				// 上传文件到文件存储服务
				storagePath = fileStorageService.storeFile(createKnowledgeDto.getFile(), AGENT_KNOWLEDGE_FILE_PATH);
			}
			catch (Exception e) {
				log.error("Failed to store file, agentId:{} title:{} type:{} ", createKnowledgeDto.getAgentId(),
						createKnowledgeDto.getTitle(), createKnowledgeDto.getType());
				throw new RuntimeException("Failed to store file.");
			}
		}

		// DTO 转换为实体对象
		AgentKnowledge knowledge = agentKnowledgeConverter.toEntityForCreate(createKnowledgeDto, storagePath);

		// 写入数据库
		if (agentKnowledgeMapper.insert(knowledge) <= 0) {
			log.error("Failed to create knowledge, agentId:{} title:{} type:{} ", knowledge.getAgentId(),
					knowledge.getTitle(), knowledge.getType());
			throw new RuntimeException("Failed to create knowledge in database.");
		}

		if (agentServiceEnabled) {
			// 委托给 Python Agent 服务执行嵌入
			try {
				knowledge.setEmbeddingStatus(EmbeddingStatus.PROCESSING);
				agentKnowledgeMapper.update(knowledge);

				Map<String, Object> request = buildEmbedRequest(knowledge);
				String result = knowledgeEmbeddingClient.embed(request);
				if (result != null) {
					knowledge.setEmbeddingStatus(EmbeddingStatus.COMPLETED);
					knowledge.setErrorMsg(null);
				}
				else {
					knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
					knowledge.setErrorMsg("Agent service embedding returned null");
				}
				agentKnowledgeMapper.update(knowledge);
			}
			catch (Exception e) {
				log.error("Agent service embedding failed for knowledge {}: {}", knowledge.getId(), e.getMessage());
				knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
				knowledge.setErrorMsg(e.getMessage());
				agentKnowledgeMapper.update(knowledge);
			}
		}
		else {
			// 发布嵌入事件，触发后续的本地向量化流程
			eventPublisher.publishEvent(
					new AgentKnowledgeEmbeddingEvent(this, knowledge.getId(), knowledge.getSplitterType()));
			log.info("Knowledge created and event published. Id: {}, splitterType: {}", knowledge.getId(),
					knowledge.getSplitterType());
		}

		return agentKnowledgeConverter.toVo(knowledge);
	}

	/**
	 * 创建知识前的参数校验。
	 * <p>
	 * 校验规则：
	 * <ul>
	 *   <li>DOCUMENT 类型必须上传文件</li>
	 *   <li>QA/FAQ 类型必须填写问题和内容</li>
	 * </ul>
	 *
	 * @param createKnowledgeDto 知识创建请求参数
	 * @throws RuntimeException 如果参数校验失败
	 */
	private static void checkCreateKnowledgeDto(CreateKnowledgeDTO createKnowledgeDto) {
		if (createKnowledgeDto.getType().equals(KnowledgeType.DOCUMENT.getCode())
				&& createKnowledgeDto.getFile() == null) {
			throw new RuntimeException("File is required for document type.");
		}
		if (createKnowledgeDto.getType().equals(KnowledgeType.QA.getCode())
				|| createKnowledgeDto.getType().equals(KnowledgeType.FAQ.getCode())) {

			if (!StringUtils.hasText(createKnowledgeDto.getQuestion())) {
				throw new RuntimeException("Question is required for QA or FAQ type.");
			}
			if (!StringUtils.hasText(createKnowledgeDto.getContent())) {
				throw new RuntimeException("Content is required for QA or FAQ type.");
			}

		}
	}

	@Override
	@Transactional
	public AgentKnowledgeVO updateKnowledge(Integer id, UpdateKnowledgeDTO updateKnowledgeDto) {
		// 基础校验：根据 id 查询数据库记录
		AgentKnowledge existingKnowledge = agentKnowledgeMapper.selectById(id);
		if (existingKnowledge == null) {
			log.warn("Knowledge not found with id: {}", id);
			throw new RuntimeException("Knowledge not found.");
		}

		// 仅更新传入的非空字段（标题）
		if (StringUtils.hasText(updateKnowledgeDto.getTitle()))
			existingKnowledge.setTitle(updateKnowledgeDto.getTitle());

		// 仅更新传入的非空字段（内容）
		if (StringUtils.hasText(updateKnowledgeDto.getContent()))
			existingKnowledge.setContent(updateKnowledgeDto.getContent());

		// 持久化更新到数据库
		int updateResult = agentKnowledgeMapper.update(existingKnowledge);
		if (updateResult <= 0) {
			log.error("Failed to update knowledge with id: {}", existingKnowledge.getId());
			throw new RuntimeException("Failed to update knowledge in database.");
		}
		return agentKnowledgeConverter.toVo(existingKnowledge);
	}

	@Override
	@Transactional
	public boolean deleteKnowledge(Integer id) {
		// 先获取知识信息，用于后续删除文件和向量数据
		AgentKnowledge knowledge = agentKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			// 记录不存在时视为已删除，返回成功
			log.warn("Knowledge not found with id: {}, treating as already deleted", id);
			return true;
		}

		// 执行软删除：标记删除状态，重置资源清理标志
		knowledge.setIsDeleted(1);
		knowledge.setIsResourceCleaned(0);
		knowledge.setUpdatedTime(LocalDateTime.now());

		// 更新数据库并发布删除事件
		if (agentKnowledgeMapper.update(knowledge) > 0) {
			if (agentServiceEnabled) {
				// 委托给 Python Agent 服务删除向量
				try {
					Map<String, Object> request = buildDeleteVectorRequest(knowledge);
					knowledgeEmbeddingClient.deleteVector(request);
					knowledge.setIsResourceCleaned(1);
					knowledge.setUpdatedTime(LocalDateTime.now());
					agentKnowledgeMapper.update(knowledge);
					log.info("Agent service deleted vectors for knowledge {}", id);
				}
				catch (Exception e) {
					log.error("Agent service vector deletion failed for knowledge {}: {}", id, e.getMessage());
					// isResourceCleaned stays 0, scheduled task will clean up
				}
			}
			else {
				// 发布删除事件，触发异步的本地文件清理和向量数据删除
				eventPublisher.publishEvent(new AgentKnowledgeDeletionEvent(this, id));
			}
			return true;
		}
		return false;
	}

	@Override
	public PageResult<AgentKnowledgeVO> queryByConditionsWithPage(AgentKnowledgeQueryDTO queryDTO) {
		// 计算分页偏移量
		int offset = (queryDTO.getPageNum() - 1) * queryDTO.getPageSize();

		// 查询总记录数
		Long total = agentKnowledgeMapper.countByConditions(queryDTO);

		// 分页查询数据列表
		List<AgentKnowledge> dataList = agentKnowledgeMapper.selectByConditionsWithPage(queryDTO, offset);
		// 转换为视图对象列表
		List<AgentKnowledgeVO> dataListVO = dataList.stream().map(agentKnowledgeConverter::toVo).toList();

		// 组装分页结果
		PageResult<AgentKnowledgeVO> pageResult = new PageResult<>();
		pageResult.setData(dataListVO);
		pageResult.setTotal(total);
		pageResult.setPageNum(queryDTO.getPageNum());
		pageResult.setPageSize(queryDTO.getPageSize());
		pageResult.calculateTotalPages();

		return pageResult;
	}

	@Override
	public AgentKnowledgeVO updateKnowledgeRecallStatus(Integer id, Boolean recalled) {
		// 查询知识记录
		AgentKnowledge knowledge = agentKnowledgeMapper.selectById(id);
		if (knowledge == null) {
			throw new RuntimeException("Knowledge not found.");
		}

		// 更新召回状态：控制该知识是否参与 RAG 检索
		knowledge.setIsRecall(recalled ? 1 : 0);

		// 持久化到数据库
		boolean res = agentKnowledgeMapper.update(knowledge) > 0;
		if (!res) {
			log.error("Failed to update knowledge with id: {}", knowledge.getId());
			throw new RuntimeException("Failed to update knowledge in database.");
		}
		return agentKnowledgeConverter.toVo(knowledge);
	}

	@Override
	@Transactional
	public void retryEmbedding(Integer id) {
		// 查询知识记录
		AgentKnowledge knowledge = agentKnowledgeMapper.selectById(id);
		// 如果当前正在处理中，不允许重试
		if (knowledge.getEmbeddingStatus().equals(EmbeddingStatus.PROCESSING)) {
			throw new RuntimeException("BusinessKnowledge is processing, please wait.");
		}

		// 非召回状态的知识不处理
		if (knowledge.getIsRecall() == null || knowledge.getIsRecall() == 0) {
			throw new RuntimeException("BusinessKnowledge is not recalled, please recall it first.");
		}

		// 重置嵌入状态为 PENDING，清空错误信息
		// 立刻给用户反馈"已变成处理中"
		knowledge.setEmbeddingStatus(EmbeddingStatus.PENDING);
		knowledge.setErrorMsg("");
		agentKnowledgeMapper.update(knowledge);

		if (agentServiceEnabled) {
			// 委托给 Python Agent 服务执行嵌入
			try {
				knowledge.setEmbeddingStatus(EmbeddingStatus.PROCESSING);
				agentKnowledgeMapper.update(knowledge);

				Map<String, Object> request = buildEmbedRequest(knowledge);
				String result = knowledgeEmbeddingClient.embed(request);
				if (result != null) {
					knowledge.setEmbeddingStatus(EmbeddingStatus.COMPLETED);
					knowledge.setErrorMsg(null);
				}
				else {
					knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
					knowledge.setErrorMsg("Agent service embedding returned null");
				}
				agentKnowledgeMapper.update(knowledge);
				log.info("Retry embedding via Agent service completed for knowledgeId: {}", id);
			}
			catch (Exception e) {
				log.error("Agent service retry embedding failed for knowledge {}: {}", id, e.getMessage());
				knowledge.setEmbeddingStatus(EmbeddingStatus.FAILED);
				knowledge.setErrorMsg(e.getMessage());
				agentKnowledgeMapper.update(knowledge);
			}
		}
		else {
			// 重新发布嵌入事件以触发本地向量化处理
			eventPublisher.publishEvent(
					new AgentKnowledgeEmbeddingEvent(this, knowledge.getId(), knowledge.getSplitterType()));
			log.info("Retry embedding for knowledgeId: {}, splitterType: {}", id, knowledge.getSplitterType());
		}
	}

	/**
	 * 构建嵌入请求体，用于调用 Python Agent 服务。
	 *
	 * @param knowledge 知识实体
	 * @return 请求体 Map
	 */
	private Map<String, Object> buildEmbedRequest(AgentKnowledge knowledge) {
		Map<String, Object> request = new HashMap<>();
		request.put("knowledgeId", knowledge.getId());
		request.put("agentId", knowledge.getAgentId());
		request.put("type", knowledge.getType() != null ? knowledge.getType().getCode() : null);
		request.put("title", knowledge.getTitle());
		request.put("question", knowledge.getQuestion());
		request.put("content", knowledge.getContent());
		request.put("filePath", knowledge.getFilePath());
		request.put("splitterType", knowledge.getSplitterType());
		return request;
	}

	/**
	 * 构建删除向量请求体，用于调用 Python Agent 服务。
	 *
	 * @param knowledge 知识实体
	 * @return 请求体 Map
	 */
	private Map<String, Object> buildDeleteVectorRequest(AgentKnowledge knowledge) {
		Map<String, Object> request = new HashMap<>();
		request.put("knowledgeId", knowledge.getId());
		request.put("agentId", knowledge.getAgentId());
		return request;
	}

}
