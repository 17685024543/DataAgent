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
package com.alibaba.cloud.ai.dataagent.service.aimodelconfig;

import com.alibaba.cloud.ai.dataagent.enums.ModelType;
import com.alibaba.cloud.ai.dataagent.dto.ModelConfigDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * AI 模型注册中心
 *
 * <p>负责管理 {@link ChatClient} 和 {@link EmbeddingModel} 的全局单例实例，采用懒加载 + 双重检查锁定模式实现线程安全的初始化。
 * 当用户通过控制台切换模型配置时，可通过 {@link #refreshChat()} 和 {@link #refreshEmbedding()} 方法清除缓存，
 * 下次访问时自动根据最新的激活配置重新创建模型实例。</p>
 *
 * <p>在项目中的位置：模型配置模块的核心组件，被 {@link ModelConfigOpsService} 调用以实现配置热切换。</p>
 *
 * <p>输入：{@link ModelConfigDataService} 提供的激活模型配置 {@link com.alibaba.cloud.ai.dataagent.dto.ModelConfigDTO}</p>
 * <p>输出：全局的 {@link ChatClient} 和 {@link EmbeddingModel} 实例</p>
 *
 * @see DynamicModelFactory
 * @see ModelConfigDataService
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiModelRegistry {

	private final DynamicModelFactory modelFactory;

	private final ModelConfigDataService modelConfigDataService;

	/** 聊天模型客户端缓存，使用 volatile 保证多线程可见性 */
	private volatile ChatClient currentChatClient;

	/** 嵌入模型缓存，使用 volatile 保证多线程可见性 */
	private volatile EmbeddingModel currentEmbeddingModel;

	/**
	 * 获取全局 {@link ChatClient} 实例（懒加载 + 双重检查锁定）
	 *
	 * <p>首次调用时从 {@link ModelConfigDataService} 查询激活的聊天模型配置，
	 * 通过 {@link DynamicModelFactory} 创建对应的 {@link ChatModel} 并构建 {@link ChatClient}。</p>
	 *
	 * <p>如果未找到激活配置或初始化失败，将抛出运行时异常提示用户配置模型。</p>
	 *
	 * @return 全局 ChatClient 实例
	 * @throws RuntimeException 如果没有找到激活的聊天模型配置或初始化失败
	 */
	public ChatClient getChatClient() {
		if (currentChatClient == null) {
			synchronized (this) {
				if (currentChatClient == null) {
					log.info("Initializing global ChatClient...");
					try {
						ModelConfigDTO config = modelConfigDataService.getActiveConfigByType(ModelType.CHAT);
						if (config != null) {
							ChatModel chatModel = modelFactory.createChatModel(config);
							// 核心：基于新 Model 创建新 Client，彻底消除旧参数缓存
							currentChatClient = ChatClient.builder(chatModel).build();
						}
					}
					catch (Exception e) {
						log.error("Failed to initialize ChatClient: {}", e.getMessage(), e);
					}

					// 兜底：如果还没初始化成功，抛出运行时异常，提示用户配置
					if (currentChatClient == null) {
						throw new RuntimeException(
								"No active CHAT model configured. Please configure it in the dashboard.");
					}
				}
			}
		}
		return currentChatClient;
	}

	/**
	 * 获取全局 {@link EmbeddingModel} 实例（懒加载 + 双重检查锁定）
	 *
	 * <p>首次调用时从 {@link ModelConfigDataService} 查询激活的嵌入模型配置，
	 * 通过 {@link DynamicModelFactory} 创建对应的 {@link EmbeddingModel}。</p>
	 *
	 * <p>如果初始化失败，返回一个哑元的 {@link DummyEmbeddingModel} 实例，
	 * 用于在启动阶段防止 {@code VectorStore} 初始化时因模型为 null 而报错。</p>
	 *
	 * @return 全局 EmbeddingModel 实例
	 */
	public EmbeddingModel getEmbeddingModel() {
		if (currentEmbeddingModel == null) {
			synchronized (this) {
				if (currentEmbeddingModel == null) {
					log.info("Initializing global EmbeddingModel...");
					try {
						ModelConfigDTO config = modelConfigDataService.getActiveConfigByType(ModelType.EMBEDDING);
						if (config != null) {
							currentEmbeddingModel = modelFactory.createEmbeddingModel(config);
						}
					}
					catch (Exception e) {
						log.error("Failed to initialize EmbeddingModel: {}", e.getMessage());
					}

					// 兜底：为了防止 VectorStore Starter 启动时调用 dimensions() 报错
					// 我们必须返回一个"哑巴"模型，而不是 null 或 抛异常
					if (currentEmbeddingModel == null) {
						log.warn("Using DummyEmbeddingModel for fallback.");
						currentEmbeddingModel = new DummyEmbeddingModel();
					}
				}
			}
		}
		return currentEmbeddingModel;
	}

	/**
	 * 刷新聊天模型缓存
	 *
	 * <p>将 {@link #currentChatClient} 置为 null，下次调用 {@link #getChatClient()} 时
	 * 会根据最新的激活配置重新创建模型实例。常用于用户切换聊天模型配置后的热切换场景。</p>
	 */
	public void refreshChat() {
		this.currentChatClient = null;
		log.info("Chat cache cleared.");
	}

	/**
	 * 刷新嵌入模型缓存
	 *
	 * <p>将 {@link #currentEmbeddingModel} 置为 null，下次调用 {@link #getEmbeddingModel()} 时
	 * 会根据最新的激活配置重新创建模型实例。常用于用户切换嵌入模型配置后的热切换场景。</p>
	 */
	public void refreshEmbedding() {
		this.currentEmbeddingModel = null;
		log.info("Embedding cache cleared.");
	}

	/**
	 * 哑元嵌入模型（内部类）
	 *
	 * <p>仅在系统启动阶段且未配置激活的嵌入模型时作为临时占位符使用。
	 * 所有嵌入操作方法均返回空结果，但 {@link #dimensions()} 返回 1536（OpenAI 标准维度），
	 * 以骗过 {@code VectorStore} 的初始化维度检查，防止启动崩溃。</p>
	 *
	 * <p>注意：当用户真正调用 {@link #embed(String)} 等方法时仍会抛出异常，
	 * 提示用户必须先配置嵌入模型。</p>
	 */
	private static class DummyEmbeddingModel implements EmbeddingModel {

		/**
		 * 哑元嵌入模型的 call 方法
		 *
		 * <p>调用时直接抛出异常，因为该模型仅作为启动占位符，不应执行实际操作。
		 *
		 * @param request 嵌入请求
		 * @return 从不返回，总是抛出异常
		 * @throws RuntimeException 提示用户配置激活的嵌入模型
		 */
		@Override
		public EmbeddingResponse call(EmbeddingRequest request) {
			throw new RuntimeException("No active EMBEDDING model. Please configure it first!");
		}

		/**
		 * 单文档嵌入（哑元实现）
		 *
		 * @param document 输入文档
		 * @return 空数组
		 */
		@Override
		public float[] embed(Document document) {
			return new float[0];
		}

		/**
		 * 单文本嵌入（哑元实现）
		 *
		 * @param text 输入文本
		 * @return 空数组
		 */
		@Override
		public float[] embed(String text) {
			return new float[0];
		}

		/**
		 * 批量文本嵌入（哑元实现）
		 *
		 * @param texts 输入文本列表
		 * @return 空列表
		 */
		@Override
		public List<float[]> embed(List<String> texts) {
			return List.of();
		}

		/**
		 * 批量嵌入响应（哑元实现）
		 *
		 * @param texts 输入文本列表
		 * @return null
		 */
		@Override
		public EmbeddingResponse embedForResponse(List<String> texts) {
			return null;
		}

		/**
		 * 获取嵌入向量维度
		 *
		 * <p>关键：返回 1536（OpenAI 的标准维度），用于骗过向量库的初始化检查，
		 * 防止在未配置实际嵌入模型时启动崩溃。</p>
		 *
		 * @return 1536
		 */
		@Override
		public int dimensions() {
			return 1536;
		}

	}

}
