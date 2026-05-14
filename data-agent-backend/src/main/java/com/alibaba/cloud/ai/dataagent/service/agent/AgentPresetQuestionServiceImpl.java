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
package com.alibaba.cloud.ai.dataagent.service.agent;

import com.alibaba.cloud.ai.dataagent.entity.AgentPresetQuestion;
import com.alibaba.cloud.ai.dataagent.mapper.AgentPresetQuestionMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 智能体预设问题服务实现类
 *
 * <p>实现 {@link AgentPresetQuestionService} 接口，管理智能体的预设问题，
 * 支持单条增删改以及批量全量替换保存。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，{@link AgentPresetQuestionService} 接口的唯一实现类</p>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>AgentPresetQuestionMapper - 预设问题数据库访问层</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
@AllArgsConstructor
public class AgentPresetQuestionServiceImpl implements AgentPresetQuestionService {

	// 预设问题数据库访问层
	private final AgentPresetQuestionMapper agentPresetQuestionMapper;

	/**
	 * 根据智能体ID获取活跃的预设问题列表
	 *
	 * <p>只返回 isActive=true 的记录，由 Mapper 层完成过滤和排序。</p>
	 *
	 * @param agentId 智能体ID
	 * @return 活跃的预设问题列表
	 */
	@Override
	public List<AgentPresetQuestion> findByAgentId(Long agentId) {
		log.info("Finding active preset questions for agent: {}", agentId);
		List<AgentPresetQuestion> result = agentPresetQuestionMapper.selectByAgentId(agentId);
		log.debug("Found {} active preset questions for agent: {}", result.size(), agentId);
		return result;
	}

	/**
	 * 获取智能体下的所有预设问题（包括非活跃的）
	 *
	 * @param agentId 智能体ID
	 * @return 全部预设问题列表
	 */
	@Override
	public List<AgentPresetQuestion> findAllByAgentId(Long agentId) {
		log.info("Finding all preset questions for agent: {}", agentId);
		List<AgentPresetQuestion> result = agentPresetQuestionMapper.selectAllByAgentId(agentId);
		log.debug("Found {} total preset questions for agent: {}", result.size(), agentId);
		return result;
	}

	/**
	 * 创建新的预设问题
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>设置默认排序值（sortOrder=0，如果未设置）</li>
	 *   <li>设置默认激活状态（isActive=true，如果未设置）</li>
	 *   <li>执行数据库插入（ID 由 MyBatis 自动回填）</li>
	 * </ol>
	 * </p>
	 *
	 * @param question 预设问题实体
	 * @return 创建后的预设问题实体（ID 已自动填充）
	 */
	@Override
	public AgentPresetQuestion create(AgentPresetQuestion question) {
		log.info("Creating preset question for agent: {}", question.getAgentId());
		// 确保默认排序值为 0
		if (question.getSortOrder() == null) {
			question.setSortOrder(0);
		}
		// 确保默认激活状态为 true
		if (question.getIsActive() == null) {
			question.setIsActive(true);
		}

		// 插入数据库，ID 由 MyBatis 自动回填
		agentPresetQuestionMapper.insert(question);
		log.info("Created preset question with id: {} for agent: {}", question.getId(), question.getAgentId());
		return question;
	}

	/**
	 * 更新已有的预设问题
	 *
	 * <p>确保传入实体的 ID 已设置，然后执行更新操作。</p>
	 *
	 * @param id       要更新的预设问题ID
	 * @param question 更新后的预设问题实体
	 */
	@Override
	public void update(Long id, AgentPresetQuestion question) {
		log.info("Updating preset question: {}", id);
		// 确保 ID 已设置
		question.setId(id);
		agentPresetQuestionMapper.update(question);
		log.info("Updated preset question: {}", id);
	}

	/**
	 * 根据ID删除预设问题
	 *
	 * @param id 要删除的预设问题ID
	 */
	@Override
	public void deleteById(Long id) {
		log.info("Deleting preset question: {}", id);
		agentPresetQuestionMapper.deleteById(id);
		log.info("Deleted preset question: {}", id);
	}

	/**
	 * 删除指定智能体下的所有预设问题
	 *
	 * @param agentId 智能体ID
	 */
	@Override
	public void deleteByAgentId(Long agentId) {
		log.info("Deleting all preset questions for agent: {}", agentId);
		agentPresetQuestionMapper.deleteByAgentId(agentId);
		log.info("Deleted all preset questions for agent: {}", agentId);
	}

	/**
	 * 批量保存智能体的预设问题（全量替换策略）
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>删除该智能体下所有已有的预设问题</li>
	 *   <li>遍历新的预设问题列表，依次创建每条记录</li>
	 *   <li>按列表顺序设置 sortOrder（0, 1, 2, ...）</li>
	 *   <li>未设置 isActive 的记录默认设为 true</li>
	 * </ol>
	 * </p>
	 *
	 * @param agentId  智能体ID
	 * @param questions 新的预设问题列表
	 */
	@Override
	public void batchSave(Long agentId, List<AgentPresetQuestion> questions) {
		log.info("Batch saving {} preset questions for agent: {}", questions.size(), agentId);
		// 第一步：删除智能体下所有已有的预设问题
		deleteByAgentId(agentId);

		// 第二步：按顺序插入新的预设问题
		for (int i = 0; i < questions.size(); i++) {
			AgentPresetQuestion question = questions.get(i);
			// 设置所属智能体ID
			question.setAgentId(agentId);
			// 按列表索引设置排序权重
			question.setSortOrder(i);
			// 确保激活状态默认为 true
			if (question.getIsActive() == null) {
				question.setIsActive(true);
			}
			// 复用 create() 方法完成插入操作
			create(question);
		}
		log.info("Batch saved {} preset questions for agent: {}", questions.size(), agentId);
	}

}
