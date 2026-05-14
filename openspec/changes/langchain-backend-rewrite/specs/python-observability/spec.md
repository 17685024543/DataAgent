## ADDED Requirements

### Requirement: Langfuse 追踪集成
系统 SHALL 通过 OpenTelemetry 与 Langfuse 集成，实现 LLM 调用追踪、span 管理和成本跟踪。

#### Scenario: 追踪创建
- **WHEN** 图执行开始
- **THEN** 创建 Langfuse trace，包含 agent_id、thread_id、nl2sql_only、human_feedback 属性

#### Scenario: LLM 调用 Span
- **WHEN** 任何节点发起 LLM 调用
- **THEN** 创建 span，记录 input.value、output.value、prompt_tokens、completion_tokens、total_tokens

#### Scenario: 错误追踪
- **WHEN** 图执行过程中发生错误
- **THEN** 在 span 上记录 error.type 和 error.message 属性

### Requirement: 按线程 token 累积
系统 SHALL 按线程累积 token 使用量，在完成时刷新到 Langfuse span。

#### Scenario: Token 计数
- **WHEN** 收到 LLM 响应
- **THEN** 按 thread_id 累积 prompt_tokens 和 completion_tokens

#### Scenario: Token 刷新
- **WHEN** 线程的图执行完成
- **THEN** 累积的 token 刷新到 Langfuse span

### Requirement: 可配置可观测性
系统 SHALL 支持通过配置启用/禁用 Langfuse 集成。

#### Scenario: 禁用 Langfuse
- **WHEN** 配置 `langfuse.enabled=false`
- **THEN** 不添加追踪开销

### Requirement: W3C Trace Context 跨服务追踪
系统 SHALL 通过 W3C Trace Context（`traceparent` HTTP header）接收 Java 端传递的 trace ID，创建关联的 child span。

#### Scenario: 接收 traceparent header
- **WHEN** Python 服务收到包含 `traceparent: 00-{traceId}-{spanId}-01` header 的请求
- **THEN** OpenTelemetry propagator 提取 trace context，创建 child span 关联到同一 trace

#### Scenario: 跨服务 span 关联
- **WHEN** Java 端创建 span 并通过 traceparent header 传递
- **THEN** Python 端的 span 成为 Java span 的 child，Langfuse 收到两端的 spans 实现端到端追踪

#### Scenario: 无 traceparent header
- **WHEN** 请求不包含 traceparent header
- **THEN** Python 端创建新的 root trace，不关联 Java 端

### Requirement: OTLP HTTP Exporter
系统 SHALL 使用 OTLP HTTP exporter 将 spans 上报到 Langfuse。

#### Scenario: Span 上报
- **WHEN** span 完成
- **THEN** 通过 OTLP HTTP exporter 上报到配置的 Langfuse endpoint

#### Scenario: 批处理
- **WHEN** 多个 span 在短时间内完成
- **THEN** 使用 BatchSpanProcessor 批量上报，减少 HTTP 请求次数
