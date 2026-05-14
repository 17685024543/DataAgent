## ADDED Requirements

### Requirement: 本地 Python 执行
系统 SHALL 通过 `subprocess` 使用本地 Python 解释器执行代码，支持可配置超时。

#### Scenario: 本地执行成功
- **WHEN** 调用 `execute(code="print(1+1)", mode="local")`
- **THEN** 代码写入临时文件，通过 `python3` 执行，捕获 stdout/stderr 并返回

#### Scenario: 执行超时
- **WHEN** 代码执行超过配置的超时时间
- **THEN** 进程被终止，返回超时错误

#### Scenario: 解释器发现
- **WHEN** PATH 中找不到 `python3`
- **THEN** 按顺序搜索 `pypy3`, `py3`, `python`, `pypy`, `py`

### Requirement: Docker Python 执行
系统 SHALL 在隔离的 Docker 容器中执行 Python 代码，带资源限制。

#### Scenario: Docker 执行
- **WHEN** 调用 `execute(code="...", mode="docker")`
- **THEN** 使用配置的镜像创建 Docker 容器，设置内存/CPU 限制，挂载代码并执行，捕获 stdout/stderr

#### Scenario: 容器清理
- **WHEN** Docker 执行完成（成功或失败）
- **THEN** 容器和临时文件被清理

#### Scenario: 自动拉取镜像
- **WHEN** 配置的 Docker 镜像本地不存在
- **THEN** 自动从 registry 拉取镜像

#### Scenario: Windows 降级
- **WHEN** Docker 在 Windows 上不可用
- **THEN** 降级为本地执行模式

### Requirement: AI 模拟执行
系统 SHALL 支持将代码发送给 LLM 进行模拟执行（不实际运行）。

#### Scenario: AI 模拟
- **WHEN** 调用 `execute(code="...", mode="ai_simulation")`
- **THEN** 代码和模拟 prompt 发送给 LLM；返回模拟输出

### Requirement: 任务请求/响应格式
系统 SHALL 接受 `TaskRequest(code, input, requirement)` 并返回 `TaskResponse(is_success, stdout, stderr, exception_msg)`。

#### Scenario: 带 pip 依赖的请求
- **WHEN** `TaskRequest` 包含 `requirement="pandas>=2.0"`
- **THEN** 执行前安装依赖（本地: pip install; Docker: requirements.txt）

### Requirement: 可配置执行模式
系统 SHALL 支持通过配置选择执行模式：`DOCKER`、`LOCAL` 或 `AI_SIMULATION`。

#### Scenario: 模式选择
- **WHEN** 配置 `code_executor.mode=LOCAL`
- **THEN** 所有代码执行使用本地 subprocess 执行器

### Requirement: 本地执行安全限制
系统 SHALL 在本地模式下实施安全限制，防止恶意代码损害服务。

#### Scenario: 文件系统访问限制
- **WHEN** 本地执行代码
- **THEN** 工作目录限制为临时目录，禁止访问项目源码和配置文件

#### Scenario: 危险模块导入检查
- **WHEN** 代码尝试导入 `os.system`、`subprocess.call` 等危险调用
- **THEN** 通过 AST 检查在执行前拒绝，返回安全错误

#### Scenario: 白名单模块
- **WHEN** 代码导入 `pandas`, `numpy`, `matplotlib` 等数据分析库
- **THEN** 允许导入，不触发安全检查

#### Scenario: 资源限制
- **WHEN** 本地执行代码
- **THEN** 通过 `resource.setrlimit()` 限制内存（默认 512MB），通过 `subprocess` 的 `timeout` 参数限制执行时间（默认 30s）
