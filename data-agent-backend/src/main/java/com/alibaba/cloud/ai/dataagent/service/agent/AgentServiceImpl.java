package com.alibaba.cloud.ai.dataagent.service.agent;

import com.alibaba.cloud.ai.dataagent.entity.Agent;
import com.alibaba.cloud.ai.dataagent.mapper.AgentMapper;
import com.alibaba.cloud.ai.dataagent.service.file.FileStorageService;
import com.alibaba.cloud.ai.dataagent.service.knowledge.KnowledgeEmbeddingClient;
import com.alibaba.cloud.ai.dataagent.util.ApiKeyUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能体服务实现类
 *
 * 模块职责：提供智能体的完整生命周期管理，包括增删改查、API Key管理、
 *          头像文件管理和向量数据的关联清理。
 *
 * 核心功能：
 * - 智能体CRUD操作：创建、查询、更新、删除智能体
 * - API Key管理：生成、重置、删除、启用/禁用API Key
 * - 关联数据清理：删除智能体时同步清理向量数据和头像文件
 *
 * 依赖关系：
 * - AgentMapper：智能体数据库访问层
 * - KnowledgeEmbeddingClient：Python Agent 服务知识嵌入客户端，用于向量数据清理
 * - FileStorageService：文件存储服务，用于管理智能体头像文件
 * - ApiKeyUtil：API Key生成和脱敏工具类
 */
@Slf4j
@Service
public class AgentServiceImpl implements AgentService {

	// 智能体数据库访问层
	private final AgentMapper agentMapper;

	// Python Agent 服务的知识嵌入客户端，用于向量数据清理
	private final KnowledgeEmbeddingClient knowledgeEmbeddingClient;

	// 文件存储服务，用于管理智能体头像等文件
	private final FileStorageService fileStorageService;

	// 是否启用 Python Agent 服务代理
	@Value("${agent-service.enabled:false}")
	private boolean agentServiceEnabled;

	public AgentServiceImpl(AgentMapper agentMapper, KnowledgeEmbeddingClient knowledgeEmbeddingClient,
			FileStorageService fileStorageService) {
		this.agentMapper = agentMapper;
		this.knowledgeEmbeddingClient = knowledgeEmbeddingClient;
		this.fileStorageService = fileStorageService;
	}

	/**
	 * 获取所有智能体列表
	 *
	 * @return 全部智能体列表
	 */
	@Override
	public List<Agent> findAll() {
		log.info("Finding all agents");
		List<Agent> agents = agentMapper.findAll();
		log.debug("Found {} agents", agents.size());
		return agents;
	}

	/**
	 * 根据ID获取智能体详情
	 *
	 * @param id 智能体ID
	 * @return 智能体实体，未找到时返回 null
	 */
	@Override
	public Agent findById(Long id) {
		log.debug("Finding agent by id: {}", id);
		return agentMapper.findById(id);
	}

	/**
	 * 按状态查询智能体列表
	 *
	 * @param status 智能体状态，如 "published"、"draft" 等
	 * @return 符合条件的智能体列表
	 */
	@Override
	public List<Agent> findByStatus(String status) {
		log.info("Finding agents by status: {}", status);
		List<Agent> agents = agentMapper.findByStatus(status);
		log.debug("Found {} agents with status: {}", agents.size(), status);
		return agents;
	}

	/**
	 * 根据关键字搜索智能体
	 *
	 * <p>通过 MyBatis Mapper 执行模糊搜索。</p>
	 *
	 * @param keyword 搜索关键字
	 * @return 匹配到的智能体列表
	 */
	@Override
	public List<Agent> search(String keyword) {
		log.info("Searching agents by keyword: {}", keyword);
		List<Agent> agents = agentMapper.searchByKeyword(keyword);
		log.debug("Found {} agents matching keyword: {}", agents.size(), keyword);
		return agents;
	}

	/**
	 * 保存（创建或更新）智能体
	 *
	 * <p>操作逻辑：
	 * <ul>
	 *   <li>如果 id 为 null，执行新增操作：设置创建时间和更新时间，初始化 API Key 状态为禁用</li>
	 *   <li>如果 id 不为 null，执行更新操作：只更新更新时间</li>
	 * </ul>
	 * </p>
	 *
	 * @param agent 智能体实体
	 * @return 保存后的智能体实体
	 */
	@Override
	public Agent save(Agent agent) {
		log.info("Saving agent: id={}, name={}", agent.getId(), agent.getName());
		LocalDateTime now = LocalDateTime.now();

		if (agent.getId() == null) {
			// 新增操作：设置创建时间和更新时间
			agent.setCreateTime(now);
			agent.setUpdateTime(now);
			// 默认禁用 API Key
			if (agent.getApiKeyEnabled() == null) {
				agent.setApiKeyEnabled(0);
			}
			agentMapper.insert(agent);
		}
		else {
			// 更新操作：只更新更新时间
			agent.setUpdateTime(now);
			if (agent.getApiKeyEnabled() == null) {
				agent.setApiKeyEnabled(0);
			}
			agentMapper.updateById(agent);
		}

		log.info("Saved agent: id={}", agent.getId());
		return agent;
	}

