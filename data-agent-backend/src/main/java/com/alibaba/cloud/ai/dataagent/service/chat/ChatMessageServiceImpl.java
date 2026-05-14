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
import com.alibaba.cloud.ai.dataagent.mapper.ChatMessageMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 聊天消息服务实现类
 *
 * <p>实现 {@link ChatMessageService} 接口，提供聊天消息的查询和保存功能。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，{@link ChatMessageService} 接口的唯一实现类</p>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>ChatMessageMapper - 聊天消息数据库访问层</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
@AllArgsConstructor
public class ChatMessageServiceImpl implements ChatMessageService {

	// 聊天消息数据库访问层
	private final ChatMessageMapper chatMessageMapper;

	/**
	 * 根据会话ID查询聊天消息列表
	 *
	 * <p>通过 MyBatis Mapper 查询指定会话下的所有消息记录。</p>
	 *
	 * @param sessionId 会话唯一标识
	 * @return 该会话下的聊天消息列表
	 */
	@Override
	public List<ChatMessage> findBySessionId(String sessionId) {
		log.info("Finding messages for session: {}", sessionId);
		List<ChatMessage> messages = chatMessageMapper.selectBySessionId(sessionId);
		log.debug("Found {} messages for session: {}", messages.size(), sessionId);
		return messages;
	}

	/**
	 * 保存聊天消息
	 *
	 * <p>将消息插入数据库，并记录日志。</p>
	 *
	 * @param message 要保存的聊天消息实体
	 * @return 保存后的聊天消息实体
	 */
	@Override
	public ChatMessage saveMessage(ChatMessage message) {
		log.info("Saving message for session: {}", message.getSessionId());
		// 插入消息到数据库
		chatMessageMapper.insert(message);
		log.info("Saved message: {} for session: {}", message.getId(), message.getSessionId());
		return message;
	}

}
