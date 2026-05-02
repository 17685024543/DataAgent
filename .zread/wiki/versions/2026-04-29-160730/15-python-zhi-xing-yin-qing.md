Python 执行引擎是 DataAgent 系统中负责**数据分析代码隔离运行**的核心子系统。当 Planner 规划出 Python 分析步骤后，该引擎将接管代码生成、沙箱化执行、结果解析与错误重试的完整生命周期，为用户提供超越 SQL 聚合能力的高级数据分析功能——包括统计建模、趋势分析和多维度计算等。本文深入解析引擎的架构设计、容器池管理机制、多模式执行策略和容错降级方案。

## 在工作流中的定位

Python 执行引擎并非独立运行的服务，而是作为**状态图工作流的子链**嵌入整体数据处理管线。PlannerNode 规划出执行计划后，PlanExecutorNode 负责按步骤调度，当当前步骤的 `tool_to_use` 为 `PYTHON_GENERATE_NODE` 时，工作流进入 Python 三节点链路：**生成 → 执行 → 分析**。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    PlanExec[PlanExecutorNode] -->|PYTHON_GENERATE_NODE| PyGen[PythonGenerateNode]
    PyGen --> PyExec[PythonExecuteNode]
    PyExec -->|成功| PyAnalyze[PythonAnalyzeNode]
    PyExec -->|失败且未超限| PyGen
    PyExec -->|失败且超限| Fallback[降级模式]
    Fallback --> PyAnalyze
    PyAnalyze --> PlanExec
    
    classDef gen fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    classDef exec fill:#FFF8E1,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    classDef analyze fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef fallback fill:#FEF3C7,stroke:#D97706,stroke-width:1px,color:#1F2937;
    classDef plan fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    
    class PlanExec plan
    class PyGen gen
    class PyExec exec
    class PyAnalyze analyze
    class Fallback fallback
```

三个节点的连接关系在状态图配置中明确定义：`PYTHON_GENERATE_NODE → PYTHON_EXECUTE_NODE` 为无条件边，而 `PYTHON_EXECUTE_NODE` 之后通过 `PythonExecutorDispatcher` 进行条件路由，可通往 `PYTHON_ANALYZE_NODE`、`PYTHON_GENERATE_NODE`（重试）或 `END`（终止）。

Sources: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L220-L225)

## 三节点详解

### PythonGenerateNode：AI 代码生成

`PythonGenerateNode` 是链路入口，负责根据用户需求、数据库表结构和 SQL 查询结果样例，调用 LLM 生成可执行的 Python 脚本。该节点将以下上下文注入 Prompt 模板：

- **`database_schema`**：当前数据源的表结构信息（来自 `SchemaDTO`）
- **`sample_input`**：SQL 查询结果的前 5 条样本数据（来自 `SQL_RESULT_LIST_MEMORY`）
- **`plan_description`**：Planner 当前步骤的 `toolParameters`，即编程需求指令
- **`python_memory`** / **`python_timeout`**：来自配置的资源约束参数

Prompt 模板对生成的代码有严格规范：代码必须从 `sys.stdin` 读取 JSON 输入、通过 `print(json.dumps(...))` 输出 JSON 结果、使用 `pandas` 进行数据分析、禁止文件/网络/系统调用操作。当上一次 Python 执行失败时，节点会将上次代码和错误信息追加到用户提示中，引导 LLM 修正代码。每次生成都会递增 `PYTHON_TRIES_COUNT` 计数器。

Sources: [PythonGenerateNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PythonGenerateNode.java#L70-L128), [python-generator.txt](data-agent-management/src/main/resources/prompts/python-generator.txt#L1-L161)

### PythonExecuteNode：沙箱化执行

`PythonExecuteNode` 是执行核心，接收生成的 Python 代码和 SQL 查询结果，通过 `CodePoolExecutorService` 接口提交到隔离容器中运行。其核心逻辑为：

1. **上下文组装**：从状态中提取 `PYTHON_GENERATE_NODE_OUTPUT`（代码）和 `SQL_RESULT_LIST_MEMORY`（输入数据），构建 `TaskRequest`
2. **提交执行**：调用 `codePoolExecutor.runTask(taskRequest)` 获取 `TaskResponse`
3. **结果处理**：成功时对 stdout 进行 Unicode 转义解析；失败时检查重试次数，未超限则抛出异常触发重试，超限则启动**降级模式**——设置 `PYTHON_FALLBACK_MODE=true`，跳过实际代码执行直接进入分析节点
4. **流式输出**：通过 `FluxUtil.createStreamingGeneratorWithMessages` 构建实时 SSE 流，将执行过程信息推送至前端

降级模式是引擎的重要容错机制：当 Python 代码连续执行失败超过 `pythonMaxTriesCount`（默认 5 次）时，引擎不会阻塞整个工作流，而是标记降级状态并继续流程，`PythonAnalyzeNode` 检测到降级标记后会返回固定的错误提示而非崩溃。

Sources: [PythonExecuteNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PythonExecuteNode.java#L50-L166), [PythonExecutorDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/PythonExecutorDispatcher.java#L32-L67)

### PythonAnalyzeNode：结果分析

`PythonAnalyzeNode` 是链路出口，将 Python 脚本的原始输出转化为面向用户的自然语言分析总结。该节点有两种运行模式：

- **正常模式**：调用 LLM，将用户原始查询和 Python 输出结果注入 `python-analyze` Prompt 模板，生成结构化的分析总结
- **降级模式**：检测到 `PYTHON_FALLBACK_MODE=true` 时，跳过 LLM 调用，直接返回固定的降级提示信息

无论哪种模式，分析结果都会被写入 `SQL_EXECUTE_NODE_OUTPUT` 映射的 `step_{N}_analysis` 键中，并推进 `PLAN_CURRENT_STEP` 计数器，使 `PlanExecutorNode` 能够调度后续步骤。

Sources: [PythonAnalyzeNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PythonAnalyzeNode.java#L48-L100), [python-analyze.txt](data-agent-management/src/main/resources/prompts/python-analyze.txt#L1-L109)

## CodePoolExecutorService：容器池抽象

Python 代码的实际运行由 `CodePoolExecutorService` 接口统一抽象。该接口定义了简洁的契约：

```java
public interface CodePoolExecutorService {
    TaskResponse runTask(TaskRequest request);
    
