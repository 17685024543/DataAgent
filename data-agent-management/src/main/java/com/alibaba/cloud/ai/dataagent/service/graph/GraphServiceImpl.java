package com.alibaba.cloud.ai.dataagent.service.graph;

import com.alibaba.cloud.ai.dataagent.service.langfuse.LangfuseService;
import com.alibaba.cloud.ai.dataagent.enums.TextType;
import com.alibaba.cloud.ai.dataagent.workflow.node.PlannerNode;
import com.alibaba.cloud.ai.dataagent.dto.GraphRequest;
import com.alibaba.cloud.ai.dataagent.service.graph.Context.MultiTurnContextManager;
import com.alibaba.cloud.ai.dataagent.service.graph.Context.StreamContext;
import com.alibaba.cloud.ai.dataagent.vo.GraphNodeResponse;
import com.alibaba.cloud.ai.graph.*;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import io.opentelemetry.api.trace.Span;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;

/**
 * 图谱服务实现类
 *
 * 模块职责：处理自然语言查询与状态图（StateGraph）的交互，是DataAgent系统的核心组件。
 *          主要负责：接收用户查询、管理流式处理上下文、执行状态图、处理人机协同反馈。
 *
 * 依赖关系：
 * - 依赖StateGraph定义工作流节点和流程
 * - 依赖MultiTurnContextManager管理多轮对话上下文
 * - 依赖LangfuseService进行可观测性追踪
 * - 被GraphController调用
 *
 * 实现思路：
 * 1. 使用Spring AI的StateGraph构建工作流，编译为CompiledGraph后执行
 * 2. 通过ConcurrentHashMap管理每个会话的流式上下文
 * 3. 支持人机协同反馈机制（Human-in-the-Loop）
 * 4. 集成Langfuse进行LLM调用追踪和成本统计
 *
 * 核心流程：
 * - nl2sql模式：同步执行，直接返回SQL结果
 * - graphStreamProcess模式：异步流式执行，实时推送节点执行进度和结果
 */
@Slf4j
@Service
public class GraphServiceImpl implements GraphService {

	/**
	 * 已编译的状态图实例
	 * StateGraph定义了工作流的节点和连接关系，编译后可执行
	 */
	private final CompiledGraph compiledGraph;

	/**
	 * 异步任务执行器
	 * 用于提交异步操作，避免阻塞主线程
	 */
	private final ExecutorService executor;

	/**
	 * 流式处理上下文映射表
	 * key为threadId（会话标识），value为对应的StreamContext
	 * 使用ConcurrentHashMap保证线程安全
	 */
	private final ConcurrentHashMap<String, StreamContext> streamContextMap = new ConcurrentHashMap<>();

	/**
	 * 多轮对话上下文管理器
	 * 负责维护每个会话的历史对话记录，支持上下文感知的查询
	 */
	private final MultiTurnContextManager multiTurnContextManager;

	/**
	 * Langfuse可观测性服务
	 * 用于记录LLM调用、追踪执行链路、统计token消耗
	 */
	private final LangfuseService langfuseReporter;

	/**
	 * 构造函数，初始化图谱服务
	 *
	 * @param stateGraph 状态图定义，包含工作流节点和连接关系
	 * @param executorService 异步任务执行器
	 * @param multiTurnContextManager 多轮对话上下文管理器
	 * @param langfuseReporter Langfuse可观测性服务
	 * @throws GraphStateException 如果图谱编译失败
	 */
	public GraphServiceImpl(StateGraph stateGraph, ExecutorService executorService,
			MultiTurnContextManager multiTurnContextManager, LangfuseService langfuseReporter)
			throws GraphStateException {
		// 编译状态图，并在HUMAN_FEEDBACK_NODE节点前设置中断点
		// 这样可以在执行计划生成后暂停，等待用户反馈
		this.compiledGraph = stateGraph.compile(CompileConfig.builder().interruptBefore(HUMAN_FEEDBACK_NODE).build());
		this.executor = executorService;
		this.multiTurnContextManager = multiTurnContextManager;
		this.langfuseReporter = langfuseReporter;
	}

