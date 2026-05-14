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
package com.alibaba.cloud.ai.dataagent.service.graph.Context;

import com.alibaba.cloud.ai.dataagent.enums.TextType;
import com.alibaba.cloud.ai.dataagent.vo.GraphNodeResponse;
import io.opentelemetry.api.trace.Span;
import lombok.Data;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.Disposable;
import reactor.core.publisher.Sinks;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 流式处理上下文（Stream Context），封装了每个 {@code threadId} 对应的流式查询会话中的所有相关状态。
 * <p>
 * 该类用于管理单次流式查询的生命周期，包括：
 * <ul>
 *   <li>响应数据的推送通道（Sink）</li>
 *   <li>OpenTelemetry 追踪跨度（Span）</li>
 *   <li>输出内容类型标识（TextType）</li>
 *   <li>输出内容收集器（用于 Langfuse 上报）</li>
 *   <li>清理状态标记（防止重复清理）</li>
 * </ul>
 * <p>
 * 线程安全：使用 {@link AtomicBoolean} 确保 {@link #cleanup()} 方法只执行一次。
 *
 * @author Makoto
 * @since 2025/11/28
 */
@Data
public class StreamContext {

	/**
	 * Reactor 的 Disposable 对象，用于控制和管理响应流的订阅生命周期。
	 * 可用于取消订阅以中断流式输出。
	 */
	private Disposable disposable;

	/**
	 * 响应推送通道（Sink），用于将处理结果以 SSE（Server-Sent Events）形式推送到客户端。
	 */
	private Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink;

	/**
	 * OpenTelemetry 追踪跨度（Span），用于记录本次流式查询的完整调用链路。
	 */
	private Span span;

	/**
	 * 当前输出的文本类型，用于标记响应内容属于代码块、表格还是普通文本。
	 */
	private TextType textType;

	/**
	 * 流式输出内容收集器。
	 * 用于累积所有输出的文本片段，最终汇总后上报至 Langfuse 进行可观测性分析。
	 */
	private final StringBuilder outputCollector = new StringBuilder();

	/**
	 * 向输出收集器追加文本内容。
	 *
	 * @param chunk 输出的文本片段
	 */
	public void appendOutput(String chunk) {
		outputCollector.append(chunk);
	}

	/**
	 * 获取已收集的完整输出内容。
	 *
	 * @return 汇总的输出文本字符串
	 */
	public String getCollectedOutput() {
		return outputCollector.toString();
	}

	/**
	 * 标记流式上下文是否已完成清理。
	 * 使用 AtomicBoolean 确保清理操作的原子性和线程安全。
	 */
	private final AtomicBoolean cleaned = new AtomicBoolean(false);

	/**
	 * 清理流式处理上下文占用的所有资源。
	 * <p>
	 * 该方法保证只执行一次（通过 compareAndSet 实现），包含以下清理操作：
	 * <ol>
	 *   <li>取消响应流订阅（释放 Disposable）</li>
	 *   <li>关闭响应推送通道（Sink）</li>
	 * </ol>
	 * 线程安全：使用 AtomicBoolean 确保多线程环境下只执行一次清理。
	 */
	public void cleanup() {
		// 使用 CAS 操作确保清理逻辑只执行一次，防止并发场景下的重复清理
		if (!cleaned.compareAndSet(false, true)) {
			return;
		}

		// 取消响应流订阅，释放相关资源
		Disposable localDisposable = disposable;
		if (localDisposable != null && !localDisposable.isDisposed()) {
			try {
				localDisposable.dispose();
			}
			catch (Exception e) {
				// 忽略清理过程中的异常，确保后续清理逻辑继续执行
			}
		}

		// 关闭推送通道，完成 SSE 响应
		Sinks.Many<ServerSentEvent<GraphNodeResponse>> localSink = sink;
		if (localSink != null) {
			try {
				localSink.tryEmitComplete();
			}
			catch (Exception e) {
				// 忽略清理过程中的异常，确保后续清理逻辑继续执行
			}
		}
	}

	/**
	 * 检查当前流式上下文是否已经清理完毕。
	 *
	 * @return true 表示已清理，false 表示尚未清理
	 */
	public boolean isCleaned() {
		return cleaned.get();
	}

}