    record TaskRequest(String code, String input, String requirement) {}
    record TaskResponse(boolean isSuccess, boolean executionSuccessButResultFailed,
                        String stdOut, String stdErr, String exceptionMsg) {}
}
```

`TaskRequest` 携带三元组：**代码本体**、**标准输入数据**（JSON 格式的 SQL 结果）和**依赖声明**（`requirements.txt` 内容）。`TaskResponse` 通过 `isSuccess` 和 `executionSuccessButResultFailed` 两个布尔值区分三种结果状态：执行成功、执行成功但业务逻辑失败（如 `exitCode != 0`）、执行异常。

Sources: [CodePoolExecutorService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/CodePoolExecutorService.java#L24-L63)

## 工厂模式与三种实现

`CodePoolExecutorServiceFactory` 作为 Spring `FactoryBean`，根据 `CodeExecutorProperties.codePoolExecutor` 配置值动态选择实现类：

| 实现类 | 枚举值 | 适用场景 | 隔离级别 | 依赖要求 |
|--------|--------|----------|----------|----------|
| `DockerCodePoolExecutorService` | `DOCKER` | **生产环境推荐** | 容器级隔离 | Docker 引擎 |
| `LocalCodePoolExecutorService` | `LOCAL` | 开发/测试环境 | 进程级隔离 | 本地 Python3 |
| `AiSimulationCodeExecutorService` | `AI_SIMULATION` | 无 Docker 环境的快速验证 | 无隔离（AI 模拟） | LLM 服务 |

Sources: [CodePoolExecutorServiceFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/CodePoolExecutorServiceFactory.java#L35-L57), [CodePoolExecutorEnum.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/CodePoolExecutorEnum.java#L24-L28)

### Docker 实现：容器池架构

`DockerCodePoolExecutorService` 是生产环境的推荐实现，基于 Docker 容器提供**进程级和资源级**的完全隔离。其架构继承自 `AbstractCodePoolExecutorService`，采用**核心容器 + 临时容器 + 任务队列**的三级缓冲模型：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 25, "rankSpacing": 35}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    Request[TaskRequest] --> CorePool{核心容器池有空闲?}
    CorePool -->|是| CoreExec[使用核心容器执行]
    CorePool -->|否| TempPool{临时容器池有空闲?}
    TempPool -->|是| TempExec[使用临时容器执行]
    TempPool -->|否| CanCreateCore{核心容器未满?}
    CanCreateCore -->|是| CreateCore[创建新核心容器]
    CanCreateCore -->|否| CanCreateTemp{临时容器未满?}
    CanCreateTemp -->|是| CreateTemp[创建新临时容器]
    CanCreateTemp -->|否| Queue[进入任务队列等待]
    CreateCore --> CoreExec
    CreateTemp --> TempExec
    
    CoreExec --> Done[返回 TaskResponse]
    TempExec --> Done
    Queue --> Done
    
    classDef req fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    classDef core fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    classDef temp fill:#FFF8E1,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    classDef queue fill:#FEF3C7,stroke:#D97706,stroke-width:1px,color:#1F2937;
    classDef done fill:#F0FDF4,stroke:#22C55E,stroke-width:1px,color:#1F2937;
    
    class Request req
    class CorePool,TempPool,CanCreateCore,CanCreateTemp decision
    class CoreExec,CreateCore core
    class TempExec,CreateTemp temp
    class Queue queue
    class Done done
```

