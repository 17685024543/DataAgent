## MODIFIED Requirements

### Requirement: GraphController SSE 代理
`GraphController` SHALL 将 SSE 请求代理到 Python Agent 服务，而非调用本地 StateGraph。代理 MUST 将 GET query string 参数转换为 POST JSON body，camelCase→snake_case 字段名转换。

#### Scenario: 代理流式请求
- **WHEN** 前端发送 `GET /api/stream/search?agentId=1&query=show+sales`
- **THEN** Java 后端转换为 `POST /agent/stream`，JSON body 为 `{"agent_id":"1","query":"show sales"}`，透明代理 SSE 响应

#### Scenario: 代理人工反馈恢复
- **WHEN** 前端发送 `GET /api/stream/search` 且 `humanFeedbackContent` 有值
- **THEN** Java 后端转发到 Python `POST /agent/stream`，JSON body 中包含 `human_feedback_content`，代理 SSE 响应

#### Scenario: 字段名映射
- **WHEN** Java 后端构建 Python 请求 body
- **THEN** 字段名转换：`agentId`→`agent_id`、`threadId`→`thread_id`、`humanFeedback`→`human_feedback`、`humanFeedbackContent`→`human_feedback_content`、`rejectedPlan`→`rejected_plan`、`nl2sqlOnly`→`nl2sql_only`

#### Scenario: threadId 自动生成
- **WHEN** 前端未提供 `threadId` 参数
- **THEN** Java 后端生成 `UUID.randomUUID().toString()` 并作为 `thread_id` 包含在 Python 请求中

#### Scenario: W3C Trace Context 传播
- **WHEN** Java 后端转发请求到 Python 服务
- **THEN** 包含 `traceparent` HTTP header（W3C Trace Context 格式），使 Python 端 span 关联到 Java 端 trace

### Requirement: GraphServiceImpl 重构为 HTTP 客户端
`GraphServiceImpl` SHALL 重构为通过 HTTP 调用 Python Agent 服务，而非调用本地 StateGraph。

#### Scenario: 通过 Python 服务新建流程
- **WHEN** `graphStreamProcess()` 收到新查询请求
- **THEN** 通过 `WebClient` 调用 Python `POST /agent/stream` 并返回 SSE flux

#### Scenario: 通过 Python 服务 NL2SQL
- **WHEN** 调用 `nl2sql()`（如来自 MCP 工具）
- **THEN** 调用 Python `POST /agent/nl2sql` 并返回 SQL 字符串

### Requirement: Agent 服务 URL 配置
Java 后端 SHALL 支持通过 `agent-service.url` 属性配置 Python Agent 服务 URL。

#### Scenario: 可配置服务 URL
- **WHEN** 配置 `agent-service.url=http://localhost:8000`
- **THEN** 所有 agent 服务调用指向该 URL

### Requirement: 移除已迁移的包
Java 后端 SHALL 移除以下已迁移到 Python 的包：`workflow/`（节点 + dispatcher）、`service/llm/`、`service/nl2sql/`、`service/vectorstore/`、`service/hybrid/`、`service/code/`、`service/langfuse/`、`splitter/`、`connector/`（33 个文件）、`service/schema/`（SchemaServiceImpl + TableMetadataService）、`service/knowledge/TextSplitterFactory`、`aop/NodeEntryLoggingAspect.java`、`prompt/PromptConstant.java` + `PromptHelper.java` + `PromptLoader.java`、`strategy/EnhancedTokenCountBatchingStrategy.java`。

#### Scenario: 干净移除
- **WHEN** 移除后 Java 后端编译
- **THEN** 无来自已移除包的编译错误；所有保留的服务正常编译

#### Scenario: 无断裂引用
- **WHEN** 保留的 Java 代码引用已移除的类
- **THEN** 所有引用更新为使用新的 Python 服务客户端或被移除

#### Scenario: 保留的包不受影响
- **WHEN** 移除上述包后
- **THEN** `DatasourceTypeHandler` 及其注册表（不依赖 connector/）、`dto/prompt/` DTO 类、`service/prompt/UserPromptService` 均正常编译

### Requirement: AgentServiceImpl 重构
`AgentServiceImpl` SHALL 移除对 `AgentVectorStoreService` 的依赖。agent 删除时的向量清理改为调用 Python 服务或由 Python 定时任务处理。

#### Scenario: agent 删除时不直接操作向量
- **WHEN** 删除一个 agent
- **THEN** Java 端不直接调用向量存储 API，而是通过 Python `/knowledge/delete-vector` 按 agent_id 清理或依赖 Python 定时清理任务

### Requirement: AgentKnowledgeResourceManager 重构
`AgentKnowledgeResourceManager` SHALL 移除对 `AgentVectorStoreService` 和 `TextSplitter` 的依赖。向量删除操作改为调用 Python `/knowledge/delete-vector`。

#### Scenario: 知识资源清理通过 Python
- **WHEN** 需要删除知识文档的向量数据
- **THEN** 调用 Python `POST /knowledge/delete-vector` 而非直接操作向量存储

### Requirement: AgentKnowledgeResourceCleanerTask 改造
`AgentKnowledgeResourceCleanerTask` 定时任务 SHALL 将向量清理改为调用 Python `/knowledge/delete-vector`。文件清理保留 Java 端 `FileStorageService` 逻辑。

#### Scenario: 定时清理软删除的知识资源
- **WHEN** 定时任务触发（每小时）
- **THEN** 扫描软删除的知识记录，向量清理调用 Python API，文件清理使用 Java FileStorageService

### Requirement: SessionTitleService 改造
`SessionTitleService` SHALL 改为调用 Python Agent 服务的标题生成接口，解除对被移除的 LlmService 的依赖。

#### Scenario: 标题生成通过 Python 服务
- **WHEN** Java 端需要生成会话标题
- **THEN** 调用 Python `POST /agent/generate-title` 并使用返回的标题
