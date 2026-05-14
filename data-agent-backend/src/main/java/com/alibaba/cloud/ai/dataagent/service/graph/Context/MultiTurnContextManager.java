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
package com.alibaba.cloud.ai.dataagent.service.graph.Context;

import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 多轮对话上下文管理器（Multi-Turn Context Manager）。
 * <p>
 * 负责管理每个会话线程的历史对话记录，包括用户提问和对应的 AI 执行计划。
 * 通过维护一个基于 {@link ArrayDeque} 的滑动窗口，确保上下文长度不会无限增长。
 * <p>
 * 核心功能：
 * <ul>
 *   <li>开启新轮对话并记录用户问题</li>
 *   <li>追加流式输出的计划内容</li>
 *   <li>结束本轮对话并归档到历史记录</li>
 *   <li>构建格式化上下文字符串用于提示词注入</li>
 *   <li>支持丢弃当前待处理对话和重启上一轮对话</li>
 * </ul>
 * <p>
 * 在项目中的位置：被 {@link GraphServiceImpl} 在流式处理流程中调用，
 * 用于动态构建多轮对话上下文，以支持大语言模型的长程记忆能力。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
@Slf4j
@Component
@AllArgsConstructor
public class MultiTurnContextManager {

	/**
	 * 系统配置属性，包含对话历史最大长度等参数。
	 */
	private final DataAgentProperties properties;

	// todo：未来考虑引入持久化存储机制，以支持跨 JVM 会话的上下文恢复

	/**
	 * 每个线程的对话历史记录，key 为 threadId，value 为按时间排序的对话轮次队列。
	 * 使用 ConcurrentHashMap 保证多线程安全。
	 */
	private final Map<String, Deque<ConversationTurn>> history = new ConcurrentHashMap<>();

	/**
	 * 每个线程的待处理对话（尚未完成本轮输出的临时记录），key 为 threadId。
	 * 用于暂存当前轮用户提问和正在流式输出的计划内容。
	 */
	private final Map<String, PendingTurn> pendingTurns = new ConcurrentHashMap<>();

	/**
	 * 开始一个新的对话轮次，记录用户的最新提问。
	 * <p>
	 * 当用户发起新问题时调用，创建对应的 PendingTurn 用于暂存后续流式输出的计划内容。
	 *
	 * @param threadId    当前对话线程的唯一标识
	 * @param userQuestion 用户本次提问的内容
	 */
	public void beginTurn(String threadId, String userQuestion) {
		if (StringUtils.isAnyBlank(threadId, userQuestion)) {
			return;
		}
		log.info("Beginning turn for thread: {}", threadId);
		pendingTurns.put(threadId, new PendingTurn(userQuestion.trim()));
	}

	/**
	 * 为当前对话轮次追加流式输出的计划内容片段。
	 * <p>
	 * 在 Planner 节点逐块输出计划时被调用，将分散的输出片段拼接为完整的计划文本。
	 *
	 * @param threadId 当前对话线程的唯一标识
	 * @param chunk    Planner 节点输出的文本片段
	 */
	public void appendPlannerChunk(String threadId, String chunk) {
		if (StringUtils.isAnyBlank(threadId, chunk)) {
			return;
		}
		PendingTurn pending = pendingTurns.get(threadId);
		if (pending != null) {
			pending.planBuilder.append(chunk);
		}
	}

