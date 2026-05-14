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
package com.alibaba.cloud.ai.dataagent.service.chat;

import com.alibaba.cloud.ai.dataagent.entity.ChatSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * 会话标题异步生成服务
 *
 * <p>通过 LLM 根据用户的第一条消息自动生成会话标题，并将结果通过 SSE 推送到前端。
 * 如果 LLM 生成失败，则使用用户消息的前 20 个字符作为兜底标题。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，chat 子模块</p>
 *
 * <p>核心逻辑：
 * <ul>
 *   <li>异步调用 LLM 生成会话标题（不超过 20 字）</li>
 *   <li>如果 LLM 返回空结果，使用前端消息内容作为兜底标题</li>
 *   <li>生成的标题统一去除换行符和引号，并截断至 20 字</li>
 *   <li>更新数据库中的会话标题并通过 SSE 推送给前端</li>
 * </ul>
 * </p>
 *
 * <p>并发控制：每个会话同时只允许一个标题生成任务在执行，通过 {@code runningTasks} 集合去重。</p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionTitleService {

	/**
	 * 默认会话标题，当会话没有自定义标题时使用
	 */
	private static final String DEFAULT_TITLE = "新会话";

	/**
	 * Python Agent 服务调用超时时间
	 */
	private static final Duration AGENT_SERVICE_TIMEOUT = Duration.ofSeconds(15);

	// 聊天会话服务，用于查询和更新会话信息
	private final ChatSessionService chatSessionService;

	// 会话事件发布器，用于推送标题更新事件到前端
	private final SessionEventPublisher sessionEventPublisher;

	// 用于异步执行标题生成任务的线程池
	@Qualifier("dbOperationExecutor")
	private final ExecutorService executorService;

	// WebClient builder，用于调用 Python Agent 服务
	@Qualifier("agentServiceWebClientBuilder")
	private final WebClient.Builder webClientBuilder;

	// 是否启用 Python Agent 服务代理
	@Value("${agent-service.enabled:false}")
	private boolean agentServiceEnabled;

	// Python Agent 服务的 base URL
	@Value("${agent-service.url:http://localhost:8000}")
	private String agentServiceUrl;

	// 当前正在运行的标题生成任务集合（按 sessionId 去重）
	private final Set<String> runningTasks = ConcurrentHashMap.newKeySet();

	/**
	 * 调度会话标题生成任务
	 *
	 * <p>如果会话已有自定义标题或已有任务在运行，则跳过不处理。
	 * 异步调用 {@link #generateAndPersist(String, String)} 方法。</p>
	 *
	 * @param sessionId  会话ID
	 * @param userMessage 用户的第一条输入消息
	 */
	public void scheduleTitleGeneration(String sessionId, String userMessage) {
		// 参数校验
		if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(userMessage)) {
			return;
		}
		// 每个会话只允许同时运行一个标题生成任务
		if (!runningTasks.add(sessionId)) {
			return;
		}
		// 异步执行标题生成
		CompletableFuture.runAsync(() -> generateAndPersist(sessionId, userMessage), executorService)
			.whenComplete((unused, throwable) -> runningTasks.remove(sessionId));
	}

	/**
	 * 执行标题生成并持久化
	 *
	 * <p>内部方法，执行以下步骤：
	 * <ol>
	 *   <li>查询会话信息，如果不存在则跳过</li>
	 *   <li>检查会话是否已有自定义标题，有则跳过</li>
	 *   <li>调用 LLM 根据用户消息生成标题</li>
	 *   <li>如果 LLM 失败，使用前端消息作为兜底标题</li>
	 *   <li>规范化标题后更新数据库并推送事件</li>
	 * </ol>
	 * </p>
	 *
	 * @param sessionId  会话ID
	 * @param userMessage 用户的第一条输入消息
	 */
	private void generateAndPersist(String sessionId, String userMessage) {
		try {
			ChatSession session = chatSessionService.findBySessionId(sessionId);
			if (session == null) {
				log.warn("Session {} not found when generating title", sessionId);
				return;
			}
			// 如果会话已有自定义标题（非默认标题），则跳过生成
			if (hasCustomTitle(session)) {
				log.debug("Session {} already has custom title, skip generating", sessionId);
				return;
			}

			// 调用 LLM 生成标题
			String title = requestSummary(userMessage);
			// LLM 生成失败时使用前端消息作为兜底
			if (!StringUtils.hasText(title)) {
				title = fallbackTitle(userMessage);
			}
			// 规范化标题（去除换行符、引号，截断至 20 字）
			title = normalizeTitle(title);
			if (!StringUtils.hasText(title)) {
				log.warn("LLM returned empty title for session {}", sessionId);
				return;
			}

			// 更新数据库中的会话标题
			chatSessionService.renameSession(sessionId, title);
			// 通过 SSE 推送标题更新事件到前端
			sessionEventPublisher.publishTitleUpdated(session.getAgentId(), sessionId, title);
			log.info("Generated session title '{}' for session {}", title, sessionId);
		}
		catch (Exception ex) {
			log.error("Failed to generate session title for session {}: {}", sessionId, ex.getMessage());
		}
	}

	/**
	 * 检查会话是否已有自定义标题
	 *
	 * @param session 会话实体
	 * @return true 如果会话已有非默认的自定义标题
	 */
	private boolean hasCustomTitle(ChatSession session) {
		return StringUtils.hasText(session.getTitle()) && !DEFAULT_TITLE.equals(session.getTitle());
	}

	/**
	 * 调用 Python Agent 服务根据用户输入生成会话标题
	 *
	 * @param userMessage 用户的第一条输入消息
	 * @return 生成的标题，失败时返回 null
	 */
	private String requestSummary(String userMessage) {
		String agentTitle = requestSummaryFromAgent(userMessage);
		if (StringUtils.hasText(agentTitle)) {
			return agentTitle;
		}
		log.warn("Python Agent service returned empty title");
		return null;
	}

	/**
	 * 调用 Python Agent 服务生成会话标题
	 *
	 * <p>POST /agent/generate-title with JSON body containing the user message.</p>
	 *
	 * @param userMessage 用户的第一条输入消息
	 * @return 生成的标题，失败时返回 null
	 */
	private String requestSummaryFromAgent(String userMessage) {
		try {
			WebClient client = webClientBuilder.baseUrl(agentServiceUrl).build();
			Map<String, Object> requestBody = Map.of("message", userMessage);
			String response = client.post()
				.uri("/api/agent/generate-title")
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(requestBody)
				.retrieve()
				.bodyToMono(String.class)
				.timeout(AGENT_SERVICE_TIMEOUT)
				.block();
			log.debug("Python Agent service returned title: {}", response);
			return response;
		}
		catch (Exception ex) {
			log.warn("Python Agent service title generation failed: {}", ex.getMessage());
			return null;
		}
	}

	/**
	 * 规范化生成的标题
	 *
	 * <p>去除换行符、反引号等特殊字符，并截断至最多 20 个字符。</p>
	 *
	 * @param raw 原始标题字符串
	 * @return 规范化后的标题，如果为空则返回 null
	 */
	private String normalizeTitle(String raw) {
		if (!StringUtils.hasText(raw)) {
			return null;
		}
		// 去除换行符和引号
		String sanitized = raw.replaceAll("[\\r\\n]+", " ").replaceAll("[\\u201C\\u201D\\u2018\\u2019\"]+", "").trim();
		// 截断至最多 20 个字符
		if (sanitized.length() > 20) {
			sanitized = sanitized.substring(0, 20);
		}
		return sanitized;
	}

	/**
	 * 生成兜底标题（当 LLM 生成失败时使用）
	 *
	 * <p>取用户消息的第一行内容，截取前 20 个字符作为标题。</p>
	 *
	 * @param userMessage 用户输入消息
	 * @return 兜底标题，如果消息为空则返回默认标题"新会话"
	 */
	private String fallbackTitle(String userMessage) {
		// 取第一行内容
		String text = userMessage.replaceAll("\\s+", " ").trim();
		// 截断至最多 20 个字符
		if (text.length() > 20) {
			text = text.substring(0, 20);
		}
		return StringUtils.hasText(text) ? text : DEFAULT_TITLE;
	}

}
