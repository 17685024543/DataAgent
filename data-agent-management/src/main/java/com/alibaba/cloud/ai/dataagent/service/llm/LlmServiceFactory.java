package com.alibaba.cloud.ai.dataagent.service.llm;

import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import com.alibaba.cloud.ai.dataagent.service.aimodelconfig.AiModelRegistry;
import com.alibaba.cloud.ai.dataagent.service.llm.impls.BlockLlmService;
import com.alibaba.cloud.ai.dataagent.service.llm.impls.StreamLlmService;
import lombok.AllArgsConstructor;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.stereotype.Component;

/**
 * LLM服务工厂类，根据配置动态创建对应的LLM服务实现
 *
 * 模块职责：根据配置创建BLOCK或STREAM模式的LLM服务实例
 * 依赖关系：依赖DataAgentProperties配置和AiModelRegistry模型注册表
 * 实现思路：工厂模式，根据配置决定创建哪种实现
 */
@Component
@AllArgsConstructor
public class LlmServiceFactory implements FactoryBean<LlmService> {

	private final DataAgentProperties properties;

	private final AiModelRegistry aiModelRegistry;

	@Override
	public LlmService getObject() {
		// 根据配置决定创建阻塞或流式实现
		if (LlmServiceEnum.BLOCK.equals(properties.getLlmServiceType())) {
			return new BlockLlmService(aiModelRegistry);
		}
		else {
			return new StreamLlmService(aiModelRegistry);
		}
	}

	@Override
	public Class<?> getObjectType() {
		return LlmService.class;
	}

}