	/**
	 * 自然语言转SQL（同步模式）
	 *
	 * 此方法将用户的自然语言查询转换为SQL语句，直接返回结果。
	 * 适用于不需要实时流式反馈的场景。
	 *
	 * @param naturalQuery 用户的自然语言查询文本（如："查询最近30天的订单数量"）
	 * @param agentId 智能体ID，标识使用哪个智能体进行处理
	 * @return 生成的SQL代码字符串
	 * @throws GraphRunnerException 图谱执行过程中发生异常
	 */
	@Override
	public String nl2sql(String naturalQuery, String agentId) throws GraphRunnerException {
		// 构建状态图执行所需的参数
		Map<String, Object> inputs = Map.of(
			IS_ONLY_NL2SQL, true,      // 标记为仅NL2SQL模式
			INPUT_KEY, naturalQuery,    // 用户查询
			AGENT_ID, agentId          // 智能体ID
		);

		// 执行状态图并获取执行结果状态
		OverAllState state = compiledGraph
			.invoke(inputs, RunnableConfig.builder().build())
			.orElseThrow();  // 如果执行失败则抛出异常

		// 从状态中提取生成的SQL结果
		return state.value(SQL_GENERATE_OUTPUT, "");
	}

	/**
	 * 流式处理查询请求（异步模式）
	 *
	 * 此方法是图谱流式查询的核心入口，支持两种场景：
	 * 1. 新查询请求：初始化上下文并启动状态图执行
	 * 2. 人机反馈请求：用户对执行计划进行修正后继续执行
	 *
	 * @param sink 输出事件流发射器，用于向前端推送流式响应
	 * @param graphRequest 图谱请求对象，包含查询文本、Agent ID、线程ID等信息
	 */
	@Override
	public void graphStreamProcess(Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink, GraphRequest graphRequest) {
		// 如果请求中没有threadId，则自动生成一个UUID作为会话标识
		if (!StringUtils.hasText(graphRequest.getThreadId())) {
			graphRequest.setThreadId(UUID.randomUUID().toString());
		}
		String threadId = graphRequest.getThreadId();

		// 获取或创建该线程的流式上下文
		// computeIfAbsent保证每个threadId只有一个StreamContext
		StreamContext context = streamContextMap.computeIfAbsent(threadId, k -> new StreamContext());
		context.setSink(sink);

		// 判断是否为人机反馈请求
		if (StringUtils.hasText(graphRequest.getHumanFeedbackContent())) {
			// 用户提供了反馈，处理反馈并继续执行
			handleHumanFeedback(graphRequest);
		}
		else {
			// 新的查询请求
			handleNewProcess(graphRequest);
		}
	}

	/**
	 * 停止指定会话的流式处理
	 *
	 * 当客户端断开连接或任务完成时调用此方法清理资源。
	 *
	 * @param threadId 会话线程ID
	 */
	@Override
	public void stopStreamProcessing(String threadId) {
		if (!StringUtils.hasText(threadId)) {
			return;
		}
		log.info("Stopping stream processing for threadId: {}", threadId);

		// 丢弃待处理的上下文
		multiTurnContextManager.discardPending(threadId);

		// 原子性地从映射表中移除上下文（线程安全）
		StreamContext context = streamContextMap.remove(threadId);

		if (context != null) {
			// 结束Langfuse追踪span
			if (context.getSpan() != null && context.getSpan().isRecording()) {
				langfuseReporter.endSpanSuccess(context.getSpan(), threadId, context.getCollectedOutput());
			}
			// 清理上下文资源
			context.cleanup();
			log.info("Cleaned up stream context for threadId: {}", threadId);
		}
	}

