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
package com.alibaba.cloud.ai.dataagent.controller;

import com.alibaba.cloud.ai.dataagent.entity.AgentPresetQuestion;
import com.alibaba.cloud.ai.dataagent.service.agent.AgentPresetQuestionService;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Agent 预设问题控制器
 *
 * <p>管理 Agent 的预设问题（Preset Question），包括查询预设问题列表、批量保存预设问题和删除预设问题。
 * 预设问题用于在用户开始对话前展示引导性问题，帮助用户更高效地与智能体交互。</p>
 *
 * <p>请求路径前缀: {@code /api/agent}</p>
 *
 * <p>输入格式: JSON 请求体或路径参数</p>
 * <p>输出格式: JSON 格式的预设问题列表或操作结果</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.agent.AgentPresetQuestionService
 */
@Slf4j
@RestController
@RequestMapping("/api/agent")
@CrossOrigin(origins = "*")
@AllArgsConstructor
// todo: 部分返回值和参数需要定义DTO
public class AgentPresetQuestionController {

	/** 预设问题服务类，处理预设问题的业务逻辑 */
	private final AgentPresetQuestionService presetQuestionService;

	/**
	 * 获取 Agent 的预设问题列表
	 *
	 * @param agentId Agent 主键 ID
	 * @return 预设问题列表 ResponseEntity
	 */
	@GetMapping("/{agentId}/preset-questions")
	public ResponseEntity<List<AgentPresetQuestion>> getPresetQuestions(@PathVariable(value = "agentId") Long agentId) {
		try {
			List<AgentPresetQuestion> questions = presetQuestionService.findAllByAgentId(agentId);
			return ResponseEntity.ok(questions);
		}
		catch (Exception e) {
			log.error("Error getting preset questions for agent {}", agentId, e);
			return ResponseEntity.internalServerError().build();
		}
	}

	/**
	 * 批量保存 Agent 的预设问题
	 *
	 * <p>接收包含问题列表的请求体，每条数据包含 "question" 和 "isActive" 字段，
	 * 批量创建后会替换原有的预设问题。</p>
	 *
	 * @param agentId      Agent 主键 ID
	 * @param questionsData 包含问题列表的请求体，List&lt;Map&gt; 结构
	 * @return 保存结果 ResponseEntity
	 */
	@PostMapping("/{agentId}/preset-questions")
	public ResponseEntity<Map<String, String>> savePresetQuestions(@PathVariable(value = "agentId") Long agentId,
			@RequestBody List<Map<String, Object>> questionsData) {
		try {
			// 将 Map 数据映射为 AgentPresetQuestion 实体对象
			List<AgentPresetQuestion> questions = questionsData.stream().map(data -> {
				AgentPresetQuestion question = new AgentPresetQuestion();
				question.setQuestion((String) data.get("question"));
				Object isActiveObj = data.get("isActive");
				// 处理 isActive 字段，支持 Boolean 和字符串类型
				if (isActiveObj instanceof Boolean) {
					question.setIsActive((Boolean) isActiveObj);
				}
				else if (isActiveObj != null) {
					question.setIsActive(Boolean.parseBoolean(isActiveObj.toString()));
				}
				else {
					// 默认启用
					question.setIsActive(true);
				}
				return question;
			}).toList();

			presetQuestionService.batchSave(agentId, questions);
			return ResponseEntity.ok(Map.of("message", "预设问题保存成功"));
		}
		catch (Exception e) {
			log.error("Error saving preset questions for agent {}", agentId, e);
			return ResponseEntity.internalServerError().body(Map.of("error", "保存预设问题失败: " + e.getMessage()));
		}
	}

	/**
	 * 删除指定预设问题
	 *
	 * @param agentId  Agent 主键 ID
	 * @param questionId 预设问题主键 ID
	 * @return 删除结果 ResponseEntity
	 */
	@DeleteMapping("/{agentId}/preset-questions/{questionId}")
	public ResponseEntity<Map<String, String>> deletePresetQuestion(@PathVariable(value = "agentId") Long agentId,
			@PathVariable Long questionId) {
		try {
			presetQuestionService.deleteById(questionId);
			return ResponseEntity.ok(Map.of("message", "预设问题删除成功"));
		}
		catch (Exception e) {
			log.error("Error deleting preset question {} for agent {}", questionId, agentId, e);
			return ResponseEntity.internalServerError().body(Map.of("error", "删除预设问题失败: " + e.getMessage()));
		}
	}

}
