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

import com.alibaba.cloud.ai.dataagent.entity.ChatMessage;

import java.util.List;

/**
 * 聊天消息服务接口
 *
 * <p>定义了聊天消息（ChatMessage）的基本操作，包括按会话查询消息列表和保存消息。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，chat 子模块</p>
 *
 * <p>输入：会话ID（sessionId）、ChatMessage 实体</p>
 * <p>输出：ChatMessage 实体列表或单个实体</p>
 *
 * @author DataAgent Team
 */
public interface ChatMessageService {

	/**
	 * 根据会话ID获取消息列表
	 *
	 * <p>按会话ID查询所有关联的聊天消息，通常用于加载会话的历史记录。</p>
	 *
	 * @param sessionId 会话唯一标识
	 * @return 该会话下的所有聊天消息列表
	 */
	List<ChatMessage> findBySessionId(String sessionId);

	/**
	 * 保存聊天消息
	 *
	 * <p>将一条聊天消息持久化到数据库，支持新消息插入。</p>
	 *
	 * @param message 要保存的聊天消息实体
	 * @return 保存后的聊天消息实体（包含自动生成的ID等字段）
	 */
	ChatMessage saveMessage(ChatMessage message);

}
