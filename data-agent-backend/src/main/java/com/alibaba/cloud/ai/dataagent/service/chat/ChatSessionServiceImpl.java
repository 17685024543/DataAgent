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
import com.alibaba.cloud.ai.dataagent.mapper.ChatSessionMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 聊天会话服务实现类
 *
 * <p>实现 {@link ChatSessionService} 接口，管理聊天会话的创建、查询、删除、置顶和重命名等操作。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，{@link ChatSessionService} 接口的唯一实现类</p>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>ChatSessionMapper - 聊天会话数据库访问层</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Service
@Slf4j
@AllArgsConstructor
public class ChatSessionServiceImpl implements ChatSessionService {

	// 聊天会话数据库访问层
	private final ChatSessionMapper chatSessionMapper;

	/**
	 * 根据智能体ID获取会话列表
	 *
	 * @param agentId 智能体ID
	 * @return 该智能体下的所有会话列表
	 */
	@Override
	public List<ChatSession> findByAgentId(Integer agentId) {
		return chatSessionMapper.selectByAgentId(agentId);
	}

	/**
	 * 根据会话ID查询单个会话
	 *
	 * @param sessionId 会话唯一标识
	 * @return 对应的聊天会话实体
	 */
	@Override
	public ChatSession findBySessionId(String sessionId) {
		return chatSessionMapper.selectBySessionId(sessionId);
	}

	/**
	 * 创建新的聊天会话
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>生成 UUID 作为会话唯一标识</li>
	 *   <li>如果标题为空，则使用默认标题"新会话"</li>
	 *   <li>插入数据库记录</li>
	 * </ol>
	 * </p>
	 *
	 * @param agentId 智能体ID
	 * @param title   会话标题，可为空
	 * @param userId  创建用户ID
	 * @return 新创建的会话实体
	 */
	@Override
	public ChatSession createSession(Integer agentId, String title, Long userId) {
		// 生成唯一的会话 ID
		String sessionId = UUID.randomUUID().toString();

		// 创建会话实体，标题为空时使用默认值"新会话"
		ChatSession session = new ChatSession(sessionId, agentId, title != null ? title : "新会话", "active", userId);
		chatSessionMapper.insert(session);

		log.info("Created new chat session: {} for agent: {}", sessionId, agentId);
		return session;
	}

	/**
	 * 清除智能体下的所有会话（软删除）
	 *
	 * <p>将所有关联的会话标记为已删除，并记录删除时间。</p>
	 *
	 * @param agentId 智能体ID
	 */
	@Override
	public void clearSessionsByAgentId(Integer agentId) {
		LocalDateTime now = LocalDateTime.now();
		// 执行软删除操作
		int updated = chatSessionMapper.softDeleteByAgentId(agentId, now);
		log.info("Cleared {} sessions for agent: {}", updated, agentId);
	}

	/**
	 * 更新会话的最后活动时间
	 *
	 * @param sessionId 会话唯一标识
	 */
	@Override
	public void updateSessionTime(String sessionId) {
		LocalDateTime now = LocalDateTime.now();
		chatSessionMapper.updateSessionTime(sessionId, now);
	}

	/**
	 * 置顶/取消置顶会话
	 *
	 * <p>更新会话的置顶状态和最后更新时间。</p>
	 *
	 * @param sessionId 会话唯一标识
	 * @param isPinned  true 置顶，false 取消置顶
	 */
	@Override
	public void pinSession(String sessionId, boolean isPinned) {
		LocalDateTime now = LocalDateTime.now();
		chatSessionMapper.updatePinStatus(sessionId, isPinned, now);
		log.info("Updated pin status for session: {} to: {}", sessionId, isPinned);
	}

	/**
	 * 重命名会话标题
	 *
	 * @param sessionId  会话唯一标识
	 * @param newTitle   新的会话标题
	 */
	@Override
	public void renameSession(String sessionId, String newTitle) {
		LocalDateTime now = LocalDateTime.now();
		chatSessionMapper.updateTitle(sessionId, newTitle, now);
		log.info("Renamed session: {} to: {}", sessionId, newTitle);
	}

	/**
	 * 删除单个会话（软删除）
	 *
	 * <p>将会话标记为已删除状态，并记录删除时间。</p>
	 *
	 * @param sessionId 要删除的会话唯一标识
	 */
	@Override
	public void deleteSession(String sessionId) {
		LocalDateTime now = LocalDateTime.now();
		chatSessionMapper.softDeleteById(sessionId, now);
		log.info("Deleted session: {}", sessionId);
	}

}
