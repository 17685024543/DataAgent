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

import com.alibaba.cloud.ai.dataagent.dto.datasource.ToggleDatasourceDTO;
import com.alibaba.cloud.ai.dataagent.dto.datasource.UpdateDatasourceTablesDTO;
import com.alibaba.cloud.ai.dataagent.entity.AgentDatasource;
import com.alibaba.cloud.ai.dataagent.exception.InternalServerException;
import com.alibaba.cloud.ai.dataagent.exception.InvalidInputException;
import com.alibaba.cloud.ai.dataagent.service.datasource.AgentDatasourceService;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import java.util.List;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * Agent 数据源控制器
 *
 * <p>处理 Agent 关联的数据源（Datasource）管理操作，包括数据源的初始化、查询、添加、删除，
 * 以及数据表的选择更新和启用/禁用等操作。</p>
 *
 * <p>请求路径前缀: {@code /api/agent/{agentId}/datasources}</p>
 *
 * <p>输入格式: JSON 请求体或路径参数</p>
 * <p>输出格式: ApiResponse 封装的 JSON 响应</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.datasource.AgentDatasourceService
 */
@Slf4j
@RestController
@RequestMapping("/api/agent/{agentId}/datasources")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class AgentDatasourceController {

	/** Agent 数据源服务类，处理数据源相关的业务逻辑 */
	private final AgentDatasourceService agentDatasourceService;

	/**
	 * 初始化 Agent 的数据库 Schema 到向量存储
	 *
	 * <p>对应前端"初始化信息源"功能，将选定的数据表进行 Schema 初始化以便后续 RAG 检索。</p>
	 *
	 * @param agentId Agent 主键 ID
	 * @return 操作结果 ApiResponse
	 */
	@PostMapping("/init")
	public ApiResponse<?> initSchema(@PathVariable Long agentId) {
		// 防止前端恶意请求，dto数据应该在后端获取
		try {
			AgentDatasource agentDatasource = agentDatasourceService.getCurrentAgentDatasource(agentId);
			log.info("Initializing schema for agent: {}", agentId);

			// 提取数据源ID和数据表列表
			Integer datasourceId = agentDatasource.getDatasourceId();
			List<String> tables = Optional.ofNullable(agentDatasource.getSelectTables()).orElse(List.of());

			// 校验请求参数
			if (datasourceId == null) {
				throw new InvalidInputException("数据源ID不能为空");
			}

			if (tables.isEmpty()) {
				throw new InvalidInputException("表列表不能为空");
			}

			// 执行 Schema 初始化
			Boolean result = agentDatasourceService.initializeSchemaForAgentWithDatasource(agentId, datasourceId,
					tables);

			if (result) {
				log.info("Successfully initialized schema for agent: {}, tables: {}", agentId, tables.size());
				return ApiResponse.success("Schema初始化成功");
			}
			else {
				throw new InternalServerException("Schema初始化失败");
			}
		}
		catch (Exception e) {
			log.error("Failed to initialize schema for agent: {}", agentId, e);
			throw new InternalServerException("Schema初始化失败：%s".formatted(e.getMessage()));
		}
	}

	/**
	 * 获取 Agent 配置的数据源列表
	 *
	 * @param agentId Agent 主键 ID
	 * @return 数据源列表 ApiResponse
	 */
	@GetMapping
	public ApiResponse<List<AgentDatasource>> getAgentDatasource(@PathVariable Long agentId) {
		try {
			log.info("Getting datasources for agent: {}", agentId);
			List<AgentDatasource> datasources = agentDatasourceService.getAgentDatasource(agentId);
			log.info("Successfully retrieved {} datasources for agent: {}", datasources.size(), agentId);
			return ApiResponse.success("操作成功", datasources);
		}
		catch (Exception e) {
			log.error("Failed to get datasources for agent: {}", agentId, e);
			throw new InvalidInputException("获取数据源失败：%s".formatted(e.getMessage()), List.of());
		}
	}

	/**
	 * 获取 Agent 当前活跃的数据源
	 *
	 * @param agentId Agent 主键 ID
	 * @return 当前活跃数据源的 ApiResponse
	 */
	@GetMapping("/active")
	public ApiResponse<AgentDatasource> getActiveAgentDatasource(@PathVariable Long agentId) {
		try {
			log.info("Getting active datasource for agent: {}", agentId);
			AgentDatasource datasource = agentDatasourceService.getCurrentAgentDatasource(agentId);
			return ApiResponse.success("操作成功", datasource);
		}
		catch (Exception e) {
			log.error("Failed to get active datasource for agent: {}", agentId, e);
			throw new InvalidInputException("获取数据源失败：%s".formatted(e.getMessage()), List.of());
		}
	}

	/**
	 * 为 Agent 添加数据源
	 *
	 * @param agentId     Agent 主键 ID
	 * @param datasourceId 数据源 ID
	 * @return 添加结果 ApiResponse
	 */
	@PostMapping("/{datasourceId}")
	public ApiResponse<AgentDatasource> addDatasourceToAgent(@PathVariable Long agentId,
			@PathVariable Integer datasourceId) {
		try {
			if (datasourceId == null) {
				throw new InvalidInputException("数据源ID不能为空");
			}

			AgentDatasource agentDatasource = agentDatasourceService.addDatasourceToAgent(agentId, datasourceId);
			return ApiResponse.success("数据源添加成功", agentDatasource);
		}
		catch (Exception e) {
			throw new InternalServerException("数据源添加失败：%s".formatted(e.getMessage()));
		}
	}

	/**
	 * 更新 Agent 数据源中选定的数据表
	 *
	 * @param agentId Agent 主键 ID
	 * @param dto     包含数据源 ID 和数据表列表的 DTO
	 * @return 更新结果 ApiResponse
	 */
	@PostMapping("/tables")
	public ApiResponse<?> updateDatasourceTables(@PathVariable Long agentId,
			@RequestBody @Validated UpdateDatasourceTablesDTO dto) {
		try {
			// 数据表列表为空时使用空列表
			dto.setTables(Optional.ofNullable(dto.getTables()).orElse(List.of()));
			agentDatasourceService.updateDatasourceTables(agentId, dto.getDatasourceId(), dto.getTables());
			return ApiResponse.success("更新成功");
		}
		catch (Exception e) {
			log.error("Error: ", e);
			throw new InternalServerException("更新失败：%s".formatted(e.getMessage()));
		}
	}

	/**
	 * 移除 Agent 关联的数据源
	 *
	 * @param agentId     Agent 主键 ID
	 * @param datasourceId 数据源 ID
	 * @return 移除结果 ApiResponse
	 */
	@DeleteMapping("/{datasourceId}")
	public ApiResponse<?> removeDatasourceFromAgent(@PathVariable Long agentId, @PathVariable Integer datasourceId) {
		try {
			agentDatasourceService.removeDatasourceFromAgent(agentId, datasourceId);
			return ApiResponse.success("数据源已移除");
		}
		catch (Exception e) {
			throw new InternalServerException("移除失败：%s".formatted(e.getMessage()));
		}
	}

	/**
	 * 启用/禁用 Agent 的数据源
	 *
	 * @param agentId Agent 主键 ID
	 * @param dto     包含数据源 ID 和是否启用的 DTO
	 * @return 操作结果 ApiResponse
	 */
	@PutMapping("/toggle")
	public ApiResponse<AgentDatasource> toggleDatasourceForAgent(@PathVariable Long agentId,
			@RequestBody ToggleDatasourceDTO dto) {
		try {
			Boolean isActive = dto.getIsActive();
			Integer datasourceId = dto.getDatasourceId();
			// 校验参数非空
			if (isActive == null || datasourceId == null) {
				throw new InvalidInputException("激活状态不能为空");
			}
			AgentDatasource agentDatasource = agentDatasourceService.toggleDatasourceForAgent(agentId,
					dto.getDatasourceId(), isActive);
			return ApiResponse.success(isActive ? "数据源已启用" : "数据源已禁用", agentDatasource);
		}
		catch (Exception e) {
			throw new InternalServerException("操作失败：%s".formatted(e.getMessage()));
		}
	}

}
