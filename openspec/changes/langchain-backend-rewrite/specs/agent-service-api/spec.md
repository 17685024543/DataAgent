## ADDED Requirements

### Requirement: SSE 流式端点
系统 SHALL 暴露 `POST /agent/stream`，返回 `GraphNodeResponse` 事件的 SSE 流，与现有 Java SSE 格式完全匹配。

#### Scenario: 成功的流式分析
- **WHEN** 客户端发送 `POST /agent/stream`，body 为 `{"agent_id":"1","query":"show sales data","thread_id":"abc"}`
- **THEN** 服务器返回 SSE 流，事件使用 **camelCase** 字段名：`agentId`、`threadId`、`nodeName`、`textType`、`text`、`error`、`complete`

#### Scenario: camelCase SSE 响应字段
- **WHEN** Python 服务将 `GraphNodeResponse` 序列化为 JSON
- **THEN** 字段名 MUST 使用 camelCase（非 snake_case）以匹配前端期望：`agentId`、`threadId`、`nodeName`、`textType`、`text`、`error`、`complete`

#### Scenario: nodeName 命名约定
- **WHEN** 节点发出 SSE 事件
- **THEN** `nodeName` 使用 Java 类简单名格式：`IntentRecognitionNode`、`EvidenceRecallNode`、`QueryEnhanceNode`、`SchemaRecallNode`、`TableRelationNode`、`FeasibilityAssessmentNode`、`PlannerNode`、`PlanExecutorNode`、`SqlGenerateNode`、`SqlExecuteNode`、`SemanticConsistencyNode`、`PythonGenerateNode`、`PythonExecuteNode`、`PythonAnalyzeNode`、`ReportGeneratorNode`、`HumanFeedbackNode`

#### Scenario: 完成事件
- **WHEN** 图执行成功完成
- **THEN** 服务器发送 `event: complete`，data 为 `{"complete":true}`

#### Scenario: 错误事件
- **WHEN** 图执行遇到错误
- **THEN** 服务器发送 `event: error`，data 为 `{"error":true,"text":"error message"}`

### Requirement: 请求字段映射（Java GET → Python POST）
Python 服务接受 POST JSON body。Java 后端将 GET query string 参数转换为 POST JSON body，camelCase→snake_case 字段名转换。

#### Scenario: 字段映射表
- **WHEN** Java 后端收到 GET `/api/stream/search?agentId=1&query=show+sales&threadId=abc&humanFeedback=false&nl2sqlOnly=false`
- **THEN** 转换为 POST `/agent/stream`，JSON body 为：

| 前端 (GET query) | Java 内部 | Python 请求 (POST JSON) |
|-----------------|-----------|----------------------|
| `agentId` | `agentId` | `agent_id` |
| `threadId` | `threadId` | `thread_id` |
| `query` | `query` | `query` |
| `humanFeedback` | `humanFeedback` | `human_feedback` |
| `humanFeedbackContent` | `humanFeedbackContent` | `human_feedback_content` |
| `rejectedPlan` | `rejectedPlan` | `rejected_plan` |
| `nl2sqlOnly` | `nl2sqlOnly` | `nl2sql_only` |

#### Scenario: threadId 自动生成
- **WHEN** 前端未提供 `threadId`
- **THEN** Java 后端生成 UUID（`UUID.randomUUID().toString()`）并传递给 Python 服务

### Requirement: 同步 NL2SQL 端点
系统 SHALL 暴露 `POST /agent/nl2sql`，返回包含生成 SQL 的 JSON 响应。

#### Scenario: NL2SQL 成功
- **WHEN** 客户端发送 `POST /agent/nl2sql`，body 为 `{"agent_id":"1","query":"show sales"}`
- **THEN** 服务器返回 `{"sql":"SELECT ...","success":true}`

### Requirement: 通过 SSE 恢复人工反馈
系统 SHALL 支持通过相同的 `/agent/stream` 端点，填充 `human_feedback_content` 来恢复暂停的图。

#### Scenario: 恢复暂停的图
- **WHEN** 客户端发送 `POST /agent/stream`，使用相同的 `thread_id` 且 `human_feedback_content` 非空
- **THEN** 服务器从中断点恢复图执行并流式输出剩余事件

### Requirement: 健康检查端点
系统 SHALL 暴露 `GET /health` 返回服务状态。

