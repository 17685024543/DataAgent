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
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.Volume;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static com.github.dockerjava.api.model.HostConfig.newHostConfig;

/**
 * Docker 容器代码执行池实现类。
 * <p>
 * 通过 Docker 容器隔离环境来执行 Python 代码，每个任务在独立的容器中运行，互不影响。
 * 支持根据操作系统自动选择 Docker 连接方式（Windows 使用 TCP/npipe，Linux/macOS 使用 Unix socket），
 * 并支持远程 Docker 主机连接（自动使用文件拷贝方式而非卷挂载）。
 * <p>
 * 核心特性：
 * <ul>
 *   <li>容器级别的环境隔离，确保任务之间互不干扰</li>
 *   <li>根据操作系统自动配置 Docker 连接</li>
 *   <li>支持远程 Docker 守护进程</li>
 *   <li>镜像不存在时自动拉取</li>
 *   <li>容器资源限制（内存、CPU）</li>
 * </ul>
 * <p>
 * 在项目中的位置：当配置 {@code code-pool-executor=DOCKER} 时由 {@link CodePoolExecutorServiceFactory} 创建此实现。
 * <p>
 * 容器命令格式：先安装依赖（如果有），然后通过 timeout 控制执行时间，示例如下：
 * {@code timeout -s SIGKILL 60s python3 -u script.py < input_data.txt}
 *
 * @author vlsmb
 * @since 2025/7/12
 */
@Slf4j
public class DockerCodePoolExecutorService extends AbstractCodePoolExecutorService implements CodePoolExecutorService {

	/**
	 * Docker 客户端，用于与 Docker 守护进程通信。
	 */
	private final DockerClient dockerClient;

	/**
	 * 标记当前是否连接远程 Docker 主机。
	 * true 表示远程连接（使用文件拷贝方式），false 表示本地连接（使用卷挂载）。
	 */
	private final boolean isRemote;

	/**
	 * 容器 ID 到临时目录的映射。
	 * 用于存储每个容器对应的本地临时文件目录（存放脚本文件、输入数据等）。
	 */
	private final ConcurrentHashMap<String, Path> containerTempPath;

	/**
	 * 构造函数，初始化 Docker 代码执行器。
	 * <p>
	 * 初始化流程：
	 * <ol>
	 *   <li>根据操作系统和配置选择 Docker 连接地址</li>
	 *   <li>创建 Docker 客户端（带故障转移机制）</li>
	 *   <li>检测是否为远程连接模式</li>
	 *   <li>如果镜像不存在，则自动拉取</li>
	 * </ol>
	 *
	 * @param properties 代码执行器配置属性
	 */
	public DockerCodePoolExecutorService(CodeExecutorProperties properties) {
		super(properties);
		// Initialize DockerClient
		String dockerHost = this.getDockerHostForCurrentOS(properties.getHost());
		DockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder()
			.withDockerHost(dockerHost)
			.withDockerTlsVerify(false)
			.build();
		this.dockerClient = this.createDockerClientWithFallback(config);
		this.isRemote = this.checkIsRemote(properties.getHost());
		log.info("Docker Code Pool initialized. Mode: {}",
				this.isRemote ? "Remote (Copy Files)" : "Local (Bind Mounts)");

		this.containerTempPath = new ConcurrentHashMap<>();

		// Check if image exists locally
		boolean imageExists = this.dockerClient.listImagesCmd()
			.withImageNameFilter(properties.getImageName())
			.exec()
			.stream()
			.anyMatch(image -> Arrays.asList(image.getRepoTags()).contains(properties.getImageName()));

		if (!imageExists) {
			// Pull image
			try {
				this.dockerClient.pullImageCmd(properties.getImageName())
					.exec(new PullImageResultCallback())
					.awaitCompletion();
				log.info("pull image {} success", properties.getImageName());
			}
			catch (Exception e) {
				log.error("pull image {} error", properties.getImageName(), e);
				throw new RuntimeException(e);
			}
		}
	}

