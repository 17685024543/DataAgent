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
package com.alibaba.cloud.ai.dataagent.service.code.impls;

import com.alibaba.cloud.ai.dataagent.service.code.CodePoolExecutorService;
import com.alibaba.cloud.ai.dataagent.service.llm.LlmService;
import lombok.extern.slf4j.Slf4j;

/**
 * AI 模拟代码执行器。
 * <p>
 * 该实现不依赖 Docker 或本地 Python 环境，而是将代码和输入数据通过提示词发送给 LLM，
 * 由大语言模型模拟 Python 代码的执行过程并返回结果。
 * <p>
 * 适用场景：
 * <ul>
 *   <li>开发测试环境，无 Docker 条件时快速验证代码逻辑</li>
 *   <li>演示环境，无需配置复杂的运行时依赖</li>
 * </ul>
 * <p>
 * 在项目中的位置：当配置 {@code code-pool-executor=AI_SIMULATION} 时由 {@link CodePoolExecutorServiceFactory} 创建此实现。
 *
 * @author vlsmb
 * @since 2025/7/30
 */
@Slf4j
public class AiSimulationCodeExecutorService implements CodePoolExecutorService {

	/**
	 * 发送给 LLM 的系统提示词，指示模型模拟 Python 代码执行。
	 * 要求模型仅输出执行结果，不包含任何额外解释。
	 */
	private static final String SYSTEM_PROMPT = """
			你将模拟Python的执行，根据我提供的代码和输入数据，并给出最终的数据结果。
			在模拟运行时，请按照以下要求操作：
			1. 仔细理解代码和输入数据的内容。
			2. 输出模拟运行结果。
			**要求**：仅输出模拟运行结果，禁止包含任何额外说明或自然语言。
			""";

	/**
	 * LLM 服务实例，用于调用大语言模型模拟代码执行。
	 */
	private final LlmService llmService;

	/**
	 * 构造函数，注入 LLM 服务依赖。
	 *
	 * @param llmService LLM 服务实例
	 */
	public AiSimulationCodeExecutorService(LlmService llmService) {
		this.llmService = llmService;
	}

	/**
	 * 执行代码任务。
	 * <p>
	 * 将代码和输入数据格式化为提示词发送给 LLM，LLM 模拟执行后返回结果。
	 *
	 * @param request 代码任务请求，包含 Python 代码、输入数据等
	 * @return 任务执行结果（始终标记为成功）
	 */
	@Override
	public TaskResponse runTask(TaskRequest request) {
		// 组装用户提示词：包含 Python 代码和标准输入数据
		String userPrompt = String.format("""
				【代码】
				```python
				%s
				```
				【标准输入】
				```json
				%s
				```
				""", request.code(), request.input());
		// 调用 LLM 获取模拟执行结果，同步阻塞等待返回
		String output = llmService.toStringFlux(llmService.call(SYSTEM_PROMPT, userPrompt))
			.collect(StringBuilder::new, StringBuilder::append)
			.map(StringBuilder::toString)
			.block();
		return TaskResponse.success(output);
	}

}