#### Scenario: 健康服务
- **WHEN** 客户端发送 `GET /health`
- **THEN** 服务器返回 `{"status":"ok"}`

### Requirement: 请求校验
系统 SHALL 校验所有传入请求，对无效输入返回 400。

#### Scenario: 缺少必填字段
- **WHEN** 客户端发送 `POST /agent/stream` 但缺少 `agent_id` 或 `query`
- **THEN** 服务器返回 HTTP 400 及错误信息

### Requirement: TextType marker 状态机
系统 SHALL 实现状态机，通过流式输出中的 start/end marker 检测内容类型转换，剥离 marker 并设置 text_type 字段。

#### Scenario: 完整 TextType 枚举
- **WHEN** Python 服务定义 TextType 枚举
- **THEN** 枚举 MUST 恰好包含 6 个值，匹配 Java `TextType.java`：

| TextType | Start Marker | End Marker |
|----------|-------------|------------|
| JSON | `$$json` | `$$` |
| PYTHON | `$$python` | `$$` |
| SQL | `$$sql` | `$$` |
| MARK_DOWN | `$$markdown-report` | `$$/markdown-report` |
| RESULT_SET | `$$result_set` | `$$` |
| TEXT | (none) | (none) |

#### Scenario: SQL 类型检测
- **WHEN** 流式输出包含 `$$sql` start marker
- **THEN** text_type 设置为 "SQL"，marker 从输出中剥离

#### Scenario: Python 类型检测
- **WHEN** 流式输出包含 `$$python` start marker
- **THEN** text_type 设置为 "PYTHON"，marker 被剥离

#### Scenario: JSON 类型检测
- **WHEN** 流式输出包含 `$$json` start marker
- **THEN** text_type 设置为 "JSON"，marker 被剥离

#### Scenario: 报告类型检测
- **WHEN** 流式输出包含 `$$markdown-report` start marker
- **THEN** text_type 设置为 "MARK_DOWN"，start/end marker 都被剥离

#### Scenario: ResultSet 类型检测
- **WHEN** 流式输出包含 `$$result_set` start marker
- **THEN** text_type 设置为 "RESULT_SET"，marker 被剥离

#### Scenario: 类型转换
- **WHEN** 在已处于某种类型状态时检测到新的 start marker
- **THEN** 结束前一类型，开始新类型

#### Scenario: marker 跨 chunk 缓冲
- **WHEN** marker（如 `$$sql`）被分割到两个 chunk 中（`$$` + `$sql`）
- **THEN** 缓冲区检测到完整 marker 并剥离，不向前端发送原始 marker 文本

### Requirement: SSE 客户端断连处理
系统 SHALL 检测 SSE 客户端断连并取消正在执行的图，避免浪费 LLM token。

#### Scenario: LLM 调用期间断连
- **WHEN** 客户端在节点发起 LLM 调用时断连
- **THEN** LLM 调用被取消，图执行停止

### Requirement: 配置校验
系统 SHALL 在启动时校验所有配置值，拒绝无效值（负重试次数、极端阈值等）。

#### Scenario: 无效配置
- **WHEN** `max_sql_retry_count` 设置为 -1
- **THEN** 服务启动失败并给出清晰的错误信息

### Requirement: 会话标题生成端点
系统 SHALL 暴露 `POST /agent/generate-title`，使用 LLM 从用户消息生成会话标题。

#### Scenario: 标题生成成功
- **WHEN** 客户端发送 `POST /agent/generate-title`，body 为 `{"message":"show me the sales data for last quarter"}`
- **THEN** 服务器返回 `{"title":"Q4 Sales Data Analysis"}`

#### Scenario: 标题生成超时
- **WHEN** LLM 调用超过 15 秒
- **THEN** 返回用户消息前 20 字符作为 fallback 标题

#### Scenario: 并发控制
- **WHEN** 多个标题生成请求同时到达
- **THEN** 通过并发限制（信号量）控制同时进行的 LLM 调用数量

### Requirement: 并发 feedback 互斥
系统 SHALL 使用互斥锁防止同一 thread_id 的重复图执行。

#### Scenario: 重复 feedback 防护
- **WHEN** 两个 feedback 请求同时到达相同的 thread_id
- **THEN** 只处理一个；第二个返回错误或等待
