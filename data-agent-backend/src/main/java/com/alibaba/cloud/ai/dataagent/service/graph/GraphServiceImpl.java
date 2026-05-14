package com.alibaba.cloud.ai.dataagent.service.graph;

import com.alibaba.cloud.ai.dataagent.enums.TextType;
import com.alibaba.cloud.ai.dataagent.dto.GraphRequest;
import com.alibaba.cloud.ai.dataagent.service.agent.AgentServiceClient;
import com.alibaba.cloud.ai.dataagent.service.graph.Context.MultiTurnContextManager;
import com.alibaba.cloud.ai.dataagent.service.graph.Context.StreamContext;
import com.alibaba.cloud.ai.dataagent.vo.GraphNodeResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.Disposable;
import reactor.core.publisher.Sinks;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;

/**
 * Graph service implementation.
 *
 * <p>Handles natural language query processing by delegating to the Python Agent service.
 * The Java StateGraph workflow has been migrated to Python + LangChain + LangGraph.</p>
 *
 * <p>Core responsibilities:
 * <ul>
 *   <li>Manage stream processing contexts per threadId</li>
 *   <li>Delegate nl2sql and stream-search requests to the Python Agent service</li>
 *   <li>Manage multi-turn conversation context</li>
 * </ul>
 * </p>
 */
@Slf4j
@Service
public class GraphServiceImpl implements GraphService {

	/**
	 * Stream processing context map. Key: threadId, Value: StreamContext.
	 */
	private final ConcurrentHashMap<String, StreamContext> streamContextMap = new ConcurrentHashMap<>();

	/**
	 * Multi-turn conversation context manager.
	 */
	private final MultiTurnContextManager multiTurnContextManager;

	/**
	 * Python Agent service client for delegating requests.
	 */
	private final AgentServiceClient agentServiceClient;

	/**
	 * JSON serialization/deserialization utility.
	 */
	private final ObjectMapper objectMapper = new ObjectMapper();

	/**
	 * Constructor.
	 *
	 * @param multiTurnContextManager multi-turn conversation context manager
	 * @param agentServiceClient Python Agent service client
	 */
	public GraphServiceImpl(MultiTurnContextManager multiTurnContextManager,
			AgentServiceClient agentServiceClient) {
		this.multiTurnContextManager = multiTurnContextManager;
		this.agentServiceClient = agentServiceClient;
	}

	@Override
	public String nl2sql(String naturalQuery, String agentId) {
		log.info("Delegating nl2sql to Python Agent service for agentId: {}", agentId);
		Map<String, Object> request = Map.of(
			"query", naturalQuery,
			"agentId", agentId
		);
		return agentServiceClient.nl2sql(request).block();
	}

	@Override
	public void graphStreamProcess(Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink, GraphRequest graphRequest) {
		if (!StringUtils.hasText(graphRequest.getThreadId())) {
			graphRequest.setThreadId(UUID.randomUUID().toString());
		}
		String threadId = graphRequest.getThreadId();

		log.info("Delegating stream search to Python Agent service for threadId: {}", threadId);
		delegateToAgentService(sink, graphRequest);
	}

	@Override
	public void stopStreamProcessing(String threadId) {
		if (!StringUtils.hasText(threadId)) {
			return;
		}
		log.info("Stopping stream processing for threadId: {}", threadId);

		multiTurnContextManager.discardPending(threadId);

		StreamContext context = streamContextMap.remove(threadId);
		if (context != null) {
			context.cleanup();
			log.info("Cleaned up stream context for threadId: {}", threadId);
		}
	}

	/**
	 * Delegate stream query to Python Agent service.
	 *
	 * @param sink output event emitter
	 * @param graphRequest graph request object
	 */
	private void delegateToAgentService(Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink, GraphRequest graphRequest) {
		String agentId = graphRequest.getAgentId();
		String threadId = graphRequest.getThreadId();

		Map<String, Object> requestBody = new HashMap<>();
		requestBody.put("query", graphRequest.getQuery());
		requestBody.put("agentId", agentId);
		requestBody.put("threadId", threadId);
		requestBody.put("nl2sqlOnly", graphRequest.isNl2sqlOnly());

		Disposable disposable = agentServiceClient.streamSearch(requestBody).subscribe(
			data -> {
				try {
					Map<String, Object> dataMap = objectMapper.readValue(data,
							new TypeReference<Map<String, Object>>() {
							});
					GraphNodeResponse response = GraphNodeResponse.builder()
						.agentId(agentId)
						.threadId(threadId)
						.nodeName((String) dataMap.getOrDefault("nodeName", "AGENT_OUTPUT"))
						.text((String) dataMap.getOrDefault("text", data))
						.build();
					sink.tryEmitNext(ServerSentEvent.builder(response).build());
				}
				catch (Exception e) {
					GraphNodeResponse response = GraphNodeResponse.builder()
						.agentId(agentId)
						.threadId(threadId)
						.nodeName("AGENT_OUTPUT")
						.text(data)
						.textType(TextType.TEXT)
						.build();
					sink.tryEmitNext(ServerSentEvent.builder(response).build());
				}
			},
			error -> {
				log.error("Error from Python Agent service for threadId: {}: ", threadId, error);
				sink.tryEmitNext(ServerSentEvent
					.builder(GraphNodeResponse.error(agentId, threadId, "Error: " + error.getMessage()))
					.event(STREAM_EVENT_ERROR)
					.build());
				sink.tryEmitComplete();
			},
			() -> {
				log.info("Python Agent service stream completed for threadId: {}", threadId);
				sink.tryEmitNext(
						ServerSentEvent.builder(GraphNodeResponse.complete(agentId, threadId)).event(STREAM_EVENT_COMPLETE).build());
				sink.tryEmitComplete();
			}
		);

		// Store the disposable so it can be cancelled when client disconnects
		StreamContext context = new StreamContext();
		context.setDisposable(disposable);
		context.setSink(sink);
		streamContextMap.put(threadId, context);
	}

}
