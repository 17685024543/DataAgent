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

import com.alibaba.cloud.ai.dataagent.enums.ModelType;
import com.alibaba.cloud.ai.dataagent.dto.ModelConfigDTO;
import com.alibaba.cloud.ai.dataagent.service.aimodelconfig.ModelConfigDataService;
import com.alibaba.cloud.ai.dataagent.service.aimodelconfig.ModelConfigOpsService;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import com.alibaba.cloud.ai.dataagent.vo.ModelCheckVo;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 模型配置管理控制器
 *
 * <p>管理 LLM 模型的配置信息，包括查询配置列表、新增/更新/删除配置、模型切换、
 * 连接性测试以及检查模型配置是否就绪等操作。支持聊天模型和嵌入模型的管理。</p>
 *
 * <p>请求路径前缀: {@code /api/model-config}</p>
 *
 * <p>输入格式: JSON 请求体或路径参数</p>
 * <p>输出格式: ApiResponse 封装的 JSON 响应</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.aimodelconfig.ModelConfigDataService
 * @see com.alibaba.cloud.ai.dataagent.service.aimodelconfig.ModelConfigOpsService
 */
@AllArgsConstructor
@RestController
@RequestMapping("/api/model-config")
public class ModelConfigController {

	/** 模型配置数据服务，用于查询和管理模型配置记录 */
	private final ModelConfigDataService modelConfigDataService;

	/** 模型配置运维服务，用于执行模型切换、更新和连通性测试等运维操作 */
	private final ModelConfigOpsService modelConfigOpsService;

	/**
	 * 获取所有模型配置列表
	 *
	 * @return 模型配置列表 ApiResponse
	 */
	@GetMapping("/list")
	public ApiResponse<List<ModelConfigDTO>> list() {
		try {
			return ApiResponse.success("获取模型配置列表成功", modelConfigDataService.listConfigs());
		}
		catch (Exception e) {
			return ApiResponse.error("获取模型配置列表失败: " + e.getMessage());
		}
	}

