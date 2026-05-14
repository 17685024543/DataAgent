## Why

当前 `data-agent-management` 后端的 Agent 工作流基于 Spring AI Alibaba Graph 构建，存在以下具体限制：

1. **编排能力不足**: Spring AI Alibaba Graph 的 StateGraph 不支持 Send API（并行扇出），evidence_recall 和 schema_recall 等无依赖节点无法并行执行，制约了工作流效率
2. **LLM 适配困难**: Spring AI 的 ChatClient 抽象层屏蔽了底层 API 细节（如 completionsPath 自定义），国产模型和非标准 OpenAI 兼容 API 的适配需要绕过抽象层
3. **Checkpoint 机制不成熟**: LangGraph 生态有 MemorySaver / PostgresSaver 开箱即用的 checkpoint 持久化，Spring AI Alibaba Graph 的 checkpoint 机制尚不完善，影响 human-in-the-loop 和多轮对话的可靠性
4. **生态丰富度差距**: LangChain 社区有 200+ 预构建 tool/integration，Python AI 生态（numpy/pandas/scikit-learn）对数据分析场景天然契合，Java 生态相对匮乏

我们希望将核心 Agent 能力迁移到 Python + LangChain + LangGraph 生态，获得更强大的 AI/Agent 编排能力和更活跃的社区支持。但后端基础设施（REST API、数据库、文件存储、用户管理等）仍保留 Java 生态的成熟优势。

## What Changes

### 新增 `data-agent-backend/` — Python Agent 服务
- 使用 FastAPI + LangChain + LangGraph 构建独立的 Agent 服务
- 用 LangGraph `StateGraph` 替代 Spring AI Alibaba `StateGraph`，实现完全相同的 16 节点工作流
- 提供 HTTP + SSE API 供 Java 后端调用（gRPC 方案已排除，因 SSE 与前端现有协议一致，无需前端改动）
- 包含：LLM 调用、向量检索、Python 代码执行、多数据库连接器、MCP Server、Langfuse 可观测性

### 保留 `data-agent-management/` — Java 后端（精简）
- 保留所有 REST API 端点（与前端完全兼容）
- 保留数据库 CRUD（MyBatis + MySQL）
- 保留文件存储、用户管理、会话管理
- **移除** 以下 Agent 核心逻辑：
  - `workflow/` 包 — 16 个工作流节点 + 11 个 dispatcher
  - `service/llm/` 包 — LlmService, StreamLlmService, BlockLlmService, LlmServiceFactory
  - `service/vectorstore/` 包 — AgentVectorStoreService, DynamicFilterService, SimpleVectorStoreInitialization
  - `service/hybrid/` 包 — HybridRetrievalStrategy, FusionStrategy
  - `service/code/` 包 — CodePoolExecutorService 及三种实现
  - `service/langfuse/` 包 — LangfuseService, OpenTelemetryConfig
  - `service/nl2sql/` 包 — Nl2SqlServiceImpl（generateSql, performSemanticConsistency, performFineSelection, sqlTrim）
  - `splitter/` 包 — 5 种文本分割器（Token, Recursive, Sentence, Semantic, Paragraph）
  - `connector/` 包 — 7 种数据库 accessor + connection pool + DDL
  - `service/schema/` 包 — SchemaServiceImpl, TableMetadataService（整体依赖 connector/，无纯 CRUD 方法）
  - `aop/NodeEntryLoggingAspect.java` — 节点入口日志切面
  - `prompt/PromptConstant.java`, `PromptHelper.java`, `PromptLoader.java` — Prompt 常量和工具类
  - `strategy/EnhancedTokenCountBatchingStrategy.java` — 增强批处理策略
- GraphController 改为转发请求到 Python Agent 服务
- **改造**（依赖被移除类的保留服务）:
  - `DatasourceService` 的数据库操作（testConnection, getDatasourceTables, getTableColumns）改为调用 Python
  - `AgentDatasourceServiceImpl` 的 schema 初始化改为调用 Python
  - `AgentStartupInitialization` 改为调用 Python 或移除（由 Python 服务启动时自行初始化）
  - `AgentServiceImpl` — 移除对 `AgentVectorStoreService` 的依赖
  - `AgentKnowledgeResourceManager` — 向量删除改为调用 Python
  - `AgentKnowledgeResourceCleanerTask` — 向量清理改为调用 Python
  - `TextSplitterFactory` — 移除（已迁移到 Python）
  - `AgentKnowledgeService` / `BusinessKnowledgeService` — embedding 流水线改为调用 Python
  - `SessionTitleService` — 标题生成改为调用 Python
  - `McpServerService` — nl2sql 工具改为调用 Python
- **保留**（无被移除类依赖）: `DatasourceTypeHandler` 及注册表、`dto/prompt/` DTO 类、`service/prompt/UserPromptService`、所有 Controller、所有 Entity/Mapper

## Capabilities

