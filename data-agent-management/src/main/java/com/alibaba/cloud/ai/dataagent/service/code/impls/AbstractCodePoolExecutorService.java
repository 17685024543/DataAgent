/*
 * Copyright 2026 the original author or authors.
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
package com.alibaba.cloud.ai.dataagent.service.code.impls;

import com.alibaba.cloud.ai.dataagent.properties.CodeExecutorProperties;
import com.alibaba.cloud.ai.dataagent.service.code.CodePoolExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 代码执行容器池抽象基类
 *
 * 模块职责：提供代码执行容器的池化管理能力，包括容器生命周期管理、任务调度、并发控制。
 *          具体的容器创建和执行逻辑由子类实现。
 *
 * 核心设计：
 * - 核心容器池：预创建、长期驻留，处理常规任务负载，复用率高
 * - 临时容器池：按需创建，空闲后自动定时回收，应对突发流量
 * - 任务阻塞队列：当所有容器都繁忙时，任务排队等待执行
 * - 优雅关闭：通过JVM Shutdown Hook确保服务停止时正确释放资源
 *
 * 依赖关系：
 * - CodeExecutorProperties：配置属性（容器数量、超时时间等）
 * - 子类实现：LocalCodePoolExecutorService（本地进程）、DockerCodePoolExecutorService（Docker容器）、AiSimulationCodeExecutorService（AI模拟）
 *
 * 任务调度优先级：
 * 1. 优先使用空闲核心容器
 * 2. 其次使用空闲临时容器
 * 3. 创建新的核心容器（未达上限）
 * 4. 创建新的临时容器（未达上限）
 * 5. 放入任务队列等待
 */
@Slf4j
public abstract class AbstractCodePoolExecutorService implements CodePoolExecutorService {

	/**
	 * 核心容器状态映射表，key为容器ID，value为容器当前状态。
	 * 使用ConcurrentHashMap保证多线程并发访问安全。
	 */
	protected final ConcurrentHashMap<String, CodePoolExecutorService.State> coreContainerState;

	/**
	 * 临时容器状态映射表，key为容器ID，value为容器当前状态。
	 */
	protected final ConcurrentHashMap<String, CodePoolExecutorService.State> tempContainerState;

	/**
	 * 临时容器销毁Future映射表，key为容器ID，value为对应的销毁Future。
	 * 用于取消尚未执行的定时销毁任务。
	 */
	protected final ConcurrentHashMap<String, Future<?>> tempContainerRemoveFuture;

	/**
	 * 任务阻塞队列，当容器全忙时，新任务被放入此队列等待。
	 * 使用ArrayBlockingQueue实现有界队列，防止无限制的内存增长。
	 */
	protected final ArrayBlockingQueue<FutureTask<CodePoolExecutorService.TaskResponse>> taskQueue;

	/**
	 * 空闲核心容器ID队列，从队首取空闲容器，归还时加入队尾，实现FIFO调度。
	 */
	protected final ArrayBlockingQueue<String> readyCoreContainer;

	/**
	 * 空闲临时容器ID队列，从队首取空闲容器，归还时加入队尾，实现FIFO调度。
	 */
	protected final ArrayBlockingQueue<String> readyTempContainer;

	/**
	 * 当前活跃的核心容器数量，使用AtomicInteger保证并发递增/递减的原子性。
	 */
	protected final AtomicInteger currentCoreContainerSize;

	/**
	 * 当前活跃的临时容器数量，使用AtomicInteger保证并发递增/递减的原子性。
	 */
	protected final AtomicInteger currentTempContainerSize;

	/**
	 * 消费者线程池，用于异步执行从任务队列中取出的任务，以及临时容器的定时销毁。
	 */
	protected final ExecutorService consumerThreadPool;

	/**
	 * 代码执行器配置属性，包含容器数量、超时时间、线程池大小等参数。
	 */
	protected final CodeExecutorProperties properties;

