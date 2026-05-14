package com.alibaba.cloud.ai.dataagent.service.graph;

import com.alibaba.cloud.ai.dataagent.dto.GraphRequest;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.dataagent.vo.GraphNodeResponse;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

/**
 * 图谱服务接口，定义了 DataAgent 系统中图谱交互的核心操作
 *
 * 模块职责：提供自然语言转SQL、流式处理、流式终止等核心功能
 * 依赖关系：依赖GraphServiceImpl提供具体实现，被GraphController调用
 * 实现思路：基于SSE流式推送实现实时响应
 */
public interface GraphService {

	/**
	 * 自然语言转SQL，仅返回SQL代码结果
	 *
	 * @param naturalQuery 用户的自然语言查询文本
	 * @param agentId Agent唯一标识
	 * @return 生成的SQL代码字符串
	 */
	String nl2sql(String naturalQuery, String agentId) throws GraphRunnerException;

	/**
	 * 流式处理NL2SQL或DataAgent请求
	 *
	 * @param sink 输出事件流容器，用于向前端推送流式响应
	 * @param graphRequest 图谱请求对象，包含查询文本、Agent ID、线程ID等
	 */
	void graphStreamProcess(Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink, GraphRequest graphRequest);

	/**
	 * 停止指定线程的流式处理
	 *
	 * @param threadId 会话线程ID
	 */
	void stopStreamProcessing(String threadId);

}