**核心容器**（`coreContainerNum`，默认 2 个）是长期存活的容器实例，执行完任务后回到"就绪"队列复用，适合高频任务场景。**临时容器**（`tempContainerNum`，默认 2 个）在空闲 `tempContainerAliveTime`（默认 5 分钟）后自动销毁，用于应对突发负载。**任务队列**（`taskQueueSize`，默认 5）在所有容器满载时暂存等待任务。

Docker 容器的单次执行流程如下：

1. **文件准备**：将 Python 脚本（`script.py`）、依赖声明（`requirements.txt`）和输入数据（`input_data.txt`）写入临时目录
2. **文件传输**：本地模式使用 Bind Mount 直接挂载，远程模式使用 `copyArchiveToContainerCmd` 复制文件
3. **容器启动**：执行命令 `pip install -r requirements.txt && timeout {codeTimeout} python3 -u script.py < input_data.txt`
4. **日志收集**：通过 Docker API 收集 stdout/stderr，设置 5MB 大小限制
5. **状态清理**：停止并删除容器，清理临时目录

容器安全配置包括：内存限制（`limitMemory`，默认 500MB）、CPU 核数限制（`cpuCore`，默认 1）、丢弃所有 Linux Capabilities（`CapDrop ALL`）、网络隔离模式（`networkMode`，默认 `none`）。

