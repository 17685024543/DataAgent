DataAgent 提供基于 **OpenTelemetry + Langfuse** 的全链路可观测性方案，用于追踪 LLM 调用、Token 用量与工作流执行状态。本文档将指导您完成从配置启用到生产部署的全流程。

## 可观测性架构概览

DataAgent 的可观测性系统由三个核心层次构成：**应用埋点层**（LangfuseService + AOP 切面）、**遥测传输层**（OpenTelemetry SDK + OTLP HTTP Exporter）和**可视化平台层**（Langfuse）。每个 Graph 流式请求会生成一个完整的 Trace Span，Span 内自动聚合所有工作流节点的 LLM 调用结果与 Token 消耗。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 45}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
    subgraph DataAgent[DataAgent 后端]
        GraphSvc[GraphServiceImpl]
        LangfuseSvc[LangfuseService]
        FluxUtil[FluxUtil]
        OTelCfg[OpenTelemetryConfig]
        AOP[NodeEntryLoggingAspect]
    end

    subgraph OTel[OpenTelemetry SDK]
        Tracer[Tracer]
        SpanProcessor[BatchSpanProcessor]
        SpanExporter[OtlpHttpSpanExporter]
    end

    subgraph LangfusePlatform[Langfuse Platform]
        TracesUI[Traces 可视化]
        TokenStats[Token 统计]
        CostAnalysis[成本分析]
    end

    GraphSvc -->|"① startLLMSpan()"| LangfuseSvc
    GraphSvc -->|"② endSpanSuccess/Error()"| LangfuseSvc
    FluxUtil -->|"③ accumulateTokens()"| LangfuseSvc
    AOP -->|"节点入口日志"| GraphSvc
    LangfuseSvc -->|"创建/结束 Span"| Tracer
    Tracer --> SpanProcessor
    SpanProcessor -->|"OTLP HTTP"| SpanExporter
    SpanExporter -->|"Basic Auth"| LangfusePlatform
```

**关键设计决策**：项目选择通过 OpenTelemetry 的 OTLP HTTP 协议将 Trace 数据导出至 Langfuse，而非直接集成 Langfuse SDK。这一设计使得可观测性后端可替换——只需修改 Exporter 配置即可切换至 Jaeger、Zipkin 等其他兼容 OpenTelemetry 的平台。Langfuse 同时作为 OTLP 接收端和可视化前端，提供 LLM 专用的成本分析与 Prompt 调试能力。

Sources: [OpenTelemetryConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenTelemetryConfig.java#L37-L108), [LangfuseService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/langfuse/LangfuseService.java#L1-L198)

## 快速启用 Langfuse

DataAgent 默认关闭可观测性功能（`enabled: false`），启用需要三个步骤：

**第一步：部署 Langfuse 实例**

Langfuse 是一个开源的 LLM 可观测性平台。您可以使用 Docker 快速部署自托管版本，也可以直接使用 [Langfuse Cloud](https://langfuse.com/) 托管服务。部署完成后，记录以下三个关键信息：
- **Host**：Langfuse 实例地址（例如 `https://cloud.langfuse.com`）
- **Public Key**：在 Langfuse 项目设置中获取
- **Secret Key**：在 Langfuse 项目设置中获取

**第二步：配置环境变量**

推荐通过环境变量注入敏感配置，避免将密钥硬编码在配置文件中：

```bash
# Linux / macOS
export LANGFUSE_ENABLED=true
export LANGFUSE_HOST=https://cloud.langfuse.com
export LANGFUSE_PUBLIC_KEY=pk-lf-...
export LANGFUSE_SECRET_KEY=sk-lf-...

# Windows PowerShell
$env:LANGFUSE_ENABLED="true"
$env:LANGFUSE_HOST="https://cloud.langfuse.com"
$env:LANGFUSE_PUBLIC_KEY="pk-lf-..."
$env:LANGFUSE_SECRET_KEY="sk-lf-..."
```

**第三步：验证连接**

启动 DataAgent 后端服务，观察启动日志中是否出现以下信息：

```
INFO  OpenTelemetryConfig - OpenTelemetry initialized with Langfuse OTLP HTTP exporter
```