	/**
	 * 根据当前操作系统自动选择 Docker 主机地址。
	 * <p>
	 * 策略：先使用配置中的地址，如果没有则根据操作系统自动选择默认值：
	 * <ul>
	 *   <li>Windows: tcp://localhost:2375</li>
	 *   <li>Linux/Unix/macOS: unix:///var/run/docker.sock</li>
	 * </ul>
	 *
	 * @param dockerHost 配置的 Docker 主机地址，可以为空
	 * @return 最终使用的 Docker 主机 URI
	 */
	private String getDockerHostForCurrentOS(String dockerHost) {
		// If configuration object has value, directly use configuration object's value
		if (StringUtils.hasText(dockerHost)) {
			return dockerHost;
		}
		String osName = System.getProperty("os.name").toLowerCase();
		log.info("Detected operating system: {}", osName);

		if (osName.contains("win")) {
			// Windows系统：优先使用 TCP 连接，更稳定
			log.info("Using Windows Docker configuration");
			return "tcp://localhost:2375";
		}
		else if (osName.contains("nix") || osName.contains("nux") || osName.contains("aix")) {
			// Linux/Unix系统
			log.info("Using Linux/Unix Docker configuration");
			return "unix:///var/run/docker.sock";
		}
		else if (osName.contains("mac")) {
			// macOS系统
			log.info("Using macOS Docker configuration");
			return "unix:///var/run/docker.sock";
		}
		else {
			// 未知操作系统，使用配置文件中的默认值
			log.warn("Unknown operating system: {}, using default docker host", osName);
			return "unix:///var/run/docker.sock";
		}
	}

	/**
	 * 检查 Docker 主机是否为远程连接。
	 * <p>
	 * 判断依据：
	 * - unix/npipe 协议视为本地连接
	 * - tcp 协议中 localhost/127.0.0.1/::1 视为本地连接，其余为远程
	 *
	 * @param host Docker 主机地址
	 * @return true 表示远程连接，false 表示本地连接
	 */
	private boolean checkIsRemote(String host) {
		if (!StringUtils.hasText(host)) {
			// Empty host means using defaults which are local (unix socket or npipe or localhost)
			return false;
		}
		try {
			URI uri = URI.create(host);
			String scheme = uri.getScheme();
			if ("unix".equalsIgnoreCase(scheme) || "npipe".equalsIgnoreCase(scheme)) {
				return false;
			}
			// 处理TCP协议
			if ("tcp".equalsIgnoreCase(scheme)) {
				String h = uri.getHost();
				// 本地地址包括：localhost、127.0.0.1、::1（IPv6本地回环）
				boolean isLocalTcp = "localhost".equalsIgnoreCase(h) || "127.0.0.1".equals(h) || "::1".equals(h);
				return !isLocalTcp; // 不是本地TCP地址则为远程
			}
			return false;
		}
		catch (Exception e) {
			log.warn("Failed to parse Docker host URI: {}, assuming local.", host);
			return false;
		}
	}

	/**
	 * 创建 Docker 客户端，支持多种连接方式的故障转移。
	 * <p>
	 * 在 Windows 上依次尝试：
	 * <ol>
	 *   <li>配置文件中指定的 Docker 主机地址</li>
	 *   <li>Docker Desktop 命名管道 (npipe://./pipe/docker_engine)</li>
	 *   <li>本地 TCP 连接 (tcp://localhost:2375)</li>
	 * </ol>
	 * 在 Linux/Unix/macOS 上直接使用配置的 Unix socket。
	 *
	 * @param config Docker 客户端配置
	 * @return 成功连接的 DockerClient 实例
	 * @throws Exception 如果所有连接方式都失败
	 */
	private DockerClient createDockerClientWithFallback(DockerClientConfig config) {
		String osName = System.getProperty("os.name").toLowerCase();

		if (osName.contains("win")) {
			// Windows System: Try the configured host first, then fallbacks
			List<String> windowsHosts = new ArrayList<>();
			// 1. Priority: The host from configuration (which might be user-provided or auto-detected)
			if (StringUtils.hasText(String.valueOf(config.getDockerHost()))) {
				windowsHosts.add(String.valueOf(config.getDockerHost()));
			}
			// 2. Fallback: Standard Windows Docker Desktop named pipe
			windowsHosts.add("npipe://./pipe/docker_engine");
			// 3. Fallback: Localhost TCP (common setting)
			windowsHosts.add("tcp://localhost:2375");

			for (String dockerHost : windowsHosts) {
				try {
					log.info("Attempting to connect to Docker using: {}", dockerHost);

					DockerClientConfig testConfig = DefaultDockerClientConfig.createDefaultConfigBuilder()
						.withDockerHost(dockerHost)
						.withDockerTlsVerify(false)
						.build();

					ZerodepDockerHttpClient httpClient = new ZerodepDockerHttpClient.Builder()
						.dockerHost(testConfig.getDockerHost())
						.sslConfig(testConfig.getSSLConfig())
						.build();

					DockerClient dockerClient = DockerClientImpl.getInstance(testConfig, httpClient);

					// Test if connection is normal
					dockerClient.pingCmd().exec();
					log.info("Successfully connected to Docker using: {}", dockerHost);
					return dockerClient;

				}
				catch (Exception e) {
					log.warn("Failed to connect using {}: {}", dockerHost, e.getMessage());
				}
			}

			// If all Windows connection methods fail
			throw new RuntimeException(
					"Failed to connect to Docker on Windows. Please ensure Docker Desktop is running and either:\n"
							+ "1. Enable 'Expose daemon on tcp://localhost:2375 without TLS' in Docker Desktop settings, or\n"
							+ "2. Ensure Docker Desktop's named pipe is available");

		}
		else {
			// Linux/Unix/macOS: use standard Unix socket
			try {
				ZerodepDockerHttpClient httpClient = new ZerodepDockerHttpClient.Builder()
					.dockerHost(config.getDockerHost())
					.sslConfig(config.getSSLConfig())
					.build();

				DockerClient dockerClient = DockerClientImpl.getInstance(config, httpClient);
				dockerClient.pingCmd().exec(); // Test connection
				log.info("Successfully connected to Docker using: {}", config.getDockerHost());
				return dockerClient;

			}
			catch (Exception e) {
				throw new RuntimeException("Failed to connect to Docker on " + osName + ": " + e.getMessage()
						+ "\nPlease ensure Docker is running and accessible at: " + config.getDockerHost());
			}
		}
	}

