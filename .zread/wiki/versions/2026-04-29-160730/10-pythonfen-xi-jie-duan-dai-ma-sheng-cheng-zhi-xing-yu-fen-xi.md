Python分析阶段是DataAgent工作流引擎的核心执行环节之一，负责将SQL查询结果转化为深度数据分析。该阶段通过**代码生成→安全执行→结果分析**的三阶段闭环，实现了从结构化数据到可执行分析代码再到智能分析结论的完整转化流程。这一设计使系统能够超越简单SQL查询的局限，通过Python的强大数据处理能力完成复杂的统计分析、数据建模和趋势预测等高级分析任务。

## 架构概览：三节点流水线

Python分析阶段采用**生产者-消费者-分析者**的三节点流水线架构，每个节点职责单一且边界清晰。整个流程由PlannerNode规划，PlanExecutorNode调度执行，形成完整的工作流闭环。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    PlanExecutor[PlanExecutorNode] -->|Python步骤| PyGen[PythonGenerateNode]
    PyGen --> PyExec[PythonExecuteNode]
    PyExec --> PyGate{执行结果判断}
    PyGate -->|成功| PyAnalyze[PythonAnalyzeNode]
    PyGate -->|失败且未超最大重试| PyGen
    PyGate -->|失败且超过最大重试| Fallback[降级模式]
    PyAnalyze --> PlanExecutor
    Fallback --> PyAnalyze
    
    classDef node fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    classDef fallback fill:#FFF1F2,stroke:#EF4444,stroke-width:1px,color:#1F2937;
    
    class PlanExecutor,PyGen,PyExec,PyAnalyze node
    class PyGate decision
    class Fallback fallback
```

**核心数据流**：SQL查询结果 → Python代码 → 执行结果 → 分析结论 → 工作流状态更新

## PythonGenerateNode：智能代码生成

PythonGenerateNode是Python分析阶段的入口节点，负责根据用户需求、数据库结构和SQL查询结果生成可执行的Python代码。该节点采用**上下文感知的代码生成策略**，通过多维度信息融合生成高质量的数据分析代码。

### 上下文信息构建

节点从工作流状态中提取四类关键上下文信息：

| 上下文类型 | 状态键 | 数据类型 | 用途 |
|------------|--------|----------|------|
| 数据库结构 | `TABLE_RELATION_OUTPUT` | `SchemaDTO` | 提供表结构、字段类型和关系信息 |
| SQL查询结果 | `SQL_RESULT_LIST_MEMORY` | `List<Map<String, String>>` | 提供实际数据样本，限制最多5条 |
| 执行计划参数 | 当前执行步骤 | `ExecutionStep.ToolParameters` | 指定当前步骤的具体分析需求 |
| 重试状态 | `PYTHON_IS_SUCCESS` | `Boolean` | 标识上次执行是否成功 |

**代码生成模板**：系统使用预定义的Python代码生成模板，该模板定义了严格的代码规范和约束条件。模板要求代码必须：从`sys.stdin`读取JSON输入，输出标准JSON结果，使用异常处理机制，且只能使用`continuumio/anaconda3`镜像中预装的库。

### 重试机制与错误反馈

当Python代码执行失败时，节点会自动进入**错误反馈模式**。系统会将上次生成的代码和错误信息作为额外上下文传递给LLM，指导其生成修正后的代码。这种设计显著提高了代码生成的成功率，体现了**自我修正**的智能特性。

**关键实现逻辑**：
1. 检测到`PYTHON_IS_SUCCESS`为`false`时，构造包含错误信息的用户提示
2. 从状态中提取上次生成的代码（`PYTHON_GENERATE_NODE_OUTPUT`）和错误信息（`PYTHON_EXECUTE_NODE_OUTPUT`）
3. 使用`PromptConstant.getPythonGeneratorPromptTemplate()`加载模板，渲染动态参数
4. 调用LLM服务生成新的Python代码，自动处理Markdown标记清理

**流式处理**：节点采用Flux流式处理模式，支持实时代码生成输出，提升用户体验。代码生成完成后，自动添加Python文本类型标记，便于前端解析。

## PythonExecuteNode：安全容器执行

PythonExecuteNode负责在安全的容器化环境中执行生成的Python代码，这是整个分析阶段最关键的执行环节。该节点通过**容器池管理**和**资源限制**机制确保代码执行的安全性和可靠性。

### 执行引擎架构

系统提供三种Python执行引擎实现，通过`CodeExecutorProperties.codePoolExecutor`配置选择：

| 执行引擎 | 实现类 | 特点 | 适用场景 |
|----------|--------|------|----------|
| Docker容器 | `DockerCodePoolExecutorService` | 完全隔离，资源限制严格 | 生产环境 |
| 本地执行 | `LocalCodePoolExecutorService` | 无隔离，性能好 | 开发测试环境 |
| AI模拟 | `AiSimulationCodeExecutorService` | 模拟执行，无实际运行 | 演示验证 |

**Docker执行引擎**是生产环境的推荐实现，它通过以下机制确保安全：
- **资源限制**：内存限制（默认500MB）、CPU核心数限制（默认1核）、执行时间限制（默认60秒）
- **网络隔离**：默认`none`网络模式，禁止网络访问
- **文件系统隔离**：使用临时目录和只读绑定挂载
- **能力限制**：`withCapDrop(Capability.ALL)`移除所有Linux能力

### 容器池管理

`AbstractCodePoolExecutorService`实现了容器池的核心管理逻辑：

1. **核心容器池**：预创建的容器实例，快速响应任务请求
2. **临时容器池**：按需创建的容器实例，处理突发任务负载
3. **任务队列**：当容器资源不足时，任务暂存于队列中等待执行
4. **生命周期管理**：自动清理过期容器，避免资源泄漏

**执行流程**：
```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 20, "rankSpacing": 30}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
    Task[任务请求] --> Queue{队列检查}
    Queue -->|有空闲容器| Exec[执行任务]
    Queue -->|无空闲容器| Wait[等待或创建临时容器]
    Exec --> Result[获取结果]
    Wait --> Exec
    
    classDef node fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    
    class Task,Wait,Exec,Result node
    class Queue decision
