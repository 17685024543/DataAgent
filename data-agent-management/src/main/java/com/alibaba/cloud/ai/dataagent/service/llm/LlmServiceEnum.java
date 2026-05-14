package com.alibaba.cloud.ai.dataagent.service.llm;

/**
 * LLM服务类型枚举
 *
 * 模块职责：区分BLOCK和STREAM两种LLM调用模式
 * 依赖关系：由LlmServiceFactory读取配置后决定创建哪种服务实现
 */
public enum LlmServiceEnum {

	/**
	 * 阻塞模式，等待完整响应后一次性返回
	 */
	BLOCK,

	/**
	 * 流式模式，通过Flux流式返回增量token
	 */
	STREAM

}