	/**
	 * 创建容器的 HostConfig，配置内存、CPU、网络及文件挂载。
	 * <p>
	 * 本地模式下使用 bind mount 将宿主机的文件挂载到容器中；
	 * 远程模式下则不使用挂载（后续通过文件拷贝方式传输）。
	 *
	 * @param tempDir 本地临时目录，包含要执行的脚本文件
	 * @return 配置好的 HostConfig 实例
	 */
	private HostConfig createHostConfig(Path tempDir) {
		HostConfig config = newHostConfig().withMemory(this.properties.getLimitMemory() * 1024L * 1024L)
			.withCpuCount(this.properties.getCpuCore())
			.withCapDrop(Capability.ALL)
			.withAutoRemove(false)
			.withTmpFs(Map.of("/tmp", ""))
			.withNetworkMode(this.properties.getNetworkMode());

		if (!this.isRemote) {
			// 本地模式：使用 bind mount 挂载文件到容器
			List<Bind> binds = new ArrayList<>();
			binds.add(new Bind(tempDir.resolve("script.py").toAbsolutePath().toString(), new Volume("/app/script.py"),
					AccessMode.ro));
			binds.add(new Bind(tempDir.resolve("requirements.txt").toAbsolutePath().toString(),
					new Volume("/app/requirements.txt"), AccessMode.ro));
			binds.add(new Bind(tempDir.resolve("input_data.txt").toAbsolutePath().toString(),
					new Volume("/app/input_data.txt"), AccessMode.ro));
			config.withBinds(binds.toArray(new Bind[0]));
		}
		return config;
	}

	/**
	 * 清理容器中可能存在的同名遗留资源。
	 * <p>
	 * 在创建新容器前调用，避免因上次异常退出导致同名容器残留而无法创建。
	 *
	 * @param containName 容器名称
	 */
	private void cleanupExistingResources(String containName) {
		try {
			// Try to delete container with same name
			dockerClient.removeContainerCmd(containName).withForce(true).exec();
			log.info("Removed existing container: {}", containName);
		}
		catch (Exception e) {
			log.warn("Failed to remove container {}: {}", containName, e.getMessage());
		}
	}