	/**
	 * 构造函数，初始化容器池的所有核心组件。
	 * <p>
	 * 初始化流程：
	 * <ol>
	 *   <li>根据配置创建核心容器和临时容器的状态映射表</li>
	 *   <li>根据配置创建任务阻塞队列</li>
	 *   <li>根据配置创建空闲容器队列</li>
	 *   <li>根据配置创建消费者线程池</li>
	 *   <li>注册 JVM Shutdown Hook 确保优雅关闭</li>
	 * </ol>
	 *
	 * @param properties 代码执行器配置属性
	 */
	public AbstractCodePoolExecutorService(CodeExecutorProperties properties) {
		this.properties = properties;
		this.coreContainerState = new ConcurrentHashMap<>();
		this.tempContainerState = new ConcurrentHashMap<>();
		this.tempContainerRemoveFuture = new ConcurrentHashMap<>();
		this.taskQueue = new ArrayBlockingQueue<>(properties.getTaskQueueSize());
		this.readyCoreContainer = new ArrayBlockingQueue<>(properties.getCoreContainerNum());
		this.readyTempContainer = new ArrayBlockingQueue<>(properties.getTempContainerNum());
		this.consumerThreadPool = new ThreadPoolExecutor(properties.getCoreThreadSize(), properties.getMaxThreadSize(),
				properties.getKeepThreadAliveTime(), TimeUnit.SECONDS,
				new ArrayBlockingQueue<>(properties.getThreadQueueSize()));
		this.currentCoreContainerSize = new AtomicInteger(0);
		this.currentTempContainerSize = new AtomicInteger(0);
		// Register shutdown hook for graceful cleanup on JVM exit
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			log.info("Shutting down container pool executor...");
			try {
				this.shutdownPool();
			}
			catch (Exception ignored) {
			}
		}));
	}

	/**
	 * 创建新的容器实例。
	 * <p>
	 * 由子类根据具体容器类型（Docker / 本地进程 / AI 模拟）实现。
	 *
	 * @return 新创建容器的唯一标识
	 * @throws Exception 如果容器创建失败
	 */
	protected abstract String createNewContainer() throws Exception;

	/**
	 * 在指定容器中执行代码任务。
	 * <p>
	 * 由子类根据具体容器类型实现任务的执行逻辑。
	 *
	 * @param request   代码任务请求
	 * @param containerId 容器唯一标识
	 * @return 代码执行结果
	 */
	protected abstract TaskResponse execTaskInContainer(TaskRequest request, String containerId);

	/**
	 * 停止指定容器的运行。
	 * <p>
	 * 由子类实现具体的停止逻辑（如发送 Docker stop 命令）。
	 *
	 * @param containerId 容器唯一标识
	 * @throws Exception 如果停止失败
	 */
	protected abstract void stopContainer(String containerId) throws Exception;

	/**
	 * 删除并销毁指定容器。
	 * <p>
	 * 由子类实现具体的删除逻辑（如移除 Docker 容器及其临时文件）。
	 *
	 * @param containerId 容器唯一标识
	 * @throws Exception 如果删除失败
	 */
	protected abstract void removeContainer(String containerId) throws Exception;

	/**
	 * 关闭整个容器池，释放所有资源。
	 * <p>
	 * 关闭流程：
	 * <ol>
	 *   <li>关闭消费者线程池</li>
	 *   <li>停止并删除所有临时容器</li>
	 *   <li>停止并删除所有核心容器</li>
	 *   <li>清空所有状态映射表和队列</li>
	 * </ol>
	 *
	 * @throws Exception 如果关闭过程中发生异常
	 */
	protected void shutdownPool() throws Exception {
		// Shutdown thread pool
		this.consumerThreadPool.shutdownNow();
		// Stop and delete all containers
		this.tempContainerState.keySet().forEach(id -> this.removeContainerAndState(id, false, true));
		this.coreContainerState.keySet().forEach(id -> this.removeContainerAndState(id, true, true));
		this.tempContainerState.clear();
		this.coreContainerState.clear();
		this.tempContainerRemoveFuture.clear();
		this.readyCoreContainer.clear();
		this.readyTempContainer.clear();
		this.taskQueue.clear();
	}

	/**
	 * 移除指定容器及其所有状态记录。
	 * <p>
	 * 根据容器类型（核心/临时）和是否强制移除执行不同的清理策略。
	 * 如果容器正在运行且非强制移除，则抛出异常；如果正在运行且强制移除，则先停止再删除。
	 *
	 * @param containerId 容器唯一标识
	 * @param isCore      true 表示核心容器，false 表示临时容器
	 * @param isForce     true 表示强制移除（即使容器正在运行）
	 */
	private void removeContainerAndState(String containerId, boolean isCore, boolean isForce) {
		try {
			if (isCore) {
				// Remove core container
				State state = this.coreContainerState.replace(containerId, State.REMOVING);
				if (state == State.RUNNING) {
					if (isForce) {
						this.stopContainer(containerId);
					}
					else {
						throw new RuntimeException("Container is still Running!");
					}
				}
				this.removeContainer(containerId);
				this.coreContainerState.remove(containerId);
				this.currentCoreContainerSize.decrementAndGet();
				log.info("Core Container {} has been removed successfully", containerId);
			}
			else {
				// Remove temporary container
				State state = this.tempContainerState.replace(containerId, State.REMOVING);
				if (state == State.RUNNING) {
					if (isForce) {
						this.stopContainer(containerId);
					}
					else {
						throw new RuntimeException("Container is still Running!");
					}
				}
				this.removeContainer(containerId);
				this.tempContainerState.remove(containerId);
				this.tempContainerRemoveFuture.remove(containerId);
				this.currentTempContainerSize.decrementAndGet();
				log.info("Temp Container {} has been removed successfully", containerId);
			}
		}
		catch (Exception e) {
			log.error("Error when trying to remove a container, containerId: {}, info: {}", containerId, e.getMessage(),
					e);
		}
	}

	/**
	 * 注册临时容器的定时销毁任务。
	 * <p>
	 * 临时容器在空闲一段时间后会被自动销毁以释放资源。该方法提交一个异步任务，
	 * 在 {@link CodeExecutorProperties#getKeepThreadAliveTime()} 配置的时间后执行销毁。
	 * 如果在此期间容器被重新使用，则取消销毁任务。
	 *
	 * @param containerId 临时容器唯一标识
	 * @return 销毁任务的 Future 对象，可用于取消任务
	 */
	// Create thread to delete temporary containers
	private Future<?> registerRemoveTempContainer(String containerId) {
		return consumerThreadPool.submit(() -> {
			try {
				// 等待配置的存活时间，让容器有机会被复用
				Thread.sleep(this.properties.getKeepThreadAliveTime() * 1000L * 60L);
				// 如果容器仍在运行中，则取消销毁（不应该发生，因为容器已归还）
				if (this.tempContainerState.get(containerId) == State.RUNNING) {
					throw new InterruptedException("Container " + containerId + " is already running");
				}
			}
			catch (InterruptedException e) {
				// 取消临时容器销毁线程，因为容器已被重新使用
				log.debug("Interrupted while waiting for temp container to be removed, info: {}", e.getMessage());
				return;
			}
			// 真正移除容器及其状态记录
			this.removeContainerAndState(containerId, false, false);
		});
	}

	/**
	 * 使用核心容器执行任务。
	 * <p>
	 * 执行流程：
	 * <ol>
	 *   <li>将容器状态设置为 RUNNING</li>
	 *   <li>在容器中执行代码任务</li>
	 *   <li>如果执行失败且非业务逻辑错误，认为容器损坏，清理后重新入队</li>
	 *   <li>执行成功后将容器状态重置为 READY 并归还到空闲队列</li>
	 *   <li>尝试消费任务队列中等待的任务</li>
	 * </ol>
	 *
	 * @param containerId 核心容器 ID
	 * @param request     代码任务请求
	 * @return 代码执行结果
	 */
	// Use core container
	private TaskResponse useCoreContainer(String containerId, TaskRequest request) {
		try {
			// 执行任务：将容器状态设置为 RUNNING
			this.coreContainerState.replace(containerId, State.RUNNING);
			TaskResponse resp = this.execTaskInContainer(request, containerId);
			// 如果运行代码任务时出现了异常（exit code 非 0 且非业务结果失败），认为容器损坏
			if (!resp.isSuccess() && !resp.executionSuccessButResultFailed()) {
				log.error("use core container failed, {}", resp.exceptionMsg());
				this.coreContainerState.replace(containerId, State.REMOVING);
				this.removeContainerAndState(containerId, true, true);
				// 将当前失败任务重新放入队列尝试其他容器
				return this.pushTaskQueue(request);
			}
			// 任务正常完成，将容器状态重置为 READY 并归还
			this.coreContainerState.replace(containerId, State.READY);
			// Put back into blocking queue
			this.readyCoreContainer.add(containerId);
			// Run tasks in task queue if any
			this.popTaskQueue();
			return resp;
		}
		catch (Exception e) {
			log.error("use core container failed, {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
	}

	/**
	 * 使用临时容器执行任务。
	 * <p>
	 * 与核心容器不同，临时容器在使用后会启动定时销毁流程（通过 {@link #registerRemoveTempContainer}）。
	 * 如果容器已被销毁，则重新选择执行策略。
	 *
	 * @param containerId 临时容器 ID
	 * @param request     代码任务请求
	 * @return 代码执行结果
	 */
	// Use temporary container
	private TaskResponse useTempContainer(String containerId, TaskRequest request) {
		try {
			// 尝试取消之前的定时销毁任务（如果容器正在被复用）
			Future<?> future = this.tempContainerRemoveFuture.remove(containerId);
			// Cancel temporary container destruction thread
			if (future != null) {
				if (future.isDone()) {
					// 容器已被销毁，重新选择执行策略
					log.debug("reselect strategy: {} ...", request.toString());
					return this.runTask(request);
				}
				future.cancel(true);
			}
			// 执行任务：将容器状态设置为 RUNNING
			this.tempContainerState.replace(containerId, State.RUNNING);
			TaskResponse resp = this.execTaskInContainer(request, containerId);
			// 如果执行失败且非业务逻辑错误，清理容器并重新入队
			if (!resp.isSuccess() && !resp.executionSuccessButResultFailed()) {
				log.error("use temp container failed, {}", resp.exceptionMsg());
				this.tempContainerState.replace(containerId, State.REMOVING);
				this.removeContainerAndState(containerId, false, true);
				return this.pushTaskQueue(request);
			}
			// 任务正常完成，重置容器状态并启动新的定时销毁
			this.tempContainerState.replace(containerId, State.READY);
			// Put back into blocking queue
			this.readyTempContainer.add(containerId);
			// Recreate temporary container destruction thread
			this.tempContainerRemoveFuture.put(containerId, this.registerRemoveTempContainer(containerId));
			// Run tasks in task queue if any
			this.popTaskQueue();
			return resp;
		}
		catch (Exception e) {
			log.error("use temp container failed, {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
	}

	/**
	 * 创建新的核心容器并立即使用。
	 * <p>
	 * 在当前没有空闲核心容器且核心容器数量未达到上限时调用。
	 *
	 * @param request 代码任务请求
	 * @return 代码执行结果
	 */
	// Create and use core container
	private TaskResponse createAndUseCoreContainer(TaskRequest request) {
		String containerId;
		try {
			containerId = this.createNewContainer();
		}
		catch (Exception e) {
			log.error("create new container failed, {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
		// Record newly added container
		this.coreContainerState.put(containerId, State.READY);
		// Use container
		return this.useCoreContainer(containerId, request);
	}

	/**
	 * 创建新的临时容器并立即使用。
	 * <p>
	 * 在当前没有空闲临时容器且临时容器数量未达到上限时调用。
	 *
	 * @param request 代码任务请求
	 * @return 代码执行结果
	 */
	// Create and use temporary container
	private TaskResponse createAndUseTempContainer(TaskRequest request) {
		String containerId;
		try {
			containerId = this.createNewContainer();
		}
		catch (Exception e) {
			log.error("create new container failed, {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
		// Record newly added container
		this.tempContainerState.put(containerId, State.READY);
		// Use container
		return this.useTempContainer(containerId, request);
	}

	/**
	 * 将任务推入阻塞队列并等待结果。
	 * <p>
	 * 当所有容器都繁忙时，新任务被放入 {@link #taskQueue} 阻塞队列。
	 * 一旦有容器空闲，{@link #popTaskQueue()} 会自动消费队列中的任务。
	 *
	 * @param request 代码任务请求
	 * @return 包含执行结果的 FutureTask
	 * @throws ExecutionException   如果任务执行过程中发生异常
	 * @throws InterruptedException 如果等待结果时线程被中断
	 */
	private TaskResponse pushTaskQueue(TaskRequest request) throws ExecutionException, InterruptedException {
		FutureTask<CodePoolExecutorService.TaskResponse> ft = new FutureTask<>(() -> {
			log.info("Execute tasks in the BlockingQueue {} ...", request.toString());
			return this.runTask(request);
		});
		this.taskQueue.put(ft);

		// 如果有容器变得空闲，立即尝试消费队列中的任务
		if (!this.readyCoreContainer.isEmpty() || !this.readyTempContainer.isEmpty()) {
			this.popTaskQueue();
		}

		// 阻塞等待任务完成并返回结果
		return ft.get();
	}

	/**
	 * 从任务队列中取出并提交一个任务到线程池执行。
	 * <p>
	 * 由 {@link #pushTaskQueue} 或容器归还时调用，用于消费等待队列中的任务。
	 */
	// Run tasks in task queue if any
	private void popTaskQueue() {
		FutureTask<CodePoolExecutorService.TaskResponse> future = this.taskQueue.poll();
		if (future == null) {
			return;
		}
		log.info("Get task from the BlockingQueue ...");
		this.consumerThreadPool.submit(future);
	}

	/**
	 * 执行代码任务的核心入口方法。
	 * <p>
	 * 任务调度优先级：
	 * <ol>
	 *   <li>优先使用空闲的核心容器</li>
	 *   <li>其次使用空闲的临时容器</li>
	 *   <li>若核心容器未满，创建新的核心容器</li>
	 *   <li>若临时容器未满，创建新的临时容器</li>
	 *   <li>若所有容器均满，将任务放入阻塞队列等待</li>
	 * </ol>
	 * 整个调度过程使用 CAS 操作保证容器计数的线程安全。
	 *
	 * @param request 代码任务请求
	 * @return 代码执行结果
	 */
	@Override
	public TaskResponse runTask(TaskRequest request) {
		// Try to use an available core container first
		String freeCoreId = this.readyCoreContainer.poll();
		if (freeCoreId != null) {
			log.debug("Use free core container to run task {} ...", request.toString());
			return this.useCoreContainer(freeCoreId, request);
		}

		// Try to use an available temporary container
		String freeTempId = this.readyTempContainer.poll();
		if (freeTempId != null) {
			log.debug("Use free temp container to run task {} ...", request.toString());
			return this.useTempContainer(freeTempId, request);
		}

		// Try to create a new core container (CAS ensures thread-safety)
		int currentCore;
		boolean useCoreContainer = true;
		do {
			currentCore = this.currentCoreContainerSize.get();
			if (currentCore >= properties.getCoreContainerNum()) {
				useCoreContainer = false;
				break;
			}
		}
		while (!this.currentCoreContainerSize.compareAndSet(currentCore, currentCore + 1));
		if (useCoreContainer) {
			log.debug("Create new core container to run task {} ...", request.toString());
			return this.createAndUseCoreContainer(request);
		}

		// Try to create a new temporary container (CAS ensures thread-safety)
		int currentTemp;
		boolean useTempContainer = true;
		do {
			currentTemp = this.currentTempContainerSize.get();
			if (currentTemp >= properties.getTempContainerNum()) {
				useTempContainer = false;
				break;
			}
		}
		while (!this.currentTempContainerSize.compareAndSet(currentTemp, currentTemp + 1));
		if (useTempContainer) {
			log.debug("Create new temp container to run task {} ...", request.toString());
			return this.createAndUseTempContainer(request);
		}

		// All containers are busy, push to the blocking queue and wait
		try {
			log.debug("push task into BlockingQueue: {} ...", request.toString());
			return this.pushTaskQueue(request);
		}
		catch (Exception e) {
			log.error("An exception occurred while executing the task: {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
	}

	/**
	 * 递归删除指定目录及其所有内容。
	 * <p>
	 * 用于清理临时容器创建的文件系统目录，确保不残留临时文件。
	 *
	 * @param tempDir 要删除的临时目录路径
	 */
	protected void clearTempDir(Path tempDir) {
		try {
			Files.walkFileTree(tempDir, new SimpleFileVisitor<>() {
				@NotNull
				@Override
				public FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs)
						throws IOException {
					Files.delete(file);
					return super.visitFile(file, attrs);
				}

				@NotNull
				@Override
				public FileVisitResult postVisitDirectory(@NotNull Path dir, @Nullable IOException exc)
						throws IOException {
					if (exc != null)
						throw exc;
					Files.delete(dir);
					return super.postVisitDirectory(dir, exc);
				}
			});
			log.info("Temp directory has been deleted.");
		}
		catch (Exception e) {
			log.warn("Exception in clean temp directory: {}", e.getMessage());
		}
	}

	/**
	 * 生成唯一的容器名称。
	 * <p>
	 * 名称格式：{@code 配置前缀_时间戳_线程名}，确保不同容器之间不会发生命名冲突。
	 *
	 * @return 唯一的容器名称字符串
	 */
	protected String generateContainerName() {
		return this.properties.getContainerNamePrefix() + "_" + System.currentTimeMillis() + "_"
				+ Thread.currentThread().getName();
	}

}
