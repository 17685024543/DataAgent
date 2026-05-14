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
package com.alibaba.cloud.ai.dataagent.service.knowledge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.Map;

/**
 * HTTP client for the Python Agent service's knowledge embedding API.
 *
 * <p>Delegates embedding and vector deletion operations to the external Python FastAPI
 * service when {@code agent-service.enabled} is {@code true}. Used by both
 * {@link com.alibaba.cloud.ai.dataagent.service.knowledge.AgentKnowledgeServiceImpl}
 * and {@link com.alibaba.cloud.ai.dataagent.service.business.BusinessKnowledgeServiceImpl}.</p>
 *
 * <p>Endpoints:
 * <ul>
 *   <li>{@code POST /knowledge/embed} - Single document embedding</li>
 *   <li>{@code POST /knowledge/delete-vector} - Delete vectors by metadata</li>
 *   <li>{@code POST /knowledge/batch-embed} - Batch document embedding</li>
 * </ul>
 * </p>
 */
@Slf4j
@Service
public class KnowledgeEmbeddingClient {

	private final WebClient webClient;

	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);

	/**
	 * Constructs the KnowledgeEmbeddingClient.
	 *
	 * @param webClientBuilder  the WebClient builder (injected from configuration)
	 * @param agentServiceUrl   the base URL of the Python Agent service
	 */
	public KnowledgeEmbeddingClient(@Qualifier("agentServiceWebClientBuilder") WebClient.Builder webClientBuilder,
			@Value("${agent-service.url}") String agentServiceUrl) {
		this.webClient = webClientBuilder.baseUrl(agentServiceUrl).build();
		log.info("KnowledgeEmbeddingClient initialized with base URL: {}", agentServiceUrl);
	}

	/**
	 * Calls the Python service to embed a single knowledge document.
	 *
	 * <p>POST /knowledge/embed with the embedding request body.</p>
	 *
	 * @param request the embedding request body as a map (serialized to JSON)
	 * @return the response body as a JSON string, or null if the call fails
	 */
	public String embed(Map<String, Object> request) {
		log.debug("Calling knowledge embed endpoint at /knowledge/embed");
		try {
			return webClient.post()
				.uri("/api/knowledge/embed")
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(request)
				.retrieve()
				.bodyToMono(String.class)
				.timeout(REQUEST_TIMEOUT)
				.block();
		}
		catch (Exception ex) {
			log.error("Failed to call /knowledge/embed: {}", ex.getMessage(), ex);
			return null;
		}
	}

	/**
	 * Calls the Python service to delete vectors by metadata.
	 *
	 * <p>POST /knowledge/delete-vector with the deletion request body.</p>
	 *
	 * @param request the deletion request body as a map (serialized to JSON)
	 * @return the response body as a JSON string, or null if the call fails
	 */
	public String deleteVector(Map<String, Object> request) {
		log.debug("Calling knowledge delete-vector endpoint at /knowledge/delete-vector");
		try {
			return webClient.post()
				.uri("/api/knowledge/delete-vector")
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(request)
				.retrieve()
				.bodyToMono(String.class)
				.timeout(REQUEST_TIMEOUT)
				.block();
		}
		catch (Exception ex) {
			log.error("Failed to call /knowledge/delete-vector: {}", ex.getMessage(), ex);
			return null;
		}
	}

	/**
	 * Calls the Python service to batch-embed multiple knowledge documents.
	 *
	 * <p>POST /knowledge/batch-embed with the batch embedding request body.</p>
	 *
	 * @param request the batch embedding request body as a map (serialized to JSON)
	 * @return the response body as a JSON string, or null if the call fails
	 */
	public String batchEmbed(Map<String, Object> request) {
		log.debug("Calling knowledge batch-embed endpoint at /knowledge/batch-embed");
		try {
			return webClient.post()
				.uri("/api/knowledge/batch-embed")
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(request)
				.retrieve()
				.bodyToMono(String.class)
				.timeout(REQUEST_TIMEOUT)
				.block();
		}
		catch (Exception ex) {
			log.error("Failed to call /knowledge/batch-embed: {}", ex.getMessage(), ex);
			return null;
		}
	}

}