	/**
	 * 创建新的 Docker 容器。
	 * <p>
	 * 创建流程：
	 * <ol>
	 *   <li>生成唯一的容器名称</li>
	 *   <li>清理可能的同名遗留容器</li>
	 *   <li>创建临时目录及所需文件（requirements.txt, script.py, input_data.txt）</li>
	 *   <li>构建 HostConfig 并组装容器启动命令</li>
	 *   <li>创建容器并记录临时目录映射</li>
	 * </ol>
	 *
	 * @return 新创建容器的 ID
	 * @throws Exception 如果容器创建失败
	 */
	@Override
	protected String createNewContainer() throws Exception {
		String containerName = this.generateContainerName();
		// First clean up possibly existing container with same name
		this.cleanupExistingResources(containerName);

		// Generate temporary directory and files
		Path tempDir = Files.createTempDirectory(containerName);
		Files.createFile(tempDir.resolve("requirements.txt"));
		Files.createFile(tempDir.resolve("script.py"));
		Files.createFile(tempDir.resolve("input_data.txt"));

		// Create container with HostConfig and execution command
		HostConfig hostConfig = this.createHostConfig(tempDir);
		String cmd = this.buildExecutionCommand(tempDir);

		CreateContainerResponse container = dockerClient.createContainerCmd(properties.getImageName())
			.withName(containerName)
			.withWorkingDir("/app")
			.withHostConfig(hostConfig)
			.withCmd("sh", "-c", cmd)
			.exec();
		String containerId = container.getId();
		// Save temporary directory object for later file operations
		this.containerTempPath.put(containerId, tempDir);
		return containerId;
	}

	/**
	 * 在指定容器中执行代码任务。
	 * <p>
	 * 执行流程：
	 * <ol>
	 *   <li>准备脚本、依赖和输入文件</li>
	 *   <li>如果是远程模式，将文件拷贝到容器中</li>
	 *   <li>启动容器并等待执行完成</li>
	 *   <li>获取容器日志（stdout 和 stderr）</li>
	 *   <li>检查 exit code 并返回结果</li>
	 * </ol>
	 *
	 * @param request    代码任务请求
	 * @param containerId Docker 容器 ID
	 * @return 代码执行结果
	 */
	@Override
	protected TaskResponse execTaskInContainer(TaskRequest request, String containerId) {
		// Get temporary directory associated with this container
		Path tempDir = this.containerTempPath.get(containerId);
		if (tempDir == null) {
			log.error("Container '{}' does not exist work dir", containerId);
			return TaskResponse.exception("Container '" + containerId + "' does not exist work dir");
		}

		try {
			// 1. Write script.py, requirements.txt, input_data.txt to the temp directory
			this.writeContextFiles(tempDir, request);
			// 2. If using remote Docker, copy files into the container
			this.uploadFilesIfRemote(containerId, tempDir);

			// 3. Start the container and wait for completion within timeout
			dockerClient.startContainerCmd(containerId).exec();
			dockerClient.waitContainerCmd(containerId)
				.start()
				.awaitCompletion(this.properties.getContainerTimeout(), TimeUnit.SECONDS);

			// 4. Fetch execution logs (stdout and stderr)
			LogResult logs = this.fetchExecutionLogs(containerId, tempDir);
			String stdout = logs.stdout;
			String stderr = logs.stderr;

			// 5. Check exit code for success/failure
			InspectContainerResponse inspectResponse = dockerClient.inspectContainerCmd(containerId).exec();
			int exitCode = Objects.requireNonNull(inspectResponse.getState().getExitCodeLong()).intValue();
			if (exitCode != 0) {
				String errorMessage = "Docker exit code " + exitCode + ". Stderr: " + stderr + ". Stdout: " + stdout;
				log.error("Error executing Docker container {}: {}", containerId, errorMessage);
				return TaskResponse.failure(stdout, stderr);
			}
			return TaskResponse.success(stdout);
		}
		catch (Exception e) {
			log.error("Error executing task in container: {}", e.getMessage());
			return TaskResponse.exception(e.getMessage());
		}
	}

	// --- Helper Methods ---

	/**
	 * 组装容器启动命令。
	 * <p>
	 * 命令格式：先安装依赖（如有），然后在超时时间内执行 Python 脚本。
	 * {@code timeout -s SIGKILL 超时时间 python3 -u script.py < input_data.txt}
	 *
	 * @param tempDir 临时目录路径
	 * @return 完整的 shell 命令字符串
	 */
	private String buildExecutionCommand(Path tempDir) {
		return String.format(
				"if [ -s requirements.txt ]; then pip3 install --no-cache-dir -r requirements.txt > /dev/null; fi && timeout -s SIGKILL %s python3 -u script.py < input_data.txt",
				properties.getCodeTimeout());
	}

	/**
	 * 将任务请求中的代码、依赖和输入数据写入临时目录文件。
	 *
	 * @param tempDir 临时目录路径
	 * @param request 代码任务请求
	 * @throws IOException 如果文件写入失败
	 */
	private void writeContextFiles(Path tempDir, TaskRequest request) throws IOException {
		Files.write(tempDir.resolve("script.py"),
				StringUtils.hasText(request.code()) ? request.code().getBytes() : "".getBytes());
		Files.write(tempDir.resolve("requirements.txt"),
				StringUtils.hasText(request.requirement()) ? request.requirement().getBytes() : "".getBytes());
		Files.write(tempDir.resolve("input_data.txt"),
				StringUtils.hasText(request.input()) ? request.input().getBytes() : "".getBytes());
	}

