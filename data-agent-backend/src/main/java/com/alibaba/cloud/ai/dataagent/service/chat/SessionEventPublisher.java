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

import com.alibaba.cloud.ai.dataagent.vo.SessionUpdateEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.core.publisher.SignalType;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 会话事件发布器（SSE 流管理）
 *
 * <p>负责管理 Server-Sent Event（SSE）流，将会话更新事件（如标题变更）
 * 实时推送到前端。每个智能体（Agent）对应一个共享的 Sink，
 * 多个前端连接共享同一个 Sink 实例。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，chat 子模块</p>
 *
 * <p>核心机制：
 * <ul>
 *   <li>使用 {@link Sinks.Many} 作为事件源，支持多订阅者广播</li>
 *   <li>每个 Agent 分配一个 {@link AgentSessionSink}，内部维护订阅者计数</li>
 *   <li>每隔 2 秒发送心跳事件，防止连接超时断开</li>
 *   <li>当所有订阅者断开后自动清理 Sink 资源</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
public class SessionEventPublisher {

	/**
	 * AgentSessionSink 映射表：key 为 agentId，value 为对应的 Sink 实例
	 * 使用 ConcurrentHashMap 保证并发安全
	 */
	private final Map<Integer, AgentSessionSink> sinks = new ConcurrentHashMap<>();

	/**
	 * 为指定智能体注册 SSE 订阅
	 *
	 * <p>每个智能体共享一个 Sink，多个连接复用同一个 Sink。
	 * 返回的 Flux 包含两部分：
	 * <ul>
	 *   <li>心跳事件：每 2 秒发送一次，防止 SSE 连接超时</li>
	 *   <li>会话更新事件：来自 Sink 的实际事件数据</li>
	 * </ul>
	 * 订阅终止时会自动清理资源。
	 * </p>
	 *
	 * @param agentId 智能体ID
	 * @return SSE 事件流
	 */
	public Flux<ServerSentEvent<SessionUpdateEvent>> register(Integer agentId) {
		// 如果该 Agent 还没有 Sink，则创建一个新的（多个连接共享同一个 Sink）
		AgentSessionSink sink = sinks.computeIfAbsent(agentId, id -> new AgentSessionSink());

		// 每 2 秒发送一条心跳消息，防止 SSE 连接超时断开
		Flux<ServerSentEvent<SessionUpdateEvent>> heartbeat = Flux.interval(Duration.ofSeconds(2))
			.map(i -> ServerSentEvent.<SessionUpdateEvent>builder().comment("heartbeat").build());

		// 订阅者计数 +1
		sink.increment();
		log.debug("Registered subscriber for agent {}, current count: {}", agentId, sink.subscribers.get());

		// 合并心跳流和事件流，订阅终止时执行清理
		return Flux.merge(heartbeat, sink.sink.asFlux()).doFinally(signalType -> cleanup(agentId, sink, signalType));
	}

	/**
	 * 发布会话标题更新事件
	 *
	 * <p>将标题更新事件推送到指定 Agent 的所有订阅者。</p>
	 *
	 * @param agentId    智能体ID
	 * @param sessionId  会话ID
	 * @param title      新的会话标题
	 */
	public void publishTitleUpdated(Integer agentId, String sessionId, String title) {
		if (agentId == null) {
			return;
		}
		// 构造会话更新事件
		SessionUpdateEvent event = SessionUpdateEvent.titleUpdated(sessionId, title);
		AgentSessionSink sink = sinks.get(agentId);
		if (sink == null) {
			log.debug("No active subscribers for agent {}, skip pushing session title update", agentId);
			return;
		}
		// 尝试发送事件到 Sink
		Sinks.EmitResult result = sink.sink.tryEmitNext(ServerSentEvent.builder(event).event(event.getType()).build());
		if (result.isFailure()) {
			log.warn("Failed to emit session title update for agent {}, session {}, reason {}", agentId, sessionId,
					result);
		}
	}

	/**
	 * 清理订阅资源
	 *
	 * <p>当最后一个订阅者断开时，移除 Sink 并完成事件流。</p>
	 *
	 * <p>使用 {@code sinks.remove(key, value)} 而非直接 {@code remove(key)}，
	 * 防止并发场景下误移除非预期的 Sink 实例。</p>
	 *
	 * @param agentId 智能体ID
	 * @param sink    对应的 Sink 实例
	 * @param signalType  信号类型
	 */
	private void cleanup(Integer agentId, AgentSessionSink sink, SignalType signalType) {
		int current = sink.decrement();
		log.debug("Cleanup called for agent {}, signal: {}, remaining subscribers: {}", agentId, signalType, current);
		if (current <= 0) {
			// 使用 remove(key, value) 确保只移除当前的 sink 实例，防止并发问题
			if (sinks.remove(agentId, sink)) {
				sink.sink.tryEmitComplete();
				log.debug("Removed session update sink for agent {}", agentId);
			}
		}
	}

	/**
	 * Agent 级别的会话事件 Sink 封装
	 *
	 * <p>每个 Agent 对应一个 Sink 实例，内部维护当前活跃订阅者数量。
	 * 使用 {@link Sinks.Many} 支持多订阅者广播，采用 {@link reactor.core.publisher.Sinks.EmitFailureHandler}
	 * 的缓冲策略应对背压问题。</p>
	 */
	private static class AgentSessionSink {

		/** 当前活跃订阅者计数器 */
		private final AtomicInteger subscribers = new AtomicInteger(0);

		/** 多播事件 Sink，支持背压缓冲 */
		private final Sinks.Many<ServerSentEvent<SessionUpdateEvent>> sink = Sinks.many()
			.multicast()
			.onBackpressureBuffer();

		/** 订阅者计数 +1 */
		private void increment() {
			subscribers.incrementAndGet();
		}

		/** 订阅者计数 -1，返回剩余数量 */
		private int decrement() {
			return subscribers.decrementAndGet();
		}

	}

}
