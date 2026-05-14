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

import com.alibaba.cloud.ai.dataagent.service.file.ByteArrayMultipartFile;
import com.alibaba.cloud.ai.dataagent.vo.PageResult;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.AgentKnowledgeQueryDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.CreateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.dto.knowledge.agentknowledge.UpdateKnowledgeDTO;
import com.alibaba.cloud.ai.dataagent.service.knowledge.AgentKnowledgeService;
import com.alibaba.cloud.ai.dataagent.vo.AgentKnowledgeVO;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import com.alibaba.cloud.ai.dataagent.vo.PageResponse;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;

/**
 * Agent 知识管理控制器
 *
 * <p>负责 Agent 知识库（Knowledge）的 CRUD 操作，包括知识的创建（支持文件上传）、更新、删除、
 * 分页查询、召回状态更新、向量化重试等功能。</p>
 *
 * <p>请求路径前缀: {@code /api/agent-knowledge}</p>
 *
 * <p>输入格式: JSON 请求体或 multipart/form-data（文件上传场景）</p>
 * <p>输出格式: ApiResponse 或 PageResponse 封装的 JSON 响应</p>
 *
 * @see com.alibaba.cloud.ai.dataagent.service.knowledge.AgentKnowledgeService
 */
@Slf4j
@RestController
@RequestMapping("/api/agent-knowledge")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class AgentKnowledgeController {

	/** Agent 知识服务类，处理知识相关的业务逻辑 */
	private final AgentKnowledgeService agentKnowledgeService;

	/**
	 * 根据 ID 查询知识详情
	 *
	 * @param id 知识主键 ID
	 * @return 包含知识详情的 ApiResponse
	 */
	@GetMapping("/{id}")
	public ApiResponse<AgentKnowledgeVO> getKnowledgeById(@PathVariable("id") Integer id) {
		try {
			AgentKnowledgeVO knowledge = agentKnowledgeService.getKnowledgeById(id);
			if (knowledge != null) {
				return ApiResponse.success("查询成功", knowledge);
			}
			else {
				return ApiResponse.error("知识不存在");
			}
		}
		catch (Exception e) {
			log.error("查询知识详情失败：{}", e.getMessage());
			return ApiResponse.error("查询知识详情失败：" + e.getMessage());
		}
	}

	/**
	 * 创建知识，支持文件上传
	 *
	 * <p>根据是否有文件上传，分别走同步处理或异步文件读取流程。
	 * 文件上传时先读取文件内容到内存，再构建知识 DTO 进行创建。</p>
	 *
	 * @param agentId     Agent ID
	 * @param title       知识标题
	 * @param type        知识类型
	 * @param question    关联问题（可选）
	 * @param content     知识内容（可选）
	 * @param filePart    上传的文件（可选）
	 * @param splitterType 分片策略类型（可选）
	 * @return 创建结果 Mono 响应
	 */
	@PostMapping(value = "/create", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Mono<ApiResponse<AgentKnowledgeVO>> createKnowledge(@RequestPart("agentId") String agentId,
			@RequestPart("title") String title, @RequestPart("type") String type,
			@RequestPart(value = "question", required = false) String question,
			@RequestPart(value = "content", required = false) String content,
			@RequestPart(value = "file", required = false) FilePart filePart,
			@RequestPart(value = "splitterType", required = false) String splitterType) {

		// 如果没有文件，直接同步处理
		if (filePart == null) {
			return Mono.fromCallable(() -> {
				CreateKnowledgeDTO dto = buildCreateKnowledgeDTO(agentId, title, type, question, content, null,
						splitterType);
				AgentKnowledgeVO knowledge = agentKnowledgeService.createKnowledge(dto);
				return ApiResponse.success("创建知识成功，后台向量存储开始更新，请耐心等待...", knowledge);
			}).subscribeOn(Schedulers.boundedElastic());
		}

		// 有文件时，先读取文件内容再处理
		String filename = filePart.filename();
		String fileContentType = filePart.headers().getContentType() != null
				? filePart.headers().getContentType().toString() : "application/octet-stream";

		return DataBufferUtils.join(filePart.content()).flatMap(dataBuffer -> {
			byte[] bytes = new byte[dataBuffer.readableByteCount()];
			dataBuffer.read(bytes);
			DataBufferUtils.release(dataBuffer);

			return Mono.fromCallable(() -> {
				MultipartFile multipartFile = new ByteArrayMultipartFile(bytes, filename, fileContentType);
				CreateKnowledgeDTO dto = buildCreateKnowledgeDTO(agentId, title, type, question, content, multipartFile,
						splitterType);
				AgentKnowledgeVO knowledge = agentKnowledgeService.createKnowledge(dto);
				return ApiResponse.success("创建知识成功，后台向量存储开始更新，请耐心等待...", knowledge);
			}).subscribeOn(Schedulers.boundedElastic());
		});
	}

	/**
	 * 构建创建知识的 DTO 对象
	 *
	 * @param agentId      Agent ID
	 * @param title        知识标题
	 * @param type         知识类型
	 * @param question     关联问题
	 * @param content      知识内容
	 * @param file         上传的文件对象
	 * @param splitterType 分片策略类型
	 * @return 构建完成的 CreateKnowledgeDTO
	 */
	private CreateKnowledgeDTO buildCreateKnowledgeDTO(String agentId, String title, String type, String question,
			String content, MultipartFile file, String splitterType) {
		CreateKnowledgeDTO dto = new CreateKnowledgeDTO();
		dto.setAgentId(Integer.parseInt(agentId));
		dto.setTitle(title);
		dto.setType(type);
		dto.setQuestion(question);
		dto.setContent(content);
		dto.setFile(file);
		dto.setSplitterType(splitterType);
		return dto;
	}

	/**
	 * 更新知识
	 *
	 * @param id                 知识主键 ID
	 * @param updateKnowledgeDto 更新的 DTO 对象
	 * @return 更新后的知识对象 ApiResponse
	 */
	@PutMapping("/{id}")
	public ApiResponse<AgentKnowledgeVO> updateKnowledge(@PathVariable("id") Integer id,
			@RequestBody UpdateKnowledgeDTO updateKnowledgeDto) {
		AgentKnowledgeVO knowledge = agentKnowledgeService.updateKnowledge(id, updateKnowledgeDto);
		return ApiResponse.success("更新成功", knowledge);
	}

	/**
	 * 更新知识的召回状态
	 *
	 * @param id        知识主键 ID
	 * @param isRecall  是否参与召回
	 * @return 更新结果 ApiResponse
	 */
	@PutMapping("/recall/{id}")
	public ApiResponse<AgentKnowledgeVO> updateRecallStatus(@PathVariable Integer id,
			@RequestParam(value = "isRecall") Boolean isRecall) {
		AgentKnowledgeVO agentKnowledgeVO = agentKnowledgeService.updateKnowledgeRecallStatus(id, isRecall);
		return ApiResponse.success("更新成功", agentKnowledgeVO);
	}

	/**
	 * 删除知识
	 *
	 * <p>删除操作异步执行，会等待后台删除相关资源（如向量存储）。</p>
	 *
	 * @param id 知识主键 ID
	 * @return 删除结果 ApiResponse
	 */
	@DeleteMapping("/{id}")
	public ApiResponse<Boolean> deleteKnowledge(@PathVariable("id") Integer id) {
		return agentKnowledgeService.deleteKnowledge(id) ? ApiResponse.success("删除操作已接收，等待后台删除相关资源...")
				: ApiResponse.error("删除失败");
	}

	/**
	 * 分页查询知识列表
	 *
	 * @param queryDTO 分页查询条件 DTO
	 * @return 分页结果 PageResponse
	 */
	@PostMapping("/query/page")
	public PageResponse<List<AgentKnowledgeVO>> queryByPage(@Valid @RequestBody AgentKnowledgeQueryDTO queryDTO) {
		try {
			PageResult<AgentKnowledgeVO> pageResult = agentKnowledgeService.queryByConditionsWithPage(queryDTO);
			return PageResponse.success(pageResult.getData(), pageResult.getTotal(), pageResult.getPageNum(),
					pageResult.getPageSize(), pageResult.getTotalPages());
		}
		catch (Exception e) {
			log.error("分页查询知识列表失败：{}", e.getMessage());
			return PageResponse.pageError("分页查询失败：" + e.getMessage());
		}
	}

	/**
	 * 重新执行知识的向量化操作
	 *
	 * <p>当知识向量化失败或需要更新时，可调用此接口重试。如果是文件解析则需要等待较长时间。</p>
	 *
	 * @param id 知识主键 ID
	 * @return 重试结果 ApiResponse
	 */
	@PostMapping("/retry-embedding/{id}")
	public ApiResponse<AgentKnowledgeVO> retryEmbedding(@PathVariable Integer id) {
		agentKnowledgeService.retryEmbedding(id);
		return ApiResponse.success("重试向量化操作成功，如果是文件解析需要花费点时间，请耐心等待...");
	}

}