	/**
	 * 在远程 Docker 模式下，将文件通过 Docker API 拷贝到容器内。
	 * <p>
	 * 本地模式下不需要此操作，因为直接通过 bind mount 挂载。
	 *
	 * @param containerId 容器 ID
	 * @param tempDir     本地临时目录
	 */
	private void uploadFilesIfRemote(String containerId, Path tempDir) {
		if (!this.isRemote) {
			return;
		}
		String[] files = { "script.py", "requirements.txt", "input_data.txt" };
		for (String file : files) {
			dockerClient.copyArchiveToContainerCmd(containerId)
				.withHostResource(tempDir.resolve(file).toString())
				.withRemotePath("/app/")
				.exec();
		}
	}

	/**
	 * 日志记录辅助类，存储 stdout 和 stderr 的抓取结果。
	 */
	private record LogResult(String stdout, String stderr) {
	}

	/**
	 * 抓取容器的执行日志（stdout 和 stderr）。
	 * <p>
	 * 通过 Docker logs API 实时流式读取容器输出，设置了 5MB 的大小限制防止内存溢出。
	 *
	 * @param containerId 容器 ID
	 * @param tempDir     临时目录（用于获取文件名等信息）
	 * @return 包含 stdout 和 stderr 日志的 LogResult
	 * @throws InterruptedException 如果日志读取被中断
	 */
	private LogResult fetchExecutionLogs(String containerId, Path tempDir) throws InterruptedException {
		StringBuilder stdoutBuilder = new StringBuilder();
		StringBuilder stderrBuilder = new StringBuilder();

		// 设置日志大小上限为 5MB
		final int MAX_LOG_SIZE = 5 * 1024 * 1024;
		dockerClient.logContainerCmd(containerId)
			.withStdOut(true)
			.withStdErr(true)
			.exec(new ResultCallback.Adapter<Frame>() {
				@Override
				public void onNext(Frame item) {
					String payload = new String(item.getPayload(), StandardCharsets.UTF_8);
					if (item.getStreamType() == StreamType.STDOUT) {
						appendWithLimit(stdoutBuilder, payload, MAX_LOG_SIZE);
					}
					else if (item.getStreamType() == StreamType.STDERR) {
						appendWithLimit(stderrBuilder, payload, MAX_LOG_SIZE);
					}
				}
			})
			.awaitCompletion();

		return new LogResult(stdoutBuilder.toString(), stderrBuilder.toString());
	}

	/**
	 * 带大小限制的字符串追加，超过限制后截断后续内容。
	 * <p>
	 * 防止日志过大导致内存溢出。
	 *
	 * @param builder 字符串构建器
	 * @param payload 要追加的内容
	 * @param limit   大小限制（字节数）
	 */
	private void appendWithLimit(StringBuilder builder, String payload, int limit) {
		if (builder.length() < limit) {
			builder.append(payload);
		}
		else if (builder.length() == limit) {
			builder.append("\n...[Output truncated due to size limit]...");
			builder.append(" "); // Prevent re-entry
		}
	}

	@Override
	protected void stopContainer(String containerId) throws Exception {
		try {
			this.dockerClient.stopContainerCmd(containerId).exec();
			log.info("Successfully stopped container: {}", containerId);
		}
		catch (Exception e) {
			log.warn("Failed to stop container: {}, message: {}", containerId, e.getMessage());
		}
	}

	@Override
	protected void removeContainer(String containerId) throws Exception {
		try {
			this.dockerClient.removeContainerCmd(containerId).withForce(true).exec();
			Path tempDir = containerTempPath.get(containerId);
			if (tempDir != null) {
				this.clearTempDir(tempDir);
			}
			containerTempPath.remove(containerId);
			log.info("Successfully removed container: {}", containerId);
		}
		catch (Exception e) {
			log.warn("Failed to remove container: {}, message: {}", containerId, e.getMessage());
		}
	}

	@Override
	protected void shutdownPool() throws Exception {
		try {
			super.shutdownPool();
			this.dockerClient.close();
		}
		catch (IOException ignored) {

		}
	}

}