	/**
	 * 新增模型配置
	 *
	 * @param config 模型配置 DTO
	 * @return 操作结果 ApiResponse
	 */
	@PostMapping("/add")
	public ApiResponse<String> add(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigDataService.addConfig(config);
			return ApiResponse.success("配置已保存");
		}
		catch (Exception e) {
			return ApiResponse.error("保存失败: " + e.getMessage());
		}
	}

	/**
	 * 更新模型配置
	 *
	 * @param config 模型配置 DTO，包含需要更新的字段
	 * @return 操作结果 ApiResponse
	 */
	@PutMapping("/update")
	public ApiResponse<String> update(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigOpsService.updateAndRefresh(config);
			return ApiResponse.success("配置已更新");
		}
		catch (Exception e) {
			return ApiResponse.error("更新失败: " + e.getMessage());
		}
	}

	/**
	 * 删除模型配置
	 *
	 * @param id 模型配置主键 ID
	 * @return 操作结果 ApiResponse
	 */
	@DeleteMapping("/{id}")
	public ApiResponse<String> delete(@PathVariable Integer id) {
		try {
			modelConfigDataService.deleteConfig(id);
			return ApiResponse.success("配置已删除");
		}
		catch (Exception e) {
			return ApiResponse.error("删除失败: " + e.getMessage());
		}
	}

	/**
	 * 启用/激活指定模型配置
	 *
	 * <p>切换到指定的模型配置并将其设为当前活跃配置。</p>
	 *
	 * @param id 模型配置主键 ID
	 * @return 操作结果 ApiResponse
	 */
	@PostMapping("/activate/{id}")
	public ApiResponse<String> activate(@PathVariable Integer id) {
		try {
			modelConfigOpsService.activateConfig(id);
			return ApiResponse.success("模型切换成功！");
		}
		catch (Exception e) {
			return ApiResponse.error("切换失败，请检查配置是否正确: " + e.getMessage());
		}
	}

	/**
	 * 连通性测试
	 *
	 * <p>接收前端表单中的配置参数，尝试发起一次真实调用以验证模型可用性。</p>
	 *
	 * @param config 模型配置 DTO，包含连接所需参数
	 * @return 测试结果 ApiResponse
	 */
	@PostMapping("/test")
	public ApiResponse<String> testConnection(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigOpsService.testConnection(config);
			return ApiResponse.success("连接测试成功！模型可用。");
		}
		catch (Exception e) {
			// 捕获具体的错误信息（如 401 Invalid Key, 404 Not Found 等）返回给前端
			return ApiResponse.error("连接测试失败: " + e.getMessage());
		}
	}

	/**
	 * 检查模型配置是否就绪
	 *
	 * <p>检查聊天模型和嵌入模型是否都已配置且启用，两者均就绪才表示系统可用。</p>
	 *
	 * @return 包含各模型就绪状态的 ModelCheckVo 对象 ApiResponse
	 */
	@GetMapping("/check-ready")
	public ApiResponse<ModelCheckVo> checkReady() {
		// 检查聊天模型是否已配置且启用
		ModelConfigDTO chatModel = modelConfigDataService.getActiveConfigByType(ModelType.CHAT);
		// 检查嵌入模型是否已配置且启用
		ModelConfigDTO embeddingModel = modelConfigDataService.getActiveConfigByType(ModelType.EMBEDDING);

		boolean chatModelReady = chatModel != null;
		boolean embeddingModelReady = embeddingModel != null;
		// 两者均就绪时系统才可用
		boolean ready = chatModelReady && embeddingModelReady;

		return ApiResponse.success("模型配置检查完成",
				ModelCheckVo.builder()
					.chatModelReady(chatModelReady)
					.embeddingModelReady(embeddingModelReady)
					.ready(ready)
					.build());
	}
}
		catch (Exception e) {
			return ApiResponse.error("获取模型配置列表失败: " + e.getMessage());
		}
	}

	// 2. 新增配置
	@PostMapping("/add")
	public ApiResponse<String> add(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigDataService.addConfig(config);
			return ApiResponse.success("配置已保存");
		}
		catch (Exception e) {
			return ApiResponse.error("保存失败: " + e.getMessage());
		}
	}

	// 3. 修改配置
	@PutMapping("/update")
	public ApiResponse<String> update(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigOpsService.updateAndRefresh(config);
			return ApiResponse.success("配置已更新");
		}
		catch (Exception e) {
			return ApiResponse.error("更新失败: " + e.getMessage());
		}
	}

	// 4. 删除配置
	@DeleteMapping("/{id}")
	public ApiResponse<String> delete(@PathVariable Integer id) {
		try {
			modelConfigDataService.deleteConfig(id);
			return ApiResponse.success("配置已删除");
		}
		catch (Exception e) {
			return ApiResponse.error("删除失败: " + e.getMessage());
		}
	}

	// 5. 启用/切换配置
	@PostMapping("/activate/{id}")
	public ApiResponse<String> activate(@PathVariable Integer id) {
		try {
			modelConfigOpsService.activateConfig(id);
			return ApiResponse.success("模型切换成功！");
		}
		catch (Exception e) {
			return ApiResponse.error("切换失败，请检查配置是否正确: " + e.getMessage());
		}
	}

	/**
	 * 6. 连通性测试 接收前端表单里的配置参数，尝试发起一次真实调用
	 */
	@PostMapping("/test")
	public ApiResponse<String> testConnection(@Valid @RequestBody ModelConfigDTO config) {
		try {
			modelConfigOpsService.testConnection(config);
			return ApiResponse.success("连接测试成功！模型可用。");
		}
		catch (Exception e) {
			// 捕获具体的错误信息（如 401 Invalid Key, 404 Not Found 等）返回给前端
			return ApiResponse.error("连接测试失败: " + e.getMessage());
		}
	}

	/**
	 * 7. 检查模型配置是否就绪（聊天模型和嵌入模型都需要配置）
	 */
	@GetMapping("/check-ready")
	public ApiResponse<ModelCheckVo> checkReady() {
		// 检查聊天模型是否已配置且启用
		ModelConfigDTO chatModel = modelConfigDataService.getActiveConfigByType(ModelType.CHAT);
		// 检查嵌入模型是否已配置且启用
		ModelConfigDTO embeddingModel = modelConfigDataService.getActiveConfigByType(ModelType.EMBEDDING);

		boolean chatModelReady = chatModel != null;
		boolean embeddingModelReady = embeddingModel != null;
		boolean ready = chatModelReady && embeddingModelReady;

		return ApiResponse.success("模型配置检查完成",
				ModelCheckVo.builder()
					.chatModelReady(chatModelReady)
					.embeddingModelReady(embeddingModelReady)
					.ready(ready)
					.build());
	}

}
