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
package com.alibaba.cloud.ai.dataagent.service.code;

import com.alibaba.cloud.ai.dataagent.properties.CodeExecutorProperties;
import com.alibaba.cloud.ai.dataagent.service.code.impls.AiSimulationCodeExecutorService;
import com.alibaba.cloud.ai.dataagent.service.code.impls.DockerCodePoolExecutorService;
import com.alibaba.cloud.ai.dataagent.service.code.impls.LocalCodePoolExecutorService;
import com.alibaba.cloud.ai.dataagent.service.llm.LlmService;
import lombok.AllArgsConstructor;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.stereotype.Component;

/**
 * 代码执行容器池工厂类（Factory Bean），根据配置创建对应的 {@link CodePoolExecutorService} 实现。
 * <p>
 * 读取 {@link CodeExecutorProperties} 中的 {@code code-pool-executor} 配置，
 * 选择创建 Docker、本地进程或 AI 模拟的代码执行器。
 * <p>
 * 在项目中的位置：由 Spring 容器管理，在应用启动时自动装配 {@link CodePoolExecutorService} 单例 Bean。
 * 被 Workflow 中的 Python 执行节点通过依赖注入使用。
 *
 * @author vlsmb
 * @since 2025/7/28
 */
@Component
@AllArgsConstructor
public class CodePoolExecutorServiceFactory implements FactoryBean<CodePoolExecutorService> {

	/**
	 * 代码执行器配置属性，包含执行方式选择、容器数量、超时时间等配置。
	 */
	private final CodeExecutorProperties properties;

	/**
	 * LLM 服务，用于 AI 模拟执行模式下的代码模拟运行。
	 */
	private final LlmService llmService;

	/**
	 * 根据配置返回对应的代码执行容器池实现。
	 * <p>
	 * 支持的枚举值：
	 * <ul>
	 *   <li>{@code DOCKER} - {@link com.alibaba.cloud.ai.dataagent.service.code.impls.DockerCodePoolExecutorService}</li>
	 *   <li>{@code LOCAL} - {@link com.alibaba.cloud.ai.dataagent.service.code.impls.LocalCodePoolExecutorService}</li>
	 *   <li>{@code AI_SIMULATION} - {@link com.alibaba.cloud.ai.dataagent.service.code.impls.AiSimulationCodeExecutorService}</li>
	 * </ul>
	 *
	 * @return 对应的 CodePoolExecutorService 实现
	 * @throws IllegalStateException 如果配置了未知的执行器类型
	 */
	@Override
	public CodePoolExecutorService getObject() {
		return switch (properties.getCodePoolExecutor()) {
			case DOCKER -> new DockerCodePoolExecutorService(properties);
			case LOCAL -> new LocalCodePoolExecutorService(properties);
			case AI_SIMULATION -> new AiSimulationCodeExecutorService(llmService);
			default ->
				throw new IllegalStateException("This option does not have a corresponding implementation class yet.");
		};
	}

	/**
	 * 返回工厂生产的对象类型。
	 *
	 * @return CodePoolExecutorService 接口类
	 */
	@Override
	public Class<?> getObjectType() {
		return CodePoolExecutorService.class;
	}

}