### New Capabilities
- `langgraph-agent-service`: 基于 LangGraph 的独立 Python Agent 服务，包含 16 节点工作流（意图识别、证据召回、查询增强、Schema 召回、表关系、可行性评估、计划器、SQL 生成/执行/校验、Python 生成/执行/分析、报告生成、人工反馈、计划执行器）
- `agent-service-api`: Python Agent 服务的内部 API（供 Java 后端调用），含 TextType marker 状态机、GET→POST 参数转换、camelCase SSE 响应格式
- `python-lm-service`: 基于 LangChain 的 LLM 服务抽象，支持流式/阻塞、动态模型切换、DummyEmbeddingModel 降级、自定义 completionsPath/embeddingsPath、认证代理
- `python-vector-store`: 基于 LangChain 的向量存储服务，支持 InMemoryVectorStore 和 ElasticsearchStore、混合检索（向量+关键词 RRF 融合）、DynamicFilterService、embedding model 代理模式
- `python-text-splitter`: 文本分割器工厂，支持 5 种策略（Token、RecursiveCharacter、Sentence、Semantic、Paragraph）+ EnhancedTokenCountBatchingStrategy 批处理策略
- `python-code-executor`: Python 代码执行服务（Docker/本地/AI 模拟三种模式），含安全限制
- `python-datasource-connector`: 多数据库连接器（7 种数据库方言），含 agent 数据源解析、SQL 执行限制（超时/行数/只读）、Schema 召回支持
- `python-nl2sql-utils`: SQL 工具服务（sql_trim 去 markdown 包裹、generate_sql fix 模式、fine_select 两阶段表筛选），被 SqlGenerateNode/TableRelationNode 内部调用
- `python-mcp-server`: 基于 Python MCP SDK 的 MCP 服务器（含 listAgents 和 nl2sql 两个工具）
- `python-observability`: Langfuse 可观测性集成（OpenTelemetry、token 统计、W3C Trace Context 跨服务追踪）
- `session-event-system`: 会话事件系统（标题自动生成、SSE 广播、心跳）
- `background-tasks`: 后台任务（知识资源清理、Agent 启动初始化、知识 embedding 事件处理）
- `knowledge-embedding-service`: 知识文档 embedding 服务 — Java 端通过 HTTP 调用 Python 执行文本分割 + 向量化 + 写入向量存储，覆盖 AgentKnowledge（DOCUMENT/QA/FAQ）和 BusinessKnowledge 两种知识类型
- `file-storage-bridge`: 跨服务文件访问 — Java 端在调用 Python embedding 服务时传递文件内容（Base64 编码），避免 Python 端直接依赖 Java 文件存储路径

### Modified Capabilities
- `java-backend-refactor`: Java 后端精简 — 移除 Agent 工作流核心逻辑，GraphController 改为调用 Python Agent 服务的 HTTP 代理

## Impact

- **新增目录**: `data-agent-backend/` — Python Agent 服务项目
- **修改目录**: `data-agent-management/` — 精简 Java 后端，移除 workflow/node、llm、vectorstore、code、splitter、langfuse、nl2sql、connector、schema、aop、prompt、strategy 等包
- **前端兼容**: 前端 `data-agent-frontend/` 无需任何修改
- **数据库**: 共享同一个 MySQL `saa_data_agent` 数据库，Python 服务通过 PyMySQL 访问
- **服务间通信**: Java 后端通过 HTTP/SSE 调用 Python Agent 服务（HTTP 协议，非 gRPC）
- **部署**: Java + Python 两个服务独立部署，通过配置 `agent-service.url` 指定 Agent 服务地址
- **specs 总计**: 15 个 capability（14 个新增 + 1 个修改：langgraph-agent-service, agent-service-api, python-lm-service, python-vector-store, python-text-splitter, python-code-executor, python-datasource-connector, python-nl2sql-utils, python-mcp-server, python-observability, session-event-system, background-tasks, knowledge-embedding-service, file-storage-bridge, java-backend-refactor）
- **tasks 总计**: 19 个分组，170 个任务

### 迁移策略

采用**一次性切换**策略，非增量式双写：

1. **开发阶段**: Python 服务开发完成后，与 Java 后端并行部署，通过配置开关 `agent-service.enabled` 控制走 Java 原生还是 Python 代理
2. **向量数据迁移**: Python 服务启动时自动从数据库重新构建向量索引（Agent schema 初始化），无需迁移 Java SimpleVectorStore 的 JSON 文件
3. **切换方式**: 配置 `agent-service.enabled=true` 后重启 Java 服务，所有 Agent 请求走 Python 代理；数据库 schema 无变化，无需数据迁移
4. **灰度发布**: 可按 agent_id 粒度配置，逐步将不同 agent 切换到 Python 服务

### 回滚方案

- **快速回滚**: 设置 `agent-service.enabled=false` 并重启 Java 服务，即可切回纯 Java 模式
- **代码保留**: Java 端移除的 workflow/llm/vectorstore 等包在 Git 历史中保留，回滚时 revert 移除的 commit 即可
- **数据无损**: 向量索引在 Java 端由 SimpleVectorStore 重新构建，数据库无 schema 变更，回滚无数据丢失风险

### 性能预期

- **SSE 代理延迟**: Java WebClient 非阻塞代理增加 <1ms/chunk 延迟，可忽略
- **Python 服务冷启动**: FastAPI + LangGraph 预计 3-5s（含向量索引加载），之后常驻运行
- **并发模型**: Java 端 WebFlux 非阻塞代理 + Python 端 uvicorn 异步处理，单实例并发能力与原 Java 方案相当；Python 端可独立水平扩展
- **LLM 调用**: 网络延迟相同（Python 直接调用 LLM API vs Java 调用 LLM API），无额外开销
