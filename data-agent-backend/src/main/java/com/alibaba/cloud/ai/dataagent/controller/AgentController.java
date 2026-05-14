package com.alibaba.cloud.ai.dataagent.controller;

import com.alibaba.cloud.ai.dataagent.entity.Agent;
import com.alibaba.cloud.ai.dataagent.service.agent.AgentService;
import com.alibaba.cloud.ai.dataagent.vo.ApiKeyResponse;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Agent管理控制器
 *
 * 模块职责：提供对Agent的CRUD操作以及API Key管理功能
 * 依赖关系：依赖AgentService处理业务逻辑
 * 实现思路：RESTful风格API设计，统一错误处理
 */
@Slf4j
@RestController
@RequestMapping("/api/agent")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class AgentController {

	private final AgentService agentService;

	/**
	 * 获取Agent列表
	 *
	 * @param status 筛选状态，可选参数
	 * @param keyword 搜索关键字，可选参数，优先级高于status
	 * @return Agent对象列表
	 */
	@GetMapping("/list")
	public List<Agent> list(@RequestParam(value = "status", required = false) String status,
			@RequestParam(value = "keyword", required = false) String keyword) {
		log.info("Listing agents - status: {}, keyword: {}", status, keyword);
		List<Agent> result;
		if (StringUtils.isNotBlank(keyword)) {
			result = agentService.search(keyword);
		}
		else if (StringUtils.isNotBlank(status)) {
			result = agentService.findByStatus(status);
		}
		else {
			result = agentService.findAll();
		}
		log.info("Found {} agents", result.size());
		return result;
	}

	/**
	 * 根据ID获取Agent详情
	 *
	 * @param id Agent主键ID
	 * @return Agent对象
	 */
	@GetMapping("/{id}")
	public Agent get(@PathVariable Long id) {
		log.info("Getting agent by id: {}", id);
		return checkAgentExists(id);
	}

	/**
	 * 创建Agent
	 *
	 * @param agent Agent对象
	 * @return 保存后的Agent对象
	 */
	@PostMapping
	public Agent create(@RequestBody Agent agent) {
		log.info("Creating agent: {}", agent.getName());
		if (StringUtils.isBlank(agent.getStatus())) {
			agent.setStatus("draft");
		}
		Agent saved = agentService.save(agent);
		log.info("Created agent with id: {}", saved.getId());
		return saved;
	}

	/**
	 * 更新Agent
	 *
	 * @param id Agent主键ID
	 * @param agent 更新后的Agent对象
	 * @return 保存后的Agent对象
	 */
	@PutMapping("/{id}")
	public Agent update(@PathVariable Long id, @RequestBody Agent agent) {
		log.info("Updating agent: {}", id);
		checkAgentExists(id);
		agent.setId(id);
		return agentService.save(agent);
	}

	/**
	 * 删除Agent
	 *
	 * @param id Agent主键ID
	 */
	@DeleteMapping("/{id}")
	public void delete(@PathVariable Long id) {
		log.info("Deleting agent: {}", id);
		checkAgentExists(id);
		agentService.deleteById(id);
		log.info("Deleted agent: {}", id);
	}

	/**
	 * 发布Agent
	 *
	 * @param id Agent主键ID
	 * @return 更新后的Agent对象
	 */
	@PostMapping("/{id}/publish")
	public Agent publish(@PathVariable Long id) {
		log.info("Publishing agent: {}", id);
		Agent agent = checkAgentExists(id);
		agent.setStatus("published");
		return agentService.save(agent);
	}

	/**
	 * 下线Agent
	 *
	 * @param id Agent主键ID
	 * @return 更新后的Agent对象
	 */
	@PostMapping("/{id}/offline")
	public Agent offline(@PathVariable Long id) {
		log.info("Taking agent offline: {}", id);
		Agent agent = checkAgentExists(id);
		agent.setStatus("offline");
		return agentService.save(agent);
	}

	/**
	 * 获取Agent的API Key（脱敏）
	 *
	 * @param id Agent主键ID
	 * @return 包含脱敏API Key和启用状态的ApiResponse
	 */
	@GetMapping("/{id}/api-key")
	public ApiResponse<ApiKeyResponse> getApiKey(@PathVariable Long id) {
		log.info("Getting API key for agent: {}", id);
		Agent agent = checkAgentExists(id);
		String masked = agentService.getApiKeyMasked(id);
		return buildApiKeyResponse(masked, agent.getApiKeyEnabled(), "获取API Key成功");
	}

	/**
	 * 生成新的API Key
	 *
	 * @param id Agent主键ID
	 * @return 包含新API Key和启用状态的ApiResponse
	 */
	@PostMapping("/{id}/api-key/generate")
	public ApiResponse<ApiKeyResponse> generateApiKey(@PathVariable Long id) {
		log.info("Generating API key for agent: {}", id);
		checkAgentExists(id);
		Agent agent = agentService.generateApiKey(id);
		return buildApiKeyResponse(agent.getApiKey(), agent.getApiKeyEnabled(), "生成API Key成功");
	}

	/**
	 * 重置Agent的API Key
	 *
	 * @param id Agent主键ID
	 * @return 包含新API Key和启用状态的ApiResponse
	 */
	@PostMapping("/{id}/api-key/reset")
	public ApiResponse<ApiKeyResponse> resetApiKey(@PathVariable Long id) {
		log.info("Resetting API key for agent: {}", id);
		checkAgentExists(id);
		Agent agent = agentService.resetApiKey(id);
		return buildApiKeyResponse(agent.getApiKey(), agent.getApiKeyEnabled(), "重置API Key成功");
	}

	/**
	 * 删除Agent的API Key
	 *
	 * @param id Agent主键ID
	 * @return 包含API Key删除状态的ApiResponse
	 */
	@DeleteMapping("/{id}/api-key")
	public ApiResponse<ApiKeyResponse> deleteApiKey(@PathVariable Long id) {
		log.info("Deleting API key for agent: {}", id);
		checkAgentExists(id);
		Agent agent = agentService.deleteApiKey(id);
		return buildApiKeyResponse(agent.getApiKey(), agent.getApiKeyEnabled(), "删除API Key成功");
	}

	/**
	 * 启用/禁用Agent的API Key
	 *
	 * @param id Agent主键ID
	 * @param enabled 是否启用API Key
	 * @return 包含更新后API Key状态的ApiResponse
	 */
	@PostMapping("/{id}/api-key/enable")
	public ApiResponse<ApiKeyResponse> toggleApiKey(@PathVariable Long id, @RequestParam("enabled") boolean enabled) {
		log.info("Toggling API key for agent: {}, enabled: {}", id, enabled);
		checkAgentExists(id);
		Agent agent = agentService.toggleApiKey(id, enabled);
		return buildApiKeyResponse(agent.getApiKey() == null ? null : "****", agent.getApiKeyEnabled(),
				"更新API Key状态成功");
	}

	/**
	 * 检查Agent是否存在
	 *
	 * @param id Agent主键ID
	 * @return 存在的Agent对象
	 * @throws ResponseStatusException 当Agent不存在时抛出404异常
	 */
	private Agent checkAgentExists(Long id) {
		Agent agent = agentService.findById(id);
		if (agent == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "agent with id: %d not found".formatted(id));
		}
		return agent;
	}

	/**
	 * 构建API Key响应对象
	 *
	 * @param apiKey API Key密钥
	 * @param apiKeyEnabled API Key启用状态
	 * @param message 响应消息
	 * @return ApiResponse封装的结果对象
	 */
	private ApiResponse<ApiKeyResponse> buildApiKeyResponse(String apiKey, Integer apiKeyEnabled, String message) {
		return ApiResponse.success(message, new ApiKeyResponse(apiKey, apiKeyEnabled));
	}

}