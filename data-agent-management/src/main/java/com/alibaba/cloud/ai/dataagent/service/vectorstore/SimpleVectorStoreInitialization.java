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
package com.alibaba.cloud.ai.dataagent.service.vectorstore;

import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * SimpleVectorStore 本地文件持久化初始化类。
 * <p>
 * 实现了 Spring 的 {@link ApplicationRunner} 和 {@link DisposableBean} 接口，
 * 在应用启动时从本地文件加载向量数据库，在应用关闭时将向量数据库序列化到本地文件。
 * 这提供了开箱即用的本地向量存储持久化能力，无需依赖外部数据库。
 * <p>
 * 适用场景：开发环境、测试环境或轻量级部署场景，不推荐在生产环境使用。
 * <p>
 * 在项目中的位置：由 Spring Boot 自动调用，嵌入到应用生命周期中。
 *
 * @author David Yu
 * @since 2025/10/30
 */
@Slf4j
@RequiredArgsConstructor
public class SimpleVectorStoreInitialization implements ApplicationRunner, DisposableBean {

	/**
	 * 本地 SimpleVectorStore 实例，用于加载和持久化向量数据。
	 */
	private final SimpleVectorStore vectorStore;

	/**
	 * DataAgent 系统配置属性，包含向量存储文件路径等配置。
	 */
	private final DataAgentProperties properties;

	/**
	 * 从本地文件加载向量数据库。
	 * <p>
	 * 如果配置的文件路径不存在，则跳过加载（首次启动时正常行为）。
	 */
	public void load() {
		// 获取配置的本地文件路径
		File file = new File(properties.getVectorStore().getFilePath());

		// 文件不存在时跳过（首次启动无需加载）
		if (!file.exists()) {
			log.info("No locally serialized vector database file was found.");
			return;
		}

		try {
			// 从文件反序列化加载向量数据到内存
			vectorStore.load(file);
		}
		catch (Throwable throwable) {
			log.error("Failed to load the locally serialized vector database file.", throwable);
		}
	}

	/**
	 * 将内存中的向量数据库序列化保存到本地文件。
	 * <p>
	 * 确保保存目录存在，如果目标文件不存在则自动创建。
	 */
	public void save() {
		log.info("Serialize the vector database to a local file.");
		// 构建文件路径
		Path path = Paths.get(properties.getVectorStore().getFilePath());

		try {
			// 确保父目录存在，如果目录树不存在则创建
			Files.createDirectories(path.getParent());

			// 如果文件不存在则自动创建空文件
			if (!Files.exists(path)) {
				Files.createFile(path);
			}

			// 将内存中的向量存储数据序列化写入文件
			vectorStore.save(path.toFile());
		}
		catch (Throwable t) {
			log.error("An exception occurred while serializing the vector database to a local file.", t);
		}
	}

	/**
	 * Spring Boot 应用启动回调，自动加载持久化的向量数据。
	 * <p>
	 * 在应用启动完成后被 Spring 框架调用。
	 *
	 * @param args 应用启动参数
	 */
	@Override
	public void run(ApplicationArguments args) throws Exception {
		// 启动时加载本地持久化的向量数据
		this.load();
	}

	/**
	 * Spring Bean 销毁回调，将向量数据持久化到本地文件。
	 * <p>
	 * 在应用关闭或容器销毁时被 Spring 框架调用，确保数据不丢失。
	 */
	@Override
	public void destroy() {
		// 销毁时保存内存中的向量数据到本地文件
		this.save();
	}

}