```

### 错误处理与降级机制

PythonExecuteNode实现了**多层级错误处理策略**：

1. **执行成功**：直接返回标准输出结果
2. **执行失败（未超最大重试次数）**：抛出异常，触发重试机制
3. **执行失败（超过最大重试次数）**：进入降级模式，设置`PYTHON_FALLBACK_MODE`状态
4. **异常情况**：捕获所有异常，返回错误信息，标记执行失败

**降级模式**是系统的重要容错机制。当Python代码多次执行失败后，系统不会中断整个工作流，而是进入降级模式，使用固定的错误提示信息继续流程。这种设计确保了系统的**高可用性**，避免了因局部错误导致整个分析流程失败。

**关键配置参数**（`CodeExecutorProperties`）：
- `pythonMaxTriesCount`：Python执行最大重试次数（默认5次）
- `limitMemory`：容器内存限制（默认500MB）
- `codeTimeout`：Python代码执行超时时间（默认60秒）
- `containerTimeout`：容器最大运行时间（默认3000秒）
- `networkMode`：网络模式（默认`none`）

## PythonAnalyzeNode：智能结果分析

PythonAnalyzeNode是Python分析阶段的最后一个节点，负责将Python代码的执行结果转化为人类可读的分析结论。该节点采用**自然语言生成技术**，将原始数据转化为结构清晰的总结性描述。

### 分析流程

节点执行流程包括三个关键步骤：

1. **上下文收集**：从状态中提取用户查询、Python执行结果和当前步骤信息
2. **降级模式检测**：检查是否进入降级模式，若是则返回固定错误提示
3. **LLM分析**：调用LLM服务，基于Python输出和用户查询生成分析结论

**提示词设计**：系统使用专门的`python-analyze.txt`提示词模板，该模板定义了严格的输出规范：
- 只输出自然语言总结，不包含代码或格式标记
- 总结内容直接回应用户查询需求
- 处理异常情况（空结果或错误）
- 语言简洁明了，避免技术术语

### 结果存储与状态更新

分析完成后，节点会更新工作流状态，将分析结论存储在`SQL_EXECUTE_NODE_OUTPUT`中，格式为`step_{步骤号}_analysis`。同时，将当前步骤号加1，为下一个执行步骤做准备。

**关键实现细节**：
- 使用`FluxUtil.createStreamingGeneratorWithMessages`实现流式分析输出
- 通过`PlanProcessUtil.getCurrentStepNumber`获取当前步骤号
- 分析结论与SQL执行结果合并存储，形成完整的执行记录

## 工作流集成：从规划到执行

Python分析阶段并非独立存在，而是深度集成在DataAgent的工作流引擎中。其执行由**PlannerNode**规划，**PlanExecutorNode**调度，形成完整的执行闭环。

### 规划阶段

在PlannerNode中，系统会根据用户问题、数据库结构和业务知识生成执行计划。计划中的每个步骤都指定`toolToUse`字段，当该字段为`PYTHON_GENERATE_NODE`时，表示需要执行Python分析。

**计划验证**：PlanExecutorNode在执行前会验证计划的完整性和有效性：
1. 检查计划结构是否完整
2. 验证每个步骤的工具名称是否在支持列表中（`SQL_GENERATE_NODE`、`PYTHON_GENERATE_NODE`、`REPORT_GENERATOR_NODE`）
3. 验证Python步骤是否包含必要的`instruction`参数

### 调度执行

PlanExecutorNode通过`PlanExecutorDispatcher`调度Python分析阶段的执行：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 20, "rankSpacing": 30}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    PlanExecutor[PlanExecutorNode] --> Validate[计划验证]
    Validate --> CheckStep[检查当前步骤]
    CheckStep --> PythonStep{Python步骤?}
    PythonStep -->|是| PythonGen[PythonGenerateNode]
    PythonStep -->|否| NextStep[其他步骤]
    
    classDef node fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    
    class PlanExecutor,Validate,CheckStep,PythonGen,NextStep node
    class PythonStep decision
```