	/**
	 * 处理全新的查询请求
	 *
	 * 核心流程：
	 * 1. 参数校验
	 * 2. 获取或创建流式上下文
	 * 3. 开启Langfuse追踪
	 * 4. 构建多轮对话上下文
	 * 5. 提交状态图执行
	 * 6. 订阅输出流并转发结果
	 *
	 * @param graphRequest 图谱请求对象
	 */
	private void handleNewProcess(GraphRequest graphRequest) {
		String query = graphRequest.getQuery();
		String agentId = graphRequest.getAgentId();
		String threadId = graphRequest.getThreadId();
		boolean nl2sqlOnly = graphRequest.isNl2sqlOnly();
		boolean humanReviewEnabled = graphRequest.isHumanFeedback() && !nl2sqlOnly;

		// 参数校验
		if (!StringUtils.hasText(threadId) || !StringUtils.hasText(agentId) || !StringUtils.hasText(query)) {
			throw new IllegalArgumentException("Invalid arguments: threadId, agentId, and query must be provided");
		}

		// 获取流式上下文
		StreamContext context = streamContextMap.get(threadId);
		if (context == null || context.getSink() == null) {
			throw new IllegalStateException("StreamContext not found for threadId: " + threadId);
		}

		// 检查上下文是否已被清理
		if (context.isCleaned()) {
			log.warn("StreamContext already cleaned for threadId: {}, skipping stream start", threadId);
			return;
		}

		// 开始Langfuse追踪，记录本次查询的完整生命周期
		Span span = langfuseReporter.startLLMSpan("graph-stream", graphRequest);
		context.setSpan(span);

		// 构建多轮对话上下文字符串，用于注入到LLM提示词中
		String multiTurnContext = multiTurnContextManager.buildContext(threadId);

		// 标记本轮对话开始
		multiTurnContextManager.beginTurn(threadId, query);

		// 构建状态图输入参数
		Map<String, Object> inputs = Map.of(
			IS_ONLY_NL2SQL, nl2sqlOnly,
			INPUT_KEY, query,
			AGENT_ID, agentId,
			HUMAN_REVIEW_ENABLED, humanReviewEnabled,
			MULTI_TURN_CONTEXT, multiTurnContext,
			TRACE_THREAD_ID, threadId
		);

		// 提交状态图流式执行
		Flux<NodeOutput> nodeOutputFlux = compiledGraph.stream(
				inputs,
				RunnableConfig.builder().threadId(threadId).build());

		// 订阅输出流，处理返回结果
		subscribeToFlux(context, nodeOutputFlux, graphRequest, agentId, threadId);
	}

	/**
	 * 处理人机反馈请求
	 *
	 * 当用户拒绝执行计划并提交修正反馈时调用此方法：
	 * 1. 如果计划被拒绝，回滚到上一轮对话状态
	 * 2. 将反馈内容注入状态图
	 * 3. 更新多轮对话上下文
	 * 4. 从中断点恢复状态图执行
	 *
	 * @param graphRequest 包含反馈信息的图谱请求对象
	 */
	private void handleHumanFeedback(GraphRequest graphRequest) {
		String agentId = graphRequest.getAgentId();
		String threadId = graphRequest.getThreadId();
		String feedbackContent = graphRequest.getHumanFeedbackContent();

		// 参数校验
		if (!StringUtils.hasText(threadId) || !StringUtils.hasText(agentId) || !StringUtils.hasText(feedbackContent)) {
			throw new IllegalArgumentException("Invalid arguments for human feedback");
		}

		// 获取流式上下文
		StreamContext context = streamContextMap.get(threadId);
		if (context == null || context.getSink() == null) {
			throw new IllegalStateException("StreamContext not found for threadId: " + threadId);
		}

		// 检查上下文是否已被清理
		if (context.isCleaned()) {
			log.warn("StreamContext already cleaned for threadId: {}, skipping feedback", threadId);
			return;
		}

		// 开始Langfuse追踪
		Span span = langfuseReporter.startLLMSpan("graph-feedback", graphRequest);
		context.setSpan(span);

		// 构建反馈数据
		Map<String, Object> feedbackData = Map.of(
			"feedback", !graphRequest.isRejectedPlan(),  // true表示接受计划，false表示拒绝
			"feedback_content", feedbackContent          // 用户反馈内容
		);

		// 如果用户拒绝了当前计划，回滚到上一轮对话
		if (graphRequest.isRejectedPlan()) {
			multiTurnContextManager.restartLastTurn(threadId);
		}

		// 准备状态更新数据
		Map<String, Object> stateUpdate = new HashMap<>();
		stateUpdate.put(HUMAN_FEEDBACK_DATA, feedbackData);
		stateUpdate.put(MULTI_TURN_CONTEXT, multiTurnContextManager.buildContext(threadId));

		// 更新状态图中断点状态
		RunnableConfig baseConfig = RunnableConfig.builder().threadId(threadId).build();
		RunnableConfig updatedConfig;
		try {
			updatedConfig = compiledGraph.updateState(baseConfig, stateUpdate);
		}
		catch (Exception e) {
			throw new IllegalStateException("Failed to update graph state for human feedback", e);
		}

		// 携带反馈元数据，从中断点恢复执行
		RunnableConfig resumeConfig = RunnableConfig.builder(updatedConfig)
			.addMetadata(RunnableConfig.HUMAN_FEEDBACK_METADATA_KEY, feedbackData)
			.build();

		// 从中断点继续订阅输出流
		Flux<NodeOutput> nodeOutputFlux = compiledGraph.stream(null, resumeConfig);
		subscribeToFlux(context, nodeOutputFlux, graphRequest, agentId, threadId);
	}