Sources: [AbstractCodePoolExecutorService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/impls/AbstractCodePoolExecutorService.java#L47-L421), [DockerCodePoolExecutorService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/impls/DockerCodePoolExecutorService.java#L61-L459)

### 本地实现：进程级执行

`LocalCodePoolExecutorService` 使用本地 Python3 解释器直接运行代码，将临时目录作为"容器"。其执行流程与 Docker 实现类似，但隔离级别较低：通过 `ProcessBuilder` 创建子进程，支持标准输入重定向、stdout/stderr 异步读取和超时控制。

该实现自动检测系统 PATH 中的 Python 解释器，按优先级尝试 `python3`、`pypy3`、`py3`、`python`、`pypy`、`py`。同样支持 `pip install` 安装依赖，即使安装失败也会尝试执行代码。

**注意**：本地模式仅建议用于开发和测试环境。由于代码直接在宿主机上运行，存在安全风险，生产环境应使用 Docker 模式。

Sources: [LocalCodePoolExecutorService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/impls/LocalCodePoolExecutorService.java#L45-L260)

### AI 模拟实现：无环境验证

`AiSimulationCodeExecutorService` 是一个特殊的"无执行"实现，不实际运行 Python 代码，而是将代码和输入数据提交给 LLM，由 AI 模拟代码执行并直接输出分析结果。该实现完全绕过容器池抽象，适用于**无 Docker 环境的快速功能验证**或**演示场景**。

由于不经过真实执行，AI 模拟的结果可能存在偏差，不建议用于生产环境的准确数据分析。

Sources: [AiSimulationCodeExecutorService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/code/impls/AiSimulationCodeExecutorService.java#L29-L64)

## 配置参考

Python 执行引擎的所有配置项均位于 `spring.ai.alibaba.data-agent.code-executor` 前缀下：

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `code-pool-executor` | Enum | `DOCKER` | 执行器类型：`DOCKER` / `LOCAL` / `AI_SIMULATION` |
| `host` | String | `null` | Docker Host 地址，null 时自动检测 |
| `image-name` | String | `continuumio/anaconda3:latest` | Python 容器镜像 |
| `container-name-prefix` | String | `nl2sql-python-exec-` | 容器名称前缀 |
| `task-queue-size` | Integer | `5` | 任务阻塞队列容量 |
| `core-container-num` | Integer | `2` | 核心容器最大数量 |
| `temp-container-num` | Integer | `2` | 临时容器最大数量 |
| `temp-container-alive-time` | Integer | `5` | 临时容器空闲存活时间（分钟） |
| `limit-memory` | Long | `500` | 容器最大内存（MB） |
| `cpu-core` | Long | `1` | 容器 CPU 核数 |
| `code-timeout` | String | `60s` | Python 代码执行超时时间 |
| `container-timeout` | Long | `3000` | 容器最大运行时间（秒） |
| `network-mode` | String | `none` | 容器网络模式 |
| `python-max-tries-count` | Integer | `5` | Python 执行失败最大重试次数 |

Sources: [CodeExecutorProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/CodeExecutorProperties.java#L32-L127), [application.yml](data-agent-management/src/main/resources/application.yml#L37-L41)

## 状态键与错误处理

Python 链路使用以下状态键在节点间传递数据：

| 状态键 | 类型 | 写入节点 | 说明 |
|--------|------|----------|------|
| `PYTHON_GENERATE_NODE_OUTPUT` | String | PythonGenerateNode | 生成的 Python 代码 |
| `PYTHON_EXECUTE_NODE_OUTPUT` | String | PythonExecuteNode | 执行结果（成功时为 stdout，失败时为错误信息） |
| `PYTHON_ANALYSIS_NODE_OUTPUT` | Flux | PythonAnalyzeNode | 分析结果的流式输出 |
| `PYTHON_IS_SUCCESS` | Boolean | PythonExecuteNode | 代码执行是否成功 |
| `PYTHON_TRIES_COUNT` | Integer | PythonGenerateNode | 已尝试次数（每次生成递增） |
| `PYTHON_FALLBACK_MODE` | Boolean | PythonExecuteNode | 是否进入降级模式 |
| `SQL_RESULT_LIST_MEMORY` | List | SqlExecuteNode | SQL 查询结果数据（Python 节点的输入源） |

重试机制由 `PythonExecutorDispatcher` 实现：执行失败时，若 `PYTHON_TRIES_COUNT < pythonMaxTriesCount`，则路由回 `PYTHON_GENERATE_NODE` 重新生成代码；否则设置 `PYTHON_FALLBACK_MODE=true`，进入降级路径。降级模式下，`PythonExecuteNode` 直接输出空 JSON `{}`，`PythonAnalyzeNode` 返回固定提示信息，工作流不会阻塞。

Sources: [Constant.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/constant/Constant.java#L121-L143), [PythonExecutorDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/PythonExecutorDispatcher.java#L40-L65)

## 安全约束

Python 执行引擎在多个层面实施安全防护：

- **Prompt 级约束**：代码生成 Prompt 明确禁止文件/网络操作、系统调用和危险库（`pickle` 等）
- **容器级隔离**：Docker 模式下丢弃所有 Linux Capabilities、网络设为 `none`、内存和 CPU 有硬限制
- **执行级控制**：通过 `timeout` 命令限制代码执行时间，stdout/stderr 设置 5MB 大小限制
- **容器状态管理**：`AbstractCodePoolExecutorService` 维护 `ConcurrentHashMap` 跟踪每个容器的 `READY`/`RUNNING`/`REMOVING` 三态，执行异常的容器会被标记为损坏并自动销毁重建