package com.alibaba.cloud.ai.dataagent.service.llm;

import com.alibaba.cloud.ai.dataagent.util.ChatResponseUtil;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;

/**
 * 大语言模型服务接口，定义了与LLM交互的标准方法
 *
 * 模块职责：提供统一的LLM调用接口，支持流式和阻塞两种响应模式
 * 依赖关系：被上层业务逻辑（如Workflow节点）调用，由BlockLlmService和StreamLlmService实现
 * 实现思路：策略模式，不同实现类提供不同的响应模式
 */
public interface LlmService {

	/**
	 * 完整的对话调用，同时传入system提示词和user消息
	 *
	 * @param system 系统提示词，用于设定模型的角色和行为准则
	 * @param user 用户输入消息
	 * @return 聊天响应的Flux流
	 */
	Flux<ChatResponse> call(String system, String user);

	/**
	 * 仅传入system提示词的系统级调用
	 *
	 * @param system 系统提示词
	 * @return 聊天响应的Flux流
	 */
	Flux<ChatResponse> callSystem(String system);

	/**
	 * 仅传入user消息的用户级调用
	 *
	 * @param user 用户输入消息
	 * @return 聊天响应的Flux流
	 */
	Flux<ChatResponse> callUser(String user);

	/**
	 * 将Flux响应流转换为字符串（已废弃）
	 *
	 * @deprecated 建议使用toStringFlux配合响应式流操作
	 * @param responseFlux 聊天响应的Flux流
	 * @return 字符串结果
	 */
	@Deprecated
	default String blockToString(Flux<ChatResponse> responseFlux) {
		return toStringFlux(responseFlux).collect(StringBuilder::new, StringBuilder::append)
			.map(StringBuilder::toString)
			.block();
	}

	/**
	 * 将ChatResponse Flux流转换为文本内容的Flux流
	 *
	 * @param responseFlux 聊天响应的Flux流
	 * @return 文本内容的Flux流
	 */
	default Flux<String> toStringFlux(Flux<ChatResponse> responseFlux) {
		return responseFlux.map(ChatResponseUtil::getText);
	}

}