	/**
	 * 订阅状态图输出流
	 *
	 * 异步订阅状态图的输出流，处理流式返回结果。
	 * 使用synchronized确保线程安全，避免资源泄漏。
	 *
	 * @param context 流式处理上下文
	 * @param nodeOutputFlux 状态图节点输出流
	 * @param graphRequest 图谱请求对象
	 * @param agentId 智能体ID
	 * @param threadId 线程ID
	 */
	private void subscribeToFlux(StreamContext context, Flux<NodeOutput> nodeOutputFlux, GraphRequest graphRequest,
			String agentId, String threadId) {
		CompletableFuture.runAsync(() -> {
			// 在订阅前检查上下文是否已清理
			if (context.isCleaned()) {
				log.debug("StreamContext cleaned before subscription for threadId: {}", threadId);
				return;
			}

			// 订阅输出流
			Disposable disposable = nodeOutputFlux.subscribe(
				output -> handleNodeOutput(graphRequest, output),    // 处理正常输出
				error -> handleStreamError(agentId, threadId, error), // 处理错误
				() -> handleStreamComplete(agentId, threadId)       // 处理完成
			);

			// 原子性地设置Disposable
			synchronized (context) {
				if (context.isCleaned()) {
					// 上下文已清理，取消订阅
					if (disposable != null && !disposable.isDisposed()) {
						disposable.dispose();
					}
				}
				else {
					// 保存Disposable引用，便于后续取消
					context.setDisposable(disposable);
				}
			}
		}, executor);
	}

	/**
	 * 处理流式错误
	 *
	 * 当流式处理发生错误时调用此方法：
	 * 1. 从映射表中移除上下文
	 * 2. 结束Langfuse追踪（标记失败）
	 * 3. 向前端推送错误事件
	 * 4. 清理资源
	 *
	 * @param agentId 智能体ID
	 * @param threadId 线程ID
	 * @param error 错误信息
	 */
	private void handleStreamError(String agentId, String threadId, Throwable error) {
		log.error("Error in stream processing for threadId: {}: ", threadId, error);

		// 原子性移除上下文
		StreamContext context = streamContextMap.remove(threadId);

		if (context != null && !context.isCleaned()) {
			// 结束Langfuse追踪（标记为失败）
			if (context.getSpan() != null) {
				langfuseReporter.endSpanError(context.getSpan(), threadId,
						error instanceof Exception ? (Exception) error : new RuntimeException(error));
			}

			// 向前端推送错误事件
			if (context.getSink() != null && context.getSink().currentSubscriberCount() > 0) {
				context.getSink().tryEmitNext(ServerSentEvent
					.builder(GraphNodeResponse.error(agentId, threadId, "Error: " + error.getMessage()))
					.event(STREAM_EVENT_ERROR)
					.build());
				context.getSink().tryEmitComplete();
			}

			// 清理资源
			context.cleanup();
		}
	}

