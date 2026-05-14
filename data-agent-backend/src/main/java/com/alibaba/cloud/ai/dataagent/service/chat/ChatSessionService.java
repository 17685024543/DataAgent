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

import java.util.List;

/**
 * 聊天会话服务接口
 *
 * <p>定义了聊天会话（ChatSession）的完整生命周期管理操作，包括查询、创建、删除、
 * 置顶和重命名等。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，chat 子模块</p>
 *
 * <p>输入：agentId、sessionId、userId、会话标题等</p>
 * <p>输出：ChatSession 实体列表或单个实体</p>
 *
 * @author DataAgent Team
 */
public interface ChatSessionService {

	/**
	 * 根据智能体ID获取会话列表
	 *
	 * <p>查询指定智能体下所有的聊天会话。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 该智能体下的所有会话列表
	 */
	List<ChatSession> findByAgentId(Integer agentId);

	/**
	 * 创建新的聊天会话
	 *
	 * @param agentId 智能体ID
	 * @param title   会话标题，可为空（默认为"新会话"）
	 * @param userId  创建用户ID
	 * @return 新创建的会话实体
	 */
	ChatSession createSession(Integer agentId, String title, Long userId);

	/**
	 * 根据会话ID查询会话
	 *
	 * @param sessionId 会话唯一标识
	 * @return 对应的聊天会话实体，未找到时返回 null
	 */
	ChatSession findBySessionId(String sessionId);

	/**
	 * 清除智能体下的所有会话
	 *
	 * <p>通常执行软删除操作，将所有会话标记为已删除。</p>
	 *
	 * @param agentId 智能体ID
	 */
	void clearSessionsByAgentId(Integer agentId);

	/**
	 * 更新会话的最后活动时间
	 *
	 * <p>用于维护会话的活跃状态，每次用户发送消息时调用。</p>
	 *
	 * @param sessionId 会话唯一标识
	 */
	void updateSessionTime(String sessionId);

	/**
	 * 置顶/取消置顶会话
	 *
	 * @param sessionId 会话唯一标识
	 * @param isPinned  true 表示置顶，false 表示取消置顶
	 */
	void pinSession(String sessionId, boolean isPinned);

	/**
	 * 重命名会话
	 *
	 * @param sessionId 会话唯一标识
	 * @param newTitle  新的会话标题
	 */
	void renameSession(String sessionId, String newTitle);

	/**
	 * 删除单个会话
	 *
	 * <p>通常执行软删除操作，将会话标记为已删除。</p>
	 *
	 * @param sessionId 要删除的会话唯一标识
	 */
	void deleteSession(String sessionId);

}