	/**
	 * 结束当前对话轮次，将已完成的计划归档到历史记录中。
	 * <p>
	 * 当对话正常完成时被调用，如果本轮没有有效的计划输出则跳过归档。
	 * 归档时会根据配置的 {@code maxturnhistory} 限制历史记录长度，超出部分从队首移除。
	 *
	 * @param threadId 当前对话线程的唯一标识
	 */
	public void finishTurn(String threadId) {
		PendingTurn pending = pendingTurns.remove(threadId);
		if (pending == null) {
			log.debug("No pending turn found for thread: {}, skipping finish", threadId);
			return;
		}
		String plan = StringUtils.trimToEmpty(pending.planBuilder.toString());
		if (StringUtils.isBlank(plan)) {
			log.debug("No planner output recorded for thread {}, skipping history update", threadId);
			return;
		}

		// 根据配置的最大计划长度进行截断
		String trimmedPlan = StringUtils.abbreviate(plan, properties.getMaxplanlength());
		// 获取或创建该线程的对话历史队列
		Deque<ConversationTurn> deque = history.computeIfAbsent(threadId, k -> new ArrayDeque<>());
		// 使用 synchronized 保证对同一线程队列的并发操作安全
		synchronized (deque) {
			// 当队列已满时，移除最早的历史记录
			while (deque.size() >= properties.getMaxturnhistory()) {
				deque.pollFirst();
			}
			// 将本轮对话加入队尾
			deque.addLast(new ConversationTurn(pending.userQuestion, trimmedPlan));
		}
	}

	/**
	 * 丢弃指定线程的当前待处理对话，不影响已归档的历史记录。
	 * <p>
	 * 通常在流式处理被中断或取消时调用，用于清理未完成的状态。
	 *
	 * @param threadId 当前对话线程的唯一标识
	 */
	public void discardPending(String threadId) {
		PendingTurn removed = pendingTurns.remove(threadId);
		if (removed != null) {
			log.info("Discarded pending turn for thread: {}", threadId);
		}
	}

	/**
	 * 重启指定线程的最后一轮对话，以便用户修正后的重新执行。
	 * <p>
	 * 当用户拒绝执行计划并提交反馈时调用：移除已归档的最后一轮，
	 * 并将其用户提问重新放入待处理队列中，等待接收新的计划输出。
	 *
	 * @param threadId 当前对话线程的唯一标识
	 */
	public void restartLastTurn(String threadId) {
		log.info("Restarting last turn for thread: {}", threadId);
		Deque<ConversationTurn> deque = history.get(threadId);
		if (deque == null || deque.isEmpty()) {
			log.debug("No history found for thread: {}, skipping restart", threadId);
			return;
		}
		ConversationTurn lastTurn;
		// 加锁保证对队列末尾操作的原子性
		synchronized (deque) {
			lastTurn = deque.pollLast();
		}
		if (lastTurn != null) {
			// 将上一轮的用户提问重新放入待处理队列
			pendingTurns.put(threadId, new PendingTurn(lastTurn.userQuestion()));
		}
	}

	/**
	 * 构建多轮对话上下文字符串，供提示词注入使用。
	 * <p>
	 * 返回格式化的历史对话记录，每轮包含用户提问和对应的 AI 计划输出。
	 * 如果没有历史记录，返回占位字符串"（无）"。
	 *
	 * @param threadId 当前对话线程的唯一标识
	 * @return 格式化的多轮对话上下文字符串
	 */
	public String buildContext(String threadId) {
		Deque<ConversationTurn> deque = history.get(threadId);
		if (deque == null || deque.isEmpty()) {
			log.debug("No context history for thread: {}", threadId);
			return "(无)";
		}
		log.debug("Building context for thread: {} with {} turns", threadId, deque.size());
		// 将历史记录按格式 "用户: xxx\nAI计划: yyy" 拼接返回
		return deque.stream()
			.map(turn -> "用户: " + turn.userQuestion() + "\nAI计划: " + turn.plan())
			.collect(Collectors.joining("\n"));
	}

	/**
	 * 对话轮次记录，用于存储单轮对话的用户提问和 AI 计划输出。
	 */
	private record ConversationTurn(String userQuestion, String plan) {
	}

	/**
	 * 待处理对话轮次，包含用户提问和正在流式拼接的计划内容。
	 */
	private static class PendingTurn {

		/**
		 * 用户本轮提问内容。
		 */
		private final String userQuestion;

		/**
		 * 正在流式输出的计划内容构建器，用于逐块拼接完整的计划文本。
		 */
		private final StringBuilder planBuilder = new StringBuilder();

		private PendingTurn(String userQuestion) {
			this.userQuestion = userQuestion;
		}

	}

}