随后在 Langfuse 控制台的 **Traces** 页面查看是否有新的 Trace 数据流入。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L65-L69), [OpenTelemetryConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenTelemetryConfig.java#L60-L90)

## 配置参数参考

所有可观测性配置项均位于 `spring.ai.alibaba.data-agent.langfuse` 命名空间下，支持环境变量覆盖：

| 配置项 | 环境变量 | 类型 | 默认值 | 说明 |
|--------|----------|------|--------|------|
| `enabled` | `LANGFUSE_ENABLED` | `boolean` | `false` | 是否启用可观测性追踪。关闭后所有 Span 操作变为 noop，零性能开销 |
| `host` | `LANGFUSE_HOST` | `String` | `""` | Langfuse 实例地址，不含尾部斜杠。OTLP 端点会自动拼接为 `{host}/api/public/otel/v1/traces` |
| `public-key` | `LANGFUSE_PUBLIC_KEY` | `String` | `""` | Langfuse 项目公钥，用于 Basic Auth 认证 |
| `secret-key` | `LANGFUSE_SECRET_KEY` | `String` | `""` | Langfuse 项目密钥，与公钥拼接后 Base64 编码作为 Authorization 头 |

> **安全提示**：`public-key` 和 `secret-key` 属于敏感凭据，生产环境务必通过环境变量或外部密钥管理服务注入，**切勿提交到版本控制系统**。

Sources: [OpenTelemetryConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenTelemetryConfig.java#L47-L58), [application.yml](data-agent-management/src/main/resources/application.yml#L65-L69)

## 追踪数据详解

### Span 生命周期与属性

每个 Graph 流式请求产生一个顶层 Span，其生命周期与流式处理完全同步：

```mermaid
%%{init: {"theme": "base", "sequence": {"mirrorActors": false}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
sequenceDiagram
    participant Client as 客户端
    participant GraphSvc as GraphServiceImpl
    participant Langfuse as LangfuseService
    participant OTel as OpenTelemetry
    participant LF as Langfuse Platform

    Client->>GraphSvc: SSE 流式请求
    GraphSvc->>Langfuse: startLLMSpan("graph-stream", request)
    Langfuse->>OTel: 创建 Span（SpanKind.CLIENT）
    OTel-->>Langfuse: Span 实例
    Langfuse-->>GraphSvc: Span 实例

    Note over GraphSvc: 工作流节点执行中...
    Note over GraphSvc: FluxUtil 累积 Token

    alt 成功完成
        GraphSvc->>Langfuse: endSpanSuccess(span, threadId, output)
        Langfuse->>OTel: 设置 Status.OK + Token 属性
        OTel->>LF: 批量导出 Span
    else 发生错误
        GraphSvc->>Langfuse: endSpanError(span, threadId, error)
        Langfuse->>OTel: 设置 Status.ERROR + 异常记录
        OTel->>LF: 批量导出 Span
    else 客户端断开
        GraphSvc->>Langfuse: endSpanSuccess(span, threadId, partialOutput)
        Langfuse->>OTel: 设置 Status.OK + 部分输出
        OTel->>LF: 批量导出 Span
    end
```

### Span 属性清单

LangfuseService 在 Span 上记录以下结构化属性，这些属性会出现在 Langfuse 控制台的 Trace 详情中：

| 属性键 | 类型 | 说明 | 设置时机 |
|--------|------|------|----------|
| `input.value` | `String` | 请求的 JSON 序列化内容，包含 query、agentId、threadId、nl2sqlOnly、humanFeedback | Span 创建时 |
| `output.value` | `String` | 流式输出的完整文本内容 | Span 结束时 |
| `data_agent.agent_id` | `String` | 智能体 ID | Span 创建时 |
| `data_agent.thread_id` | `String` | 会话线程 ID | Span 创建时 |
| `data_agent.nl2sql_only` | `boolean` | 是否为纯 NL2SQL 模式 | Span 创建时 |
| `data_agent.human_feedback` | `boolean` | 是否启用了人类反馈审核 | Span 创建时 |
| `gen_ai.usage.prompt_tokens` | `long` | 本次请求累计消耗的 Prompt Token 数 | Span 结束时 |
| `gen_ai.usage.completion_tokens` | `long` | 本次请求累计消耗的 Completion Token 数 | Span 结束时 |
| `gen_ai.usage.total_tokens` | `long` | Token 总消耗（prompt + completion） | Span 结束时 |
| `error.type` | `String` | 异常类名（仅错误时记录） | 错误发生时 |
| `error.message` | `String` | 异常消息（仅错误时记录） | 错误发生时 |

Sources: [LangfuseService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/langfuse/LangfuseService.java#L55-L75), [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L130-L140)

## Token 用量追踪机制

DataAgent 实现了一套 **线程级 Token 累积器**，用于在流式处理过程中精确统计每个请求的 LLM Token 消耗。

### 工作原理

由于单次 Graph 执行可能涉及多个工作流节点的多次 LLM 调用（意图识别、SQL 生成、报告生成等），Token 统计需要跨节点累积。系统使用 `ConcurrentHashMap<String, long[]>` 按 `threadId` 隔离统计：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A["GraphServiceImpl.handleNewProcess()"] -->|"初始化 TOKEN_ACCUMULATOR[threadId] = [0, 0]"| B["Token 累积器"]
    
    C["IntentRecognitionNode"] -->|"FluxUtil.extractAndAccumulateTokens()"| B
    D["SqlGenerateNode"] -->|"FluxUtil.extractAndAccumulateTokens()"| B
    E["ReportGeneratorNode"] -->|"FluxUtil.extractAndAccumulateTokens()"| B
    
    B -->|"Span 结束时读取并清零"| F["applyAccumulatedTokens()"]
    F -->|"写入 Span 属性"| G["OpenTelemetry → Langfuse"]
```

**数据流路径**：每次 LLM 调用返回 `ChatResponse` 时，`FluxUtil.extractAndAccumulateTokens()` 从 `response.getMetadata().getUsage()` 提取 `promptTokens` 和 `completionTokens`，通过 `LangfuseService.accumulateTokens()` 静态方法累加到对应 `threadId` 的计数器中。Span 结束时，`applyAccumulatedTokens()` 一次性读取并清除累积值，写入 Span 属性。

> **线程安全说明**：Token 累积器的读写操作使用 `synchronized` 保护，确保在高并发场景下统计数据的准确性。`ConcurrentHashMap.remove()` 操作保证每个 `threadId` 的累积值只被读取一次。

Sources: [FluxUtil.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/util/FluxUtil.java#L140-L165), [LangfuseService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/langfuse/LangfuseService.java#L80-L95)

## 日志配置

除分布式追踪外，DataAgent 还通过 SLF4J + Logback 提供本地日志能力。日志配置位于 `application.yml` 的 `logging` 节点：

```yaml
logging:
  level:
    com.alibaba.cloud.ai.dataagent.service: debug    # 服务层日志
    com.alibaba.cloud.ai.dataagent.workflow.node: debug  # 工作流节点日志
    com.alibaba.cloud.ai.dataagent.mapper: debug     # MyBatis Mapper 日志
    org.springframework.jdbc: debug                   # JDBC 操作日志
```

此外，`NodeEntryLoggingAspect` AOP 切面自动记录所有工作流节点的入口日志。当任何节点的 `apply(OverAllState)` 方法被调用时，切面会输出 `Entering {NodeName} node` 日志，并在 DEBUG 级别打印完整的 State 内容。

| 日志源 | 包路径 | 说明 |
|--------|--------|------|
| 服务层 | `c.a.c.a.dataagent.service` | GraphService、LangfuseService、LlmService 等核心服务 |
| 工作流节点 | `c.a.c.a.dataagent.workflow.node` | IntentRecognitionNode、SqlGenerateNode 等 16 个工作流节点 |
| 数据访问层 | `c.a.c.a.dataagent.mapper` | MyBatis Mapper 接口的 SQL 执行日志 |
| JDBC 层 | `org.springframework.jdbc` | 数据库连接、PreparedStatement 等底层操作 |
| 节点入口 | `NodeEntryLoggingAspect` | 所有工作流节点的 AOP 入口日志 |

> **生产环境建议**：将日志级别调整为 `info` 或 `warn`，避免 DEBUG 级别的大量输出影响性能。追踪需求应优先使用 Langfuse，日志仅作为辅助排查手段。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L74-L82), [NodeEntryLoggingAspect.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/aop/NodeEntryLoggingAspect.java#L1-L57)

## OpenTelemetry 技术细节

### 依赖组件

DataAgent 通过 Maven 引入以下 OpenTelemetry 组件：

| 组件 | GAV 坐标 | 版本 | 职责 |
|------|----------|------|------|
| API | `io.opentelemetry:opentelemetry-api` | 1.32.0 | Tracer、Span、Attribute 等核心 API |
| SDK | `io.opentelemetry:opentelemetry-sdk` | 1.32.0 | SdkTracerProvider、Resource 等运行时实现 |
| OTLP Exporter | `io.opentelemetry:opentelemetry-exporter-otlp` | 1.32.0 | OTLP HTTP Span 导出器 |
| Autoconfigure | `io.opentelemetry:opentelemetry-sdk-extension-autoconfigure` | 1.32.0 | SDK 自动配置扩展 |

版本由根 `pom.xml` 的 `<opentelemetry.version>` 属性统一管理，通过 `opentelemetry-bom` BOM 导入。

Sources: [pom.xml](pom.xml#L63-L64), [data-agent-management/pom.xml](data-agent-management/pom.xml#L207-L220)

### Exporter 配置细节

`OpenTelemetryConfig` 配置类的 `openTelemetry()` Bean 完成以下初始化：

1. **认证编码**：将 `publicKey:secretKey` 拼接后进行 Base64 编码，作为 HTTP Basic Auth 凭据
2. **OTLP 端点**：指向 `{host}/api/public/otel/v1/traces`（Langfuse 的 OTLP 接收路径）
3. **超时设置**：Exporter 请求超时 10 秒
4. **批量处理**：`BatchSpanProcessor` 配置 1 秒调度延迟、最大 100 条批次大小
5. **服务标识**：Resource 属性 `service.name` 固定为 `data-agent`

当 `enabled=false` 时，`openTelemetry()` 返回 `OpenTelemetry.noop()` 实例，所有 Tracer 和 Span 操作变为无操作，实现**零开销禁用**。

Sources: [OpenTelemetryConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenTelemetryConfig.java#L60-L95)

## Docker 部署中的可观测性

在使用 Docker Compose 部署时，需通过环境变量将 Langfuse 配置注入后端容器。修改 `docker-file/docker-compose.yml` 中 `backend` 服务的 `environment` 配置：

```yaml
backend:
  # ... 其他配置 ...
  environment:
    - DATA_AGENT_DATASOURCE_URL=jdbc:mysql://mysql:3306/nl2sql_db?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true
    - DATA_AGENT_DATASOURCE_USERNAME=root
    - DATA_AGENT_DATASOURCE_PASSWORD=root
    - DATA_AGENT_DATASOURCE_SQL_INIT=always
    - AI_DASHSCOPE_API_KEY=${AI_DASHSCOPE_API_KEY}
    # Langfuse 可观测性配置
    - LANGFUSE_ENABLED=true
    - LANGFUSE_HOST=${LANGFUSE_HOST}
    - LANGFUSE_PUBLIC_KEY=${LANGFUSE_PUBLIC_KEY}
    - LANGFUSE_SECRET_KEY=${LANGFUSE_SECRET_KEY}
```

或者，如果使用自定义 `application.yml` 外部配置文件挂载（通过 Dockerfile 中的 `--spring.config.location`），可以直接在挂载的配置文件中设置：

```yaml
spring:
  ai:
    alibaba:
      data-agent:
        langfuse:
          enabled: true
          host: https://cloud.langfuse.com
          public-key: pk-lf-...
          secret-key: sk-lf-...
```

> **网络连通性**：确保 Docker 容器能够访问 Langfuse 实例地址。如果 Langfuse 部署在同一 Docker 网络中，使用容器名称作为 host；如果使用 Langfuse Cloud，确保容器有外网访问权限。

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L30-L47), [Dockerfile-backend](docker-file/Dockerfile-backend#L60-L68)

## 常见问题排查

| 问题现象 | 可能原因 | 排查步骤 |
|----------|----------|----------|
| 启动日志未出现 "OpenTelemetry initialized" | `LANGFUSE_ENABLED` 未设置或为 `false` | 检查环境变量是否正确设置，确认 `application.yml` 中 `langfuse.enabled` 值 |
| Langfuse 控制台无 Trace 数据 | 网络不通或认证失败 | 使用 `curl -v {host}/api/public/otel/v1/traces` 测试连通性；检查公钥/密钥是否正确 |
| Trace 数据中 Token 用量为 0 | LLM 响应未返回 Usage 信息 | 确认 LLM 提供商是否在 `ChatResponse.metadata.usage` 中返回 Token 统计 |
| Span 状态始终为 ERROR | 工作流节点执行异常 | 在 Langfuse 控制台查看 `error.type` 和 `error.message` 属性定位具体异常 |
| 高并发下 Token 统计不准确 | 同步锁竞争 | 这是已知的设计权衡，当前使用 `synchronized` 保证正确性，极端并发下可能有性能影响 |

## 下一步

完成可观测性配置后，建议继续阅读以下文档：

- **[开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)**：了解完整的配置项清单与高级调优参数
- **[Docker 部署指南](25-docker-bu-shu-zhi-nan)**：生产环境的容器化部署最佳实践
- **[多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)**：理解 LLM 调用链路，有助于在 Langfuse 中分析模型性能
- **[状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)**：深入理解工作流节点执行顺序，便于在 Trace 中定位问题节点