	/**
	 * 处理流式完成
	 *
	 * 当流式处理正常完成时调用此方法：
	 * 1. 标记对话完成
	 * 2. 从映射表中移除上下文
	 * 3. 结束Langfuse追踪（标记成功）
	 * 4. 向前端推送完成事件
	 * 5. 清理资源
	 *
	 * @param agentId 智能体ID
	 * @param threadId 线程ID
	 */
	private void handleStreamComplete(String agentId, String threadId) {
		log.info("Stream processing completed successfully for threadId: {}", threadId);

		// 标记本轮对话完成
		multiTurnContextManager.finishTurn(threadId);

		// 原子性移除上下文
		StreamContext context = streamContextMap.remove(threadId);

		if (context != null && !context.isCleaned()) {
			// 结束Langfuse追踪（标记为成功）
			if (context.getSpan() != null) {
				langfuseReporter.endSpanSuccess(context.getSpan(), threadId, context.getCollectedOutput());
			}

			// 向前端推送完成事件
			if (context.getSink() != null && context.getSink().currentSubscriberCount() > 0) {
				context.getSink().tryEmitNext(ServerSentEvent
					.builder(GraphNodeResponse.complete(agentId, threadId))
					.event(STREAM_EVENT_COMPLETE)
					.build());
				context.getSink().tryEmitComplete();
			}

			// 清理资源
			context.cleanup();
		}
	}

	/**
	 * 处理节点输出
	 *
	 * 根据输出类型分发处理逻辑，当前仅处理StreamingOutput类型的输出。
	 *
	 * @param request 当前图谱请求
	 * @param output 节点输出对象
	 */
	private void handleNodeOutput(GraphRequest request, NodeOutput output) {
		log.debug("Received output from node: {}", output.getClass().getSimpleName());

		// 判断输出类型，只处理流式输出
		if (output instanceof StreamingOutput streamingOutput) {
			handleStreamNodeOutput(request, streamingOutput);
		}
	}

	/**
	 * 处理流式节点输出
	 *
	 * 核心逻辑：
	 * 1. 检查文本类型标记（用于区分代码块、JSON、普通文本等）
	 * 2. 过滤掉类型标记符号，不返回给前端
	 * 3. 累加输出内容用于Langfuse上报
	 * 4. 构建响应对象并推送至前端
	 * 5. 如果推送失败，说明客户端已断开，停止处理
	 *
	 * @param request 当前图谱请求
	 * @param output 流式节点输出
	 */
	private void handleStreamNodeOutput(GraphRequest request, StreamingOutput output) {
		String threadId = request.getThreadId();
		StreamContext context = streamContextMap.get(threadId);

		// 检查上下文是否存在
		if (context == null || context.getSink() == null) {
			log.debug("Stream processing already stopped for threadId: {}, skipping output", threadId);
			return;
		}

		String nodeName = output.node();   // 当前执行的节点名称
		String chunk = output.chunk();     // 当前输出的内容片段

		log.debug("Received stream output from node {}: {}", nodeName, chunk);

		// 忽略空内容
		if (chunk == null || chunk.isEmpty()) {
			return;
		}

		// 处理文本类型标记（如代码块开始/结束标记）
		TextType originType = context.getTextType();
		TextType textType;
		boolean isTypeSign = false;

		if (originType == null) {
			// 首次接收到内容，判断类型
			textType = TextType.getTypeByStratSign(chunk);
			if (textType != TextType.TEXT) {
				isTypeSign = true;  // 这是类型标记
			}
			context.setTextType(textType);
		}
		else {
			// 已有类型，检查是否切换类型
			textType = TextType.getType(originType, chunk);
			if (textType != originType) {
				isTypeSign = true;  // 类型发生变化，这是类型标记
			}
			context.setTextType(textType);
		}

		// 类型标记符号不返回给前端
		if (!isTypeSign) {
			// 累加输出内容（用于Langfuse上报）
			context.appendOutput(chunk);

			// 如果是PlannerNode的输出，添加到对话上下文
			if (PlannerNode.class.getSimpleName().equals(nodeName)) {
				multiTurnContextManager.appendPlannerChunk(threadId, chunk);
			}

			// 构建响应对象
			GraphNodeResponse response = GraphNodeResponse.builder()
				.agentId(request.getAgentId())
				.threadId(threadId)
				.nodeName(nodeName)
				.text(chunk)
				.textType(textType)
				.build();

			// 推送响应到前端
			Sinks.EmitResult result = context.getSink().tryEmitNext(ServerSentEvent.builder(response).build());

			// 如果推送失败，说明客户端已断开，停止处理
			if (result.isFailure()) {
				log.warn("Failed to emit data for threadId: {}, stopping stream", threadId);
				stopStreamProcessing(threadId);
			}
		}
	}

}