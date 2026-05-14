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

import com.alibaba.cloud.ai.dataagent.entity.Agent;
import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import com.alibaba.cloud.ai.dataagent.service.datasource.AgentDatasourceService;
import com.alibaba.cloud.ai.dataagent.service.vectorstore.AgentVectorStoreService;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

/**
 * 智能体启动初始化服务
 *
 * <p>实现 {@link ApplicationRunner} 接口，在 Spring Boot 应用启动时自动初始化已发布的智能体。
 * 同时实现 {@link DisposableBean} 接口，在应用关闭时优雅地释放资源。</p>
 *
 * <p>在项目中的位置：data-agent-service 层，agent 子模块</p>
 *
 * <p>核心功能：
 * <ul>
 *   <li>应用启动时异步初始化已发布的智能体</li>
 *   <li>为每个已发布智能体加载数据源并初始化数据库 schema</li>
 *   <li>预加载智能体的向量数据，确保首次查询时数据已就绪</li>
 *   <li>应用关闭时释放线程池资源</li>
 * </ul>
 * </p>
 *
 * <p>异步处理：使用 {@link CompletableFuture} 异步执行初始化过程，
 * 避免阻塞 Spring Boot 主启动线程。</p>
 *
 * @author DataAgent Team
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentStartupInitialization implements ApplicationRunner, DisposableBean {

	// 智能体服务，用于查询智能体信息
	private final AgentService agentService;

	// 向量存储服务，用于初始化智能体的向量数据
	private final AgentVectorStoreService agentVectorStoreService;

	// 智能体数据源服务，用于初始化数据源 schema
	private final AgentDatasourceService agentDatasourceService;

	// 线程池，用于异步执行初始化任务
	private final ExecutorService executorService;

	/**
	 * Spring Boot 应用启动时自动调用
	 *
	 * <p>异步启动已发布智能体的初始化流程，不阻塞主线程。</p>
	 *
	 * @param args 应用启动参数
	 */
	@Override
	public void run(ApplicationArguments args) {
		log.info("Starting automatic initialization of published agents...");

		try {
			// 使用 CompletableFuture 异步初始化，已发布的智能体初始化过程不会阻塞 Spring 主启动线程
			CompletableFuture.runAsync(this::initializePublishedAgents, executorService).exceptionally(throwable -> {
				log.error("Error during agent initialization: {}", throwable.getMessage());
				return null;
			});

		}
		catch (Exception e) {
			log.error("Failed to start agent initialization process", e);
		}
	}

	/**
	 * 初始化所有已发布的智能体
	 *
	 * <p>查询所有状态为 "published" 的智能体，逐一执行数据源初始化。
	 * 每个智能体初始化之间间隔 1 秒，避免对数据库造成过大压力。</p>
	 */
	private void initializePublishedAgents() {
		try {
			// 查询所有已发布的智能体
			List<Agent> publishedAgents = agentService.findByStatus("published");

			if (publishedAgents.isEmpty()) {
				log.info("No published agents found, skipping initialization");
				return;
			}

			log.info("Found {} published agents, starting initialization...", publishedAgents.size());

			int successCount = 0;
			int failureCount = 0;

			for (Agent agent : publishedAgents) {
				try {
					boolean initialized = initializeAgentDataSource(agent);
					if (initialized) {
						successCount++;
						log.info("Successfully initialized agent: {} (ID: {})", agent.getName(), agent.getId());
					}
					else {
						failureCount++;
						log.warn("Failed to initialize agent: {} (ID: {}) - no active datasource or tables",
								agent.getName(), agent.getId());
					}
				}
				catch (Exception e) {
					failureCount++;
					log.error("Error initializing agent: {} (ID: {}, reason: {})", agent.getName(), agent.getId(),
							e.getMessage());
				}

				// 每个智能体初始化之间暂停 1 秒，降低数据库压力
				try {
					Thread.sleep(1000);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}

			log.info("Agent initialization completed. Success: {}, Failed: {}, Total: {}", successCount, failureCount,
					publishedAgents.size());

		}
		catch (Exception e) {
			log.error("Error during published agents initialization", e);
		}
	}

	/**
	 * 初始化单个智能体的数据源
	 *
	 * <p>操作流程：
	 * <ol>
	 *   <li>检查智能体是否已初始化（是否已有向量数据）</li>
	 *   <li>获取智能体当前激活的数据源</li>
	 *   <li>获取选中的表列表</li>
	 *   <li>调用数据源服务初始化 schema</li>
	 * </ol>
	 * </p>
	 *
	 * @param agent 要初始化的智能体实体
	 * @return 初始化是否成功
	 */
	private boolean initializeAgentDataSource(Agent agent) {
		try {
			Long agentId = agent.getId();

			// 检查是否已经初始化过，避免重复操作
			boolean hasData = isAlreadyInitialized(agentId);

			if (hasData) {
				log.info("Agent {} already has vector data , skipping initialization", agentId);
				return true;
			}

			// 获取智能体当前激活的数据源
			AgentDatasource activeDatasource = agentDatasourceService.getCurrentAgentDatasource(agentId);

			Integer datasourceId = activeDatasource.getDatasourceId();

			// 获取选中的表列表
			List<String> tables = activeDatasource.getSelectTables();

			if (tables.isEmpty()) {
				log.warn("Datasource {} has no tables available for agent {}", datasourceId, agentId);
				return false;
			}

			log.info("Initializing agent {} with datasource {} and {} tables", agentId, datasourceId, tables.size());

			// 执行 schema 初始化
			Boolean result = agentDatasourceService.initializeSchemaForAgentWithDatasource(agentId, datasourceId,
					tables);

			if (result) {
				log.info("Successfully initialized datasource for agent {} with {} tables", agentId, tables.size());
				return true;
			}
			else {
				log.error("Failed to initialize datasource for agent {}", agentId);
				return false;
			}

		}
		catch (Exception e) {
			log.error("Error initializing datasource for agent {}, reason: {}", agent.getId(), e.getMessage());
			return false;
		}
	}

	/**
	 * 检查智能体是否已初始化过
	 *
	 * <p>通过检查向量存储中是否存在该智能体的文档来判断。</p>
	 *
	 * @param agentId 智能体ID
	 * @return true 如果已初始化（存在向量数据）
	 */
	private boolean isAlreadyInitialized(Long agentId) {
		try {
			String agentIdStr = String.valueOf(agentId);
			return agentVectorStoreService.hasDocuments(agentIdStr);
		}
		catch (Exception e) {
			log.error("Failed to check initialization status for agent: {}, assuming not initialized", agentId, e);
			return false;
		}
	}

	/**
	 * 应用关闭时的资源清理
	 *
	 * <p>实现 {@link DisposableBean#destroy()} 方法，优雅关闭线程池。</p>
	 */
	@Override
	public void destroy() {
		if (!executorService.isShutdown()) {
			log.info("Shutting down agent initialization executor service");
			executorService.shutdown();
		}
	}

}
