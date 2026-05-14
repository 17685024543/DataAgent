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
package com.alibaba.cloud.ai.dataagent.service.code.impls;

import com.alibaba.cloud.ai.dataagent.properties.CodeExecutorProperties;
import com.alibaba.cloud.ai.dataagent.service.code.CodePoolExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地代码执行容器池实现类。
 * <p>
 * 使用本地 Python 解释器（python3/pypy3 等）创建临时目录来模拟容器环境，
 * 直接通过系统进程运行 Python 代码。适用于开发测试环境或没有 Docker 的场景。
 * 要求本地 Python 环境已安装 pandas 等数据分析库。
 * <p>
 * 在项目中的位置：当配置 {@code code-pool-executor=LOCAL} 时由 {@link CodePoolExecutorServiceFactory} 创建此实现。
 * <p>
 * 核心原理：
 * <ul>
 *   <li>使用 {@link java.nio.file.Files#createTempDirectory} 创建临时目录作为"容器"</li>
 *   <li>将 Python 代码、输入数据、依赖文件写入临时目录</li>
 *   <li>通过 {@link ProcessBuilder} 启动本地 Python 进程执行代码</li>
 *   <li>使用独立的线程异步读取 stdout 和 stderr，防止死锁</li>
 * </ul>
 *
 * @author vlsmb
 * @since 2025/8/23
 */
@Slf4j
public class LocalCodePoolExecutorService extends AbstractCodePoolExecutorService implements CodePoolExecutorService {

	/**
	 * 本地容器中代码文件的目录映射，key 为容器 ID（即临时目录路径字符串），value 为目录 Path。
	 * 由于本地模式使用文件系统目录作为容器，需要维护此映射用于后续的文件操作。
	 */
	private final ConcurrentHashMap<String, Path> containers;

	/**
	 * 支持的 Python 解释器名称列表，按优先级排列。
	 * 系统会按顺序查找 PATH 环境变量中第一个可用的解释器。
	 */
	private static final String[] pythonNames = new String[] { "python3", "pypy3", "py3", "python", "pypy", "py" };

	/**
	 * 支持的 pip 包管理器名称列表，用于安装 Python 依赖。
	 */
	private static final String[] pipNames = new String[] { "pip3", "pip" };

	/**
	 * 构造函数，初始化本地代码执行器。
	 * <p>
	 * 初始化时会检测系统环境变量中是否存在可用的 Python 解释器，
	 * 如果未找到则抛出异常。
	 *
	 * @param properties 代码执行器配置属性
	 * @throws IllegalStateException 如果找不到有效的 Python 解释器
	 */
	public LocalCodePoolExecutorService(CodeExecutorProperties properties) {
		super(properties);
		this.containers = new ConcurrentHashMap<>();
		// 检测系统环境变量中是否存在有效的 Python 解释器
		if (this.checkProgramExists(pythonNames) == null) {
			throw new IllegalStateException(
					"No valid Python interpreter was found for the current system environment variables. Please install Python3 into the system environment variables first.");
		}
	}

	/**
	 * 创建新的临时目录作为本地"容器"。
	 *
	 * @return 新创建的临时目录路径字符串（作为容器 ID 使用）
	 * @throws Exception 如果创建临时目录失败
	 */
	@Override
	protected String createNewContainer() throws Exception {
		Path container = Files.createTempDirectory(this.properties.getContainerNamePrefix());
		String containerId = container.toString();
		this.containers.put(containerId, container);
		return containerId;
	}

	/**
	 * 在本地临时目录容器中执行 Python 代码任务。
	 * <p>
	 * 执行流程：
	 * <ol>
	 *   <li>将代码、输入数据、requirements 写入临时目录中的文件</li>
	 *   <li>如果存在 requirements.txt 且 pip 可用，则先安装依赖</li>
	 *   <li>通过 ProcessBuilder 启动 Python 进程执行脚本</li>
	 *   <li>使用独立线程分别读取 stdout 和 stderr，防止阻塞</li>
	 *   <li>等待进程完成或超时终止</li>
	 * </ol>
	 *
	 * @param request    代码任务请求
	 * @param containerId 容器 ID（临时目录路径）
	 * @return 代码执行结果
	 */
	@Override
	protected TaskResponse execTaskInContainer(TaskRequest request, String containerId) {
		Path container = this.containers.get(containerId);

		// 在临时目录中创建代码文件、标准输入文件和依赖文件
		Path scriptFile = container.resolve("script.py");
		Path stdinFile = container.resolve("stdin.txt");
		Path requirementFile = container.resolve("requirements.txt");
		try {
			Files.write(scriptFile, Optional.ofNullable(request.code()).orElse("").getBytes());
			Files.write(stdinFile, Optional.ofNullable(request.input()).orElse("").getBytes());
			Files.write(requirementFile, Optional.ofNullable(request.requirement()).orElse("").getBytes());
		}
		catch (Exception e) {
			log.error("Create temp file failed: {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}

		// 如果 pip 可用且存在 requirements，则先安装第三方依赖包
		if (this.checkProgramExists(pipNames) != null && StringUtils.hasText(request.requirement())) {
			ProcessBuilder pip = new ProcessBuilder(this.checkProgramExists(pipNames), "install", "--no-cache-dir",
					"-r", requirementFile.toAbsolutePath().toString(), ">", "/dev/null");
			Process process = null;

			try {
				process = pip.start();
				// 等待 pip 安装完成，超时则终止
				boolean completed = process.waitFor(this.properties.getContainerTimeout(), TimeUnit.MINUTES);
				if (!completed) {
					process.destroy();
					if (process.isAlive()) {
						process.destroyForcibly();
					}
					throw new RuntimeException("Pip command timed out.");
				}
			}
			catch (Exception e) {
				// 即使 PIP 安装失败，仍然尝试运行 Python 代码（可能依赖已预装）
				log.warn("Pip install failed: {}", e.getMessage(), e);
			}
			finally {
				if (process != null && process.isAlive()) {
					process.destroyForcibly();
				}
			}
		}

		// 执行 Python 代码
		Process process = null;
		try {
			ProcessBuilder pb = new ProcessBuilder(this.checkProgramExists(pythonNames),
					scriptFile.toAbsolutePath().toString());
			pb.directory(container.toFile());
			pb.redirectInput(stdinFile.toFile());
			process = pb.start();

			// 使用独立线程异步读取 stdout 和 stderr，防止进程阻塞
			StringWriter stdoutWriter = new StringWriter();
			StringWriter stderrWriter = new StringWriter();
			try (BufferedReader stdoutReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
					BufferedReader stderrReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
				CompletableFuture<Void> stdoutFuture = CompletableFuture.runAsync(() -> {
					try {
						stdoutReader.transferTo(stdoutWriter);
					}
					catch (IOException e) {
						stderrWriter.write("Error reading stdout: " + e.getMessage());
					}
				});
				CompletableFuture<Void> stderrFuture = CompletableFuture.runAsync(() -> {
					try {
						stderrReader.transferTo(stderrWriter);
					}
					catch (IOException e) {
						stderrWriter.write("Error reading stderr: " + e.getMessage());
					}
				});

				// 等待进程完成，带超时限制
				boolean completed = process.waitFor(this.parseToMilliseconds(this.properties.getCodeTimeout()),
						TimeUnit.MILLISECONDS);
				if (!completed) {
					// 超时则强制终止进程
					process.destroy();
					if (process.isAlive()) {
						process.destroyForcibly();
					}
					return TaskResponse.failure("", "python code timeout, Killed.");
				}

				// 等待输出流读取完成，额外等待 2 秒确保所有数据被消费
				CompletableFuture.allOf(stdoutFuture, stderrFuture).get(2, TimeUnit.SECONDS);
			}

			// 解析执行结果
			int exitCode = process.exitValue();
			String stdout = stdoutWriter.toString();
			String stderr = stderrWriter.toString();
			if (exitCode != 0) {
				// exit code 非 0 表示代码执行出错
				return TaskResponse.failure(stdout, stderr);
			}
			else {
				return TaskResponse.success(stdout);
			}

		}
		catch (Exception e) {
			log.error("Python execution failed: {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
		finally {
			// 确保进程被终止，防止僵尸进程
			if (process != null && process.isAlive()) {
				process.destroyForcibly();
			}
		}
	}

	@Override
	protected void stopContainer(String containerId) throws Exception {
		// 本地模式使用临时文件夹，无需单独的停止操作
	}

	@Override
	protected void removeContainer(String containerId) throws Exception {
		// 从映射中移除容器，并删除对应的临时目录
		Path container = this.containers.remove(containerId);
		this.clearTempDir(container);
	}

	/**
	 * 按顺序检查多个程序是否存在于系统 PATH 环境变量中。
	 * <p>
	 * 例如：先检查 python3，再检查 python，确保找到最高优先级的可用解释器。
	 *
	 * @param programNames 程序名称数组，按优先级从高到低排列
	 * @return 第一个找到的可执行程序名称，如果都没找到返回 null
	 */
	private String checkProgramExists(String... programNames) {
		if (programNames == null)
			return null;

		String pathEnv = System.getenv("PATH");
		if (pathEnv == null)
			return null;

		String[] pathDirs = pathEnv.split(File.pathSeparator);
		boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");

		// 遍历每个程序名称
		for (String program : programNames) {
			// 遍历 PATH 中的每个目录
			for (String dir : pathDirs) {
				if (dir == null || dir.trim().isEmpty())
					continue;

				// 1. 首先检查原始程序名
				Path path = Paths.get(dir, program);
				if (Files.exists(path) && Files.isExecutable(path)) {
					return program;
				}

				// 2. 在 Windows 上额外检查 .exe 后缀
				if (isWindows) {
					Path exePath = Paths.get(dir, program + ".exe");
					if (Files.exists(exePath) && Files.isExecutable(exePath)) {
						return program;
					}
				}
			}
		}
		return null;
	}

	/**
	 * 将时间字符串解析为毫秒数。
	 * <p>
	 * 支持的格式示例：500ms, 10s, 5m, 1h, 1d。
	 * 如果格式不匹配，默认返回 60 秒。
	 *
	 * @param timeString 时间字符串
	 * @return 对应的毫秒数
	 */
	private long parseToMilliseconds(String timeString) {
		Pattern pattern = Pattern.compile("(\\d+)(ms|[smhd])");
		Matcher matcher = pattern.matcher(timeString.toLowerCase());

		if (matcher.find()) {
			long value = Long.parseLong(matcher.group(1));
			String unit = matcher.group(2);
			return switch (unit) {
				case "ms" -> value;
				case "s" -> value * 1000;
				case "m" -> value * 60 * 1000;
				case "h" -> value * 60 * 60 * 1000;
				case "d" -> value * 24 * 60 * 60 * 1000;
				default -> {
					log.warn("Unknown time unit: {}", unit);
					// 返回默认值60s
					yield 60 * 1000;
				}
			};
		}
		log.warn("Invalid time format: {}", timeString);
		return 60 * 1000;
	}

}
	}

	@Override
	protected String createNewContainer() throws Exception {
		Path container = Files.createTempDirectory(this.properties.getContainerNamePrefix());
		String containerId = container.toString();
		this.containers.put(containerId, container);
		return containerId;
	}

	@Override
	protected TaskResponse execTaskInContainer(TaskRequest request, String containerId) {
		Path container = this.containers.get(containerId);

		// 写入Py代码和标准输入
		Path scriptFile = container.resolve("script.py");
		Path stdinFile = container.resolve("stdin.txt");
		Path requirementFile = container.resolve("requirements.txt");
		try {
			Files.write(scriptFile, Optional.ofNullable(request.code()).orElse("").getBytes());
			Files.write(stdinFile, Optional.ofNullable(request.input()).orElse("").getBytes());
			Files.write(requirementFile, Optional.ofNullable(request.requirement()).orElse("").getBytes());
		}
		catch (Exception e) {
			log.error("Create temp file failed: {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}

		// 如果有requirements，则先安装依赖
		if (this.checkProgramExists(pipNames) != null && StringUtils.hasText(request.requirement())) {
			ProcessBuilder pip = new ProcessBuilder(this.checkProgramExists(pipNames), "install", "--no-cache-dir",
					"-r", requirementFile.toAbsolutePath().toString(), ">", "/dev/null");
			Process process = null;

			try {
				process = pip.start();
				boolean completed = process.waitFor(this.properties.getContainerTimeout(), TimeUnit.MINUTES);
				if (!completed) {
					process.destroy();
					if (process.isAlive()) {
						process.destroyForcibly();
					}
					throw new RuntimeException("Pip command timed out.");
				}
			}
			catch (Exception e) {
				// 即使PIP安装失败，仍然尝试运行Python代码
				log.warn("Pip install failed: {}", e.getMessage(), e);
			}
			finally {
				if (process != null && process.isAlive()) {
					process.destroyForcibly();
				}
			}
		}

		// 运行Python代码
		Process process = null;
		try {
			ProcessBuilder pb = new ProcessBuilder(this.checkProgramExists(pythonNames),
					scriptFile.toAbsolutePath().toString());
			pb.directory(container.toFile());
			pb.redirectInput(stdinFile.toFile());
			process = pb.start();

			// 读取stdout和stderr
			StringWriter stdoutWriter = new StringWriter();
			StringWriter stderrWriter = new StringWriter();
			try (BufferedReader stdoutReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
					BufferedReader stderrReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
				CompletableFuture<Void> stdoutFuture = CompletableFuture.runAsync(() -> {
					try {
						stdoutReader.transferTo(stdoutWriter);
					}
					catch (IOException e) {
						stderrWriter.write("Error reading stdout: " + e.getMessage());
					}
				});
				CompletableFuture<Void> stderrFuture = CompletableFuture.runAsync(() -> {
					try {
						stderrReader.transferTo(stderrWriter);
					}
					catch (IOException e) {
						stderrWriter.write("Error reading stderr: " + e.getMessage());
					}
				});

				// 等待进程完成，带超时限制
				boolean completed = process.waitFor(this.parseToMilliseconds(this.properties.getCodeTimeout()),
						TimeUnit.MILLISECONDS);
				if (!completed) {
					process.destroy();
					if (process.isAlive()) {
						process.destroyForcibly();
					}
					return TaskResponse.failure("", "python code timeout, Killed.");
				}

				// 等待输出读取完成，给输出读取额外2秒时间
				CompletableFuture.allOf(stdoutFuture, stderrFuture).get(2, TimeUnit.SECONDS);
			}

			// 返回结果
			int exitCode = process.exitValue();
			String stdout = stdoutWriter.toString();
			String stderr = stderrWriter.toString();
			if (exitCode != 0) {
				return TaskResponse.failure(stdout, stderr);
			}
			else {
				return TaskResponse.success(stdout);
			}

		}
		catch (Exception e) {
			log.error("Python execution failed: {}", e.getMessage(), e);
			return TaskResponse.exception(e.getMessage());
		}
		finally {
			if (process != null && process.isAlive()) {
				process.destroyForcibly();
			}
		}
	}

	@Override
	protected void stopContainer(String containerId) throws Exception {
		// 临时文件夹没有停止方法
	}

	@Override
	protected void removeContainer(String containerId) throws Exception {
		Path container = this.containers.remove(containerId);
		this.clearTempDir(container);
	}

	/**
	 * 按顺序检查多个程序是否存在
	 * @param programNames 程序名称，按优先级顺序
	 * @return 第一个找到的程序名称，如果都没找到返回null
	 */
	private String checkProgramExists(String... programNames) {
		if (programNames == null)
			return null;

		String pathEnv = System.getenv("PATH");
		if (pathEnv == null)
			return null;

		String[] pathDirs = pathEnv.split(File.pathSeparator);
		boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");

		for (String program : programNames) {
			for (String dir : pathDirs) {
				if (dir == null || dir.trim().isEmpty())
					continue;

				// 检查原始程序名
				Path path = Paths.get(dir, program);
				if (Files.exists(path) && Files.isExecutable(path)) {
					return program;
				}

				// 在Windows上检查.exe后缀
				if (isWindows) {
					Path exePath = Paths.get(dir, program + ".exe");
					if (Files.exists(exePath) && Files.isExecutable(exePath)) {
						return program;
					}
				}
			}
		}
		return null;
	}

	private long parseToMilliseconds(String timeString) {
		Pattern pattern = Pattern.compile("(\\d+)(ms|[smhd])");
		Matcher matcher = pattern.matcher(timeString.toLowerCase());

		if (matcher.find()) {
			long value = Long.parseLong(matcher.group(1));
			String unit = matcher.group(2);
			return switch (unit) {
				case "ms" -> value;
				case "s" -> value * 1000;
				case "m" -> value * 60 * 1000;
				case "h" -> value * 60 * 60 * 1000;
				case "d" -> value * 24 * 60 * 60 * 1000;
				default -> {
					log.warn("Unknown time unit: {}", unit);
					// 返回默认值60s
					yield 60 * 1000;
				}
			};
		}
		log.warn("Invalid time format: {}", timeString);
		return 60 * 1000;
	}

}
