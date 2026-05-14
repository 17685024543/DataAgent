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

import com.alibaba.cloud.ai.dataagent.service.chat.SessionEventPublisher;
import com.alibaba.cloud.ai.dataagent.vo.SessionUpdateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import org.springframework.http.server.reactive.ServerHttpResponse;

/**
 * 会话事件流控制器
 *
 * <p>提供会话（Session）的服务端事件流（SSE）推送接口，用于实时推送会话更新事件，
 * 如会话列表变更、新消息到达等。</p>
 *
 * <p>请求路径: {@code /api/agent/{agentId}/sessions/stream}</p>
 *
 * <p>输出格式: Server-Sent Events (SSE) 流式事件</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.chat.SessionEventPublisher
 */
@Slf4j
@RestController
@CrossOrigin(origins = "*")
@RequestMapping("/api")
@RequiredArgsConstructor
public class SessionEventController {

	/** 会话事件发布服务，用于注册和推送会话更新事件 */
	private final SessionEventPublisher sessionEventPublisher;

	/**
	 * 订阅会话更新事件流
	 *
	 * <p>建立 SSE 长连接，实时接收指定 Agent 下会话的更新事件（如新增消息、会话状态变更等）。</p>
	 *
	 * @param agentId Agent 主键 ID
	 * @param response HTTP 响应对象，用于设置 SSE 相关头部
	 * @return Flux 流式返回 ServerSentEvent 事件序列
	 */
	@GetMapping(value = "/agent/{agentId}/sessions/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public Flux<ServerSentEvent<SessionUpdateEvent>> streamSessionUpdates(@PathVariable Integer agentId,
			ServerHttpResponse response) {
		// 设置 SSE 响应头：禁用缓存、保持长连接、允许跨域
		response.getHeaders().add("Cache-Control", "no-cache");
		response.getHeaders().add("Connection", "keep-alive");
		response.getHeaders().add("Access-Control-Allow-Origin", "*");

		log.debug("Client subscribed to session update stream for agent {}", agentId);

		// 注册到事件发布器，当有新的会话事件时通过 Flux 推送给客户端
		return sessionEventPublisher.register(agentId)
			.doFinally(
					signal -> log.debug("Session update stream finished for agent {} with signal {}", agentId, signal));
	}
}