	/**
	 * 根据ID删除智能体
	 *
	 * <p>删除操作包含以下步骤：
	 * <ol>
	 *   <li>获取头像文件路径用于后续清理</li>
	 *   <li>从数据库中删除智能体记录</li>
	 *   <li>清理关联的向量数据（失败不影响主流程）</li>
	 *   <li>清理头像文件（失败不影响主流程）</li>
	 * </ol>
	 * </p>
	 *
	 * @param id 要删除的智能体ID
	 */
	@Override
	public void deleteById(Long id) {
		try {
			// 获取头像信息用于文件清理
			Agent existing = agentMapper.findById(id);
			String avatar = existing != null ? existing.getAvatar() : null;

			// 删除数据库中的智能体记录
			agentMapper.deleteById(id);

			// 清理关联的向量数据（向量删除失败不影响主流程）
			if (agentServiceEnabled) {
				try {
					Map<String, Object> request = new HashMap<>();
					request.put("agentId", id);
					knowledgeEmbeddingClient.deleteVector(request);
					log.info("Successfully deleted vector data for agent: {}", id);
				}
				catch (Exception vectorException) {
					log.warn("Failed to delete vector data for agent: {}, error: {}", id, vectorException.getMessage());
					// 向量数据删除失败不影响主流程
				}
			}

			// 清理头像文件
			try {
				if (avatar != null && !avatar.isBlank()) {
					fileStorageService.deleteFile(avatar);
					log.info("Successfully deleted avatar file: {} for agent: {}", avatar, id);
				}
			}
			catch (Exception avatarEx) {
				log.warn("Failed to cleanup avatar file: {} for agent: {}, error: {}", avatar, id,
						avatarEx.getMessage());
			}

			log.info("Successfully deleted agent: {}", id);
		}
		catch (Exception e) {
			log.error("Failed to delete agent: {}", id, e);
			throw e;
		}
	}

	/**
	 * 为智能体生成新的 API Key
	 *
	 * <p>生成新的 API Key 并启用，将旧 Key 覆盖。</p>
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	@Override
	public Agent generateApiKey(Long id) {
		log.info("Generating API key for agent: {}", id);
		Agent agent = requireAgent(id);
		// 生成新的 API Key
		String apiKey = ApiKeyUtil.generate();
		// 更新数据库：存储新的 Key 并设置为启用状态
		agentMapper.updateApiKey(id, apiKey, 1);
		agent.setApiKey(apiKey);
		agent.setApiKeyEnabled(1);
		log.info("Generated API key for agent: {}", id);
		return agent;
	}

	/**
	 * 重置智能体的 API Key
	 *
	 * <p>内部调用 {@link #generateApiKey(Long)} 方法生成新的 Key。</p>
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	@Override
	public Agent resetApiKey(Long id) {
		return generateApiKey(id);
	}

	/**
	 * 删除智能体的 API Key
	 *
	 * <p>将 API Key 设置为 null 并禁用。</p>
	 *
	 * @param id 智能体ID
	 * @return 更新后的智能体实体
	 */
	@Override
	public Agent deleteApiKey(Long id) {
		log.info("Deleting API key for agent: {}", id);
		Agent agent = requireAgent(id);
		// 将 API Key 清空并禁用
		agentMapper.updateApiKey(id, null, 0);
		agent.setApiKey(null);
		agent.setApiKeyEnabled(0);
		log.info("Deleted API key for agent: {}", id);
		return agent;
	}

	/**
	 * 启用或禁用智能体的 API Key
	 *
	 * @param id     智能体ID
	 * @param enabled true 表示启用，false 表示禁用
	 * @return 更新后的智能体实体
	 */
	@Override
	public Agent toggleApiKey(Long id, boolean enabled) {
		log.info("Toggling API key for agent: {}, enabled: {}", id, enabled);
		agentMapper.toggleApiKey(id, enabled ? 1 : 0);
		Agent agent = requireAgent(id);
		agent.setApiKeyEnabled(enabled ? 1 : 0);
		return agent;
	}

	/**
	 * 获取智能体 API Key 的脱敏信息
	 *
	 * @param id 智能体ID
	 * @return 脱敏后的 API Key 字符串（如 "sk-abc123***"），如果不存在则返回 null
	 */
	@Override
	public String getApiKeyMasked(Long id) {
		Agent agent = requireAgent(id);
		String apiKey = agent.getApiKey();
		if (apiKey == null || apiKey.isBlank()) {
			return null;
		}
		return ApiKeyUtil.mask(apiKey);
	}

	/**
	 * 根据ID获取智能体，如果不存在则抛出异常
	 *
	 * @param id 智能体ID
	 * @return 智能体实体
	 * @throws IllegalArgumentException 如果智能体不存在
	 */
	private Agent requireAgent(Long id) {
		Agent agent = agentMapper.findById(id);
		if (agent == null) {
			throw new IllegalArgumentException("Agent not found: " + id);
		}
		return agent;
	}

}