### 状态管理

Python分析阶段通过多个状态键管理执行流程：

| 状态键 | 类型 | 用途 |
|--------|------|------|
| `PYTHON_GENERATE_NODE` | 节点标识 | Python代码生成节点 |
| `PYTHON_EXECUTE_NODE` | 节点标识 | Python代码执行节点 |
| `PYTHON_ANALYZE_NODE` | 节点标识 | Python结果分析节点 |
| `PYTHON_GENERATE_NODE_OUTPUT` | `String` | 生成的Python代码 |
| `PYTHON_EXECUTE_NODE_OUTPUT` | `String` | Python执行结果或错误信息 |
| `PYTHON_IS_SUCCESS` | `Boolean` | 执行是否成功 |
| `PYTHON_TRIES_COUNT` | `Integer` | 重试次数 |
| `PYTHON_FALLBACK_MODE` | `Boolean` | 是否进入降级模式 |
| `SQL_RESULT_LIST_MEMORY` | `List<Map>` | SQL查询结果样本 |

## 配置与优化

### 配置参数详解

Python分析阶段的配置通过`CodeExecutorProperties`类管理，主要参数包括：

**执行引擎配置**：
- `codePoolExecutor`：执行引擎类型，可选`docker`、`local`、`ai-simulation`
- `host`：Docker主机地址，默认自动检测
- `imageName`：Docker镜像名称，默认`continuumio/anaconda3:latest`
- `containerNamePrefix`：容器名称前缀，默认`nl2sql-python-exec-`

**资源限制配置**：
- `limitMemory`：容器内存限制（MB），默认500
- `cpuCore`：容器CPU核心数，默认1
- `codeTimeout`：Python代码执行超时时间（秒），默认60
- `containerTimeout`：容器最大运行时间（秒），默认3000
- `networkMode`：网络模式，默认`none`

**并发配置**：
- `taskQueueSize`：任务队列大小，默认5
- `coreContainerNum`：核心容器数量，默认2
- `tempContainerNum`：临时容器数量，默认2
- `coreThreadSize`：线程池核心线程数，默认5
- `maxThreadSize`：线程池最大线程数，默认5

**重试配置**：
- `pythonMaxTriesCount`：Python执行最大重试次数，默认5

### 性能优化建议

1. **容器池大小调整**：根据并发分析任务数量调整`coreContainerNum`和`tempContainerNum`
2. **内存限制优化**：根据实际数据分析复杂度调整`limitMemory`，避免频繁OOM
3. **超时时间设置**：根据典型分析任务时长调整`codeTimeout`和`containerTimeout`
4. **镜像定制**：创建包含常用依赖的自定义镜像，减少`pip install`时间

## 最佳实践与注意事项

### 代码生成最佳实践

1. **清晰的需求描述**：在执行计划中提供详细的`instruction`，明确分析目标和输出格式
2. **数据样本利用**：系统自动提供5条SQL查询结果样本，帮助LLM理解数据结构
3. **错误信息利用**：当代码执行失败时，系统会提供详细的错误信息，指导LLM生成修正代码

### 安全注意事项

1. **网络隔离**：生产环境务必使用`networkMode: none`，防止数据泄露
2. **资源限制**：合理设置内存和CPU限制，防止资源滥用
3. **代码审查**：对于敏感数据，考虑在代码生成前增加人工审核环节
4. **日志监控**：监控Python执行日志，及时发现异常行为

### 故障排查指南

| 问题现象 | 可能原因 | 解决方案 |
|----------|----------|----------|
| Python代码执行超时 | 分析逻辑复杂或数据量大 | 增加`codeTimeout`，优化代码逻辑 |
| 容器内存不足 | 数据处理内存占用高 | 增加`limitMemory`，优化内存使用 |
| 容器创建失败 | Docker服务异常 | 检查Docker服务状态，验证镜像可用性 |
| 代码生成质量差 | 需求描述不清晰 | 优化`instruction`，提供更多上下文 |
| 频繁进入降级模式 | 代码执行持续失败 | 检查Python环境，验证代码正确性 |

**相关文档**：
- [Python 执行引擎](15-python-zhi-xing-yin-qing)：深入了解Python执行引擎的详细实现
- [SQL分析阶段：计划生成、SQL生成与执行](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing)：了解SQL分析阶段的工作原理
- [报告生成阶段：报告合成与输出](11-bao-gao-sheng-cheng-jie-duan-bao-gao-he-cheng-yu-shu-chu)：了解分析结果如何转化为最终报告
- [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)：查看完整的配置参数说明