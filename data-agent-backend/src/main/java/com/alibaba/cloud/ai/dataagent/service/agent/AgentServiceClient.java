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

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * HTTP client for calling the Python Agent service.
 *
 * Delegates stream and nl2sql requests to an external Python FastAPI service
 * running at the configured URL. Supports W3C traceparent header propagation
 * from the current OpenTelemetry context.
 */
@Slf4j
@Service
public class AgentServiceClient {

	private final WebClient webClient;

	private final String agentServiceUrl;

	/**
	 * Constructs the AgentServiceClient.
	 *
	 * @param webClientBuilder the WebClient builder (injected from configuration)
	 * @param agentServiceUrl the base URL of the Python Agent service
	 */
	public AgentServiceClient(@Qualifier("agentServiceWebClientBuilder") WebClient.Builder webClientBuilder,
			@Value("${agent-service.url}") String agentServiceUrl) {
		this.webClient = webClientBuilder.baseUrl(agentServiceUrl).build();
		this.agentServiceUrl = agentServiceUrl;
		log.info("AgentServiceClient initialized with base URL: {}", agentServiceUrl);
	}

	/**
	 * Calls the Python Agent service's stream endpoint for real-time SSE events.
	 *
	 * POST /agent/stream with JSON body; returns a Flux of raw SSE data strings.
	 *
	 * @param request the request body as a map (will be serialized to JSON)
	 * @return Flux of SSE event data strings from the Python service
	 */
	public Flux<String> streamSearch(Map<String, Object> request) {
		log.debug("Calling agent service stream endpoint at {}/agent/stream", agentServiceUrl);

		return webClient.post()
			.uri("/api/agent/stream")
			.contentType(MediaType.APPLICATION_JSON)
			.headers(this::propagateTraceparent)
			.bodyValue(request)
			.retrieve()
			.bodyToFlux(String.class)
			.doOnError(error -> log.error("Error calling agent service stream endpoint: {}", error.getMessage()));
	}

	/**
	 * Calls the Python Agent service's nl2sql endpoint for synchronous SQL generation.
	 *
	 * POST /agent/nl2sql with JSON body; returns a Mono containing the JSON response.
	 *
	 * @param request the request body as a map (will be serialized to JSON)
	 * @return Mono of the JSON response string from the Python service
	 */
	public Mono<String> nl2sql(Map<String, Object> request) {
		log.debug("Calling agent service nl2sql endpoint at {}/agent/nl2sql", agentServiceUrl);

		return webClient.post()
			.uri("/api/agent/nl2sql")
			.contentType(MediaType.APPLICATION_JSON)
			.headers(this::propagateTraceparent)
			.bodyValue(request)
			.retrieve()
			.bodyToMono(String.class)
			.doOnError(error -> log.error("Error calling agent service nl2sql endpoint: {}", error.getMessage()));
	}

	/**
	 * Extracts the W3C traceparent header from the current OpenTelemetry context
	 * and sets it on the outgoing request headers.
	 *
	 * The traceparent format is: version-traceId-spanId-traceFlags (e.g., "00-<traceId>-<spanId>-01")
	 *
	 * @param headers the outgoing request headers
	 */
	private void propagateTraceparent(org.springframework.http.HttpHeaders headers) {
		Span currentSpan = Span.current();
		if (currentSpan != null) {
			SpanContext spanContext = currentSpan.getSpanContext();
			if (spanContext.isValid()) {
				String traceparent = String.format("00-%s-%s-%s", spanContext.getTraceId(), spanContext.getSpanId(),
						spanContext.getTraceFlags());
				headers.set("traceparent", traceparent);
				log.debug("Propagated traceparent header: {}", traceparent);
			}
		}
	}

}
