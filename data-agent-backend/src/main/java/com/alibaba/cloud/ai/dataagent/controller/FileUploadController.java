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

import com.alibaba.cloud.ai.dataagent.properties.FileStorageProperties;
import com.alibaba.cloud.ai.dataagent.service.file.FileStorageService;
import com.alibaba.cloud.ai.dataagent.vo.UploadResponse;
import org.springframework.http.server.reactive.ServerHttpRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Mono;

/**
 * 文件上传控制器
 *
 * <p>处理文件上传和文件下载（预览）请求，当前支持头像图片上传和通用文件获取。</p>
 *
 * <p>请求路径前缀: {@code /api/upload}</p>
 *
 * @author Makoto
 * @since 2025/9/19
 */
@Slf4j
@RestController
@RequestMapping("/api/upload")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class FileUploadController {

	/** 文件存储配置属性，包含路径前缀、大小限制等 */
	private final FileStorageProperties fileStorageProperties;

	/** 文件存储服务，处理文件的上传和读取 */
	private final FileStorageService fileStorageService;

	/**
	 * 上传头像图片
	 *
	 * <p>校验文件类型（仅支持图片）和大小，存储到指定目录后返回文件访问 URL。</p>
	 *
	 * @param file 上传的图片文件（multipart/form-data）
	 * @return 包含文件 URL 和文件名的 UploadResponse
	 */
	@PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Mono<ResponseEntity<UploadResponse>> uploadAvatar(@RequestPart("file") FilePart file) {
		// 验证文件类型-只支持图片
		String contentType = file.headers().getContentType() != null ? file.headers().getContentType().toString()
				: null;
		if (contentType == null || !contentType.startsWith("image/")) {
			return Mono.just(ResponseEntity.badRequest().body(UploadResponse.error("只支持图片文件")));
		}

		// 校验文件大小是否超过限制
		if (file.headers().getContentLength() > fileStorageProperties.getImageSize()) {
			return Mono.just(ResponseEntity.badRequest().body(UploadResponse.error("图片大小超过最大限制")));
		}

		// 使用文件存储服务存储文件到 avatars 目录
		return fileStorageService.storeFile(file, "avatars").map(filePath -> {
			String fileUrl = fileStorageService.getFileUrl(filePath);
			// 从完整路径中提取文件名
			String filename = filePath.substring(filePath.lastIndexOf("/") + 1);
			return ResponseEntity.ok(UploadResponse.ok("上传成功", fileUrl, filename));
		}).onErrorResume(e -> {
			log.error("头像上传失败", e);
			return Mono
				.just(ResponseEntity.internalServerError().body(UploadResponse.error("上传失败: " + e.getMessage())));
		});
	}

	/**
	 * 获取已上传的文件
	 *
	 * <p>根据请求路径解析文件在服务器上的存储路径，读取文件内容并返回。</p>
	 *
	 * @param request HTTP 请求，用于提取文件路径
	 * @return 文件内容的字节数组 ResponseEntity
	 */
	@GetMapping("/**")
	public ResponseEntity<byte[]> getFile(ServerHttpRequest request) {
		try {
			// 获取 @RequestMapping 的基础路径
			String requestMapPath = this.getClass().getAnnotation(RequestMapping.class).value()[0];
			String requestPath = request.getPath().value();
			String urlPrefix = fileStorageProperties.getUrlPrefix();
			String requestPrefix = requestMapPath + urlPrefix + "/";

			// 校验请求路径是否以合法前缀开头
			if (!requestPath.startsWith(requestPrefix)) {
				return ResponseEntity.badRequest().build();
			}

			// 提取相对于存储根目录的路径
			String filePath = requestPath.substring(requestPrefix.length());
			if (filePath.isBlank()) {
				return ResponseEntity.badRequest().build();
			}

			// 路径安全检查：解析后的完整路径必须在基础路径之下，防止路径穿越攻击
			Path basePath = fileStorageProperties.getLocalBasePath().toAbsolutePath().normalize();
			Path fullPath = basePath.resolve(filePath).normalize();
			if (!fullPath.startsWith(basePath)) {
				return ResponseEntity.status(403).build();
			}

			// 检查文件是否存在且不是目录
			if (!Files.exists(fullPath) || Files.isDirectory(fullPath)) {
				return ResponseEntity.notFound().build();
			}

			// 读取文件内容并设置 Content-Type
			byte[] fileContent = Files.readAllBytes(fullPath);
			String contentType = Files.probeContentType(fullPath);

			return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(contentType != null ? contentType : "application/octet-stream"))
				.body(fileContent);

		}
		catch (IOException e) {
			log.error("文件读取失败", e);
			return ResponseEntity.internalServerError().build();
		}
	}
}
