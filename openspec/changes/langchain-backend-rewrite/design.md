## Context

当前 `data-agent-management` 是一个单体 Spring Boot 应用，包含 REST API、数据库 CRUD、Agent 工作流编排、LLM 调用、向量检索、Python 代码执行等所有能力。我们希望将 Agent 核心能力（工作流编排、LLM 调用、向量检索）迁移到 Python + LangChain + LangGraph 生态，同时保留 Java 后端处理 REST API 和数据管理。

**当前架构：**
```
Frontend → Spring Boot (REST + StateGraph + LLM + VectorStore + CodeExec)
```

**目标架构：**
```
Frontend → Java Backend (REST + CRUD) → Python Agent Service (LangGraph + LLM + VectorStore + CodeExec)
```

## Goals / Non-Goals

**Goals:**
- 用 LangGraph 替代 Spring AI Alibaba Graph 实现 16 节点工作流
- Python Agent 服务提供 SSE 流式输出，Java 后端透明代理到前端
- 前端 `data-agent-frontend` 零修改
- 共享同一个 MySQL 数据库
- 支持所有现有功能：NL2SQL、完整分析流程、人工反馈、NL2SQL-only 模式

**Non-Goals:**
- 不迁移 Java 后端的 CRUD 逻辑（Agent、Datasource、Knowledge、Session 等）
- 不修改数据库 schema
- 不替换文件存储、用户管理等基础设施服务
- MCP Server 在第一版实现基础的 listAgents 和 nl2sql 两个工具（与现有 Java McpServerService 功能对齐），不扩展新工具

## Decisions

### Decision 1: 服务间通信协议 — HTTP + SSE 代理

**选择**: Java 后端通过 HTTP 调用 Python Agent 服务，SSE 流由 Python 直接返回，Java 透明代理。

**理由**:
- SSE 是前端已有的协议，保持不变
- Python FastAPI 原生支持 SSE（`StreamingResponse`）
- Java 端用 `WebClient` 代理 SSE 流，逐 chunk 转发
- 比 gRPC-web 更简单，无需前端改动

**替代方案**: gRPC 双向流 — 性能更好但增加前端复杂度。

**接口设计**:
```
Python Agent Service API:
  POST /agent/stream                              → SSE stream (完整分析流程)
  POST /agent/nl2sql                              → JSON (同步 NL2SQL)
  POST /agent/generate-title                      → JSON (异步标题生成)
  POST /knowledge/embed                           → JSON (知识文档 embedding)
  POST /knowledge/delete-vector                   → JSON (知识向量删除)
  POST /knowledge/batch-embed                     → JSON (批量 embedding)
  POST /datasource/test                           → JSON (数据源连接测试)
  POST /datasource/{id}/tables                    → JSON (获取表列表)
  POST /datasource/{id}/tables/{table}/columns    → JSON (获取列信息)
  POST /datasource/{id}/init-schema               → JSON (schema 初始化: 表→列→文档→向量)
  GET  /health                                    → 健康检查
```

**GET→POST 字段映射** (Java 后端将前端 GET query string 转为 Python POST JSON body):
```
前端 GET 参数        → Java 内部          → Python POST JSON 字段
agentId              → agentId            → agent_id
threadId             → threadId           → thread_id
query                → query              → query
humanFeedback        → humanFeedback      → human_feedback
humanFeedbackContent → humanFeedbackContent → human_feedback_content
rejectedPlan         → rejectedPlan       → rejected_plan
nl2sqlOnly           → nl2sqlOnly         → nl2sql_only
```

**thread_id 自动生成**: Java 后端在前端未提供 threadId 时自动生成 `UUID.randomUUID().toString()`，Python 端信任传入的 thread_id，不再自动生成。

**SSE 响应格式** (camelCase，与 Java GraphNodeResponse 完全一致，前端零修改):
```json
{
  "agentId": "...",
  "threadId": "...",
  "nodeName": "...",
  "textType": "TEXT",
  "text": "...",
  "error": false,
  "complete": false
}
```

Python 端使用 Pydantic model 配合 `alias_generator=to_camel` 确保 JSON 序列化输出 camelCase 字段名。nodeName 使用 Java 类简单名（如 IntentRecognitionNode, EvidenceRecallNode 等）。

**TextType 枚举**:
| TextType | Start Marker | End Marker |
|----------|-------------|------------|
| JSON | `$$json` | `$$` |
| PYTHON | `$$python` | `$$` |
| SQL | `$$sql` | `$$` |
| MARK_DOWN | `$$markdown-report` | `$$/markdown-report` |
| RESULT_SET | `$$result_set` | `$$` |
| TEXT | (none) | (none) |

### Decision 2: LangGraph 状态图设计

**选择**: 使用 LangGraph `StateGraph` + `TypedDict` 定义状态，1:1 映射现有 16 节点。

**状态定义** (完整 30+ 状态键，对齐 Java Constant.java):
```python
class DataAgentState(TypedDict):
    # 基础输入
    input: str
    agent_id: str
    multi_turn_context: str
    is_only_nl2sql: bool
    human_review_enabled: bool
    human_feedback_data: dict | None
    trace_thread_id: str
    # 意图识别
    intent_recognition_output: str
    # 查询增强
    query_enhance_output: dict | None
    # 证据召回
    evidence: str
    # Schema 召回
    table_documents: list
    column_documents: list
    # 表关系
    table_relation_output: str
    table_relation_exception_output: str
    table_relation_retry_count: int
    # 可行性评估
    feasibility_assessment_output: str
    # 计划器
    planner_output: str
    plan_current_step: int
    plan_next_node: str
    plan_validation_status: str
    plan_validation_error: str
    # SQL 生成
    sql_generate_output: str
    sql_generate_count: int
    sql_regenerate_reason: str
    sql_generate_schema_missing_advice: str
    db_dialect_type: str
    # SQL 校验
    semantic_consistency_output: str
    # SQL 执行
    sql_execute_output: str
    sql_result_list_memory: list  # 累积多步 SQL 结果
    # Python 生成
    python_generate_output: str
    # Python 执行
    python_execute_output: str
    python_is_success: bool
    python_tries_count: int
    python_fallback_mode: bool
    # Python 分析
    python_analysis_output: str
    # 语义模型
    generated_semantic_model_prompt: str
    # 报告
    result: str
    # 人工反馈
    human_next_node: str
```

**图结构** (与现有完全一致):
```
__start__ → intent_recognition
  → [conditional] evidence_recall | __end__
evidence_recall → query_enhance
  → [conditional] schema_recall | __end__
schema_recall → [conditional] table_relation | __end__
table_relation → [conditional] feasibility_assessment | __end__ | table_relation (retry)
feasibility_assessment → [conditional] planner | __end__
planner → plan_executor
  → [conditional] planner (repair) | sql_generate | python_generate | report_generator | human_feedback | __end__
sql_generate → [conditional] sql_generate (retry) | __end__ | semantic_consistency
semantic_consistency → [conditional] sql_generate (fail) | sql_execute (pass)
sql_execute → [conditional] sql_generate (retry) | plan_executor (success)
python_generate → python_execute
  → [conditional] python_analyze | __end__ | python_generate (retry)
python_analyze → plan_executor
report_generator → __end__
human_feedback → [conditional] planner (rejected) | plan_executor (approved) | __end__
```

**Human-in-the-loop**: LangGraph 原生支持 `interrupt_before=["human_feedback"]`，通过 `graph.update_state()` + `graph.stream(None, config)` 恢复。

### Decision 3: LLM 服务 — LangChain OpenAI 兼容

**选择**: 使用 `langchain-openai` 的 `ChatOpenAI` 和 `OpenAIEmbeddings`，通过 `base_url` 指向任意 OpenAI 兼容 API。

**理由**:
- 与现有 `DynamicModelFactory` 的 OpenAI-compatible 策略完全一致
- LangChain 原生支持流式（`.astream()`）
- 支持代理配置（含认证代理）

**关键特性**:
- **自定义 API 路径**: 通过 `completions_path` 和 `embeddings_path` 参数覆盖默认路径，适配国产模型（如 DashScope 使用 `/v1/chat/completions` 而非默认路径）
- **认证代理**: 支持 `http://username:password@host:port` 格式的代理 URL，通过 httpx client 传递
- **stream_usage**: 设置 `stream_usage=True`，在流式响应中返回 token 使用量，与 Java 端 `OpenAiChatOptions.streamUsage(true)` 一致
- **多模型类型**: ModelRegistry 同时管理 CHAT 和 EMBEDDING 两种模型实例，各自独立缓存和热替换

**热替换机制**:
```python
class ModelRegistry:
    _chat_model: ChatOpenAI | None = None
    _embedding_model: OpenAIEmbeddings | None = None
    _lock = threading.Lock()

    def get_chat_model(self) -> ChatOpenAI:
        if self._chat_model is None:
            with self._lock:
                if self._chat_model is None:
                    config = self._db.get_active_config("CHAT")
                    kwargs = {
                        "base_url": config.base_url,
                        "api_key": config.api_key,
                        "model": config.model_name,
                        "temperature": config.temperature,
                        "max_tokens": config.max_tokens,
                        "stream_usage": True,
                    }
                    if config.completions_path:
                        kwargs["completions_path"] = config.completions_path
                    if config.proxy_enabled:
                        proxy_url = self._build_proxy_url(config)
                        kwargs["http_client"] = httpx.Client(proxy=proxy_url)
                    self._chat_model = ChatOpenAI(**kwargs)
        return self._chat_model

    def _build_proxy_url(self, config) -> str:
        if config.proxy_username and config.proxy_password:
            return f"http://{config.proxy_username}:{config.proxy_password}@{config.proxy_host}:{config.proxy_port}"
        return f"http://{config.proxy_host}:{config.proxy_port}"

    def refresh_chat(self):
        with self._lock:
            self._chat_model = None
```

### Decision 4: 向量存储 — LangChain VectorStore 抽象

**选择**: 使用 LangChain 的 `VectorStore` 抽象，默认 `InMemoryVectorStore`，可选 `ElasticsearchStore`。

**理由**:
- LangChain 生态有丰富的 VectorStore 实现
- `InMemoryVectorStore` 对应现有 `SimpleVectorStore`
- `ElasticsearchStore` 对应现有 ES 集成
- 支持元数据过滤、相似度搜索

**文件持久化**: `InMemoryVectorStore` 通过 `pickle` 序列化到文件，对应现有 JSON 持久化。

**向量数据迁移策略**: 采用**重新 embedding** 而非格式转换。Python 服务启动时通过 Agent schema 初始化流程从数据库读取知识文档并重新向量化。理由：
- Java JSON 格式与 LangChain pickle 格式不兼容，转换工具维护成本高
- Embedding 模型可能已更换，旧向量不可复用
- 数据库是知识文档的 source of truth，向量索引可随时重建

**EmbeddingModel 代理模式**: InMemoryVectorStore 初始化时接收一个 proxy wrapper，每次调用 `embed_query()`/`embed_documents()` 时委托给 `model_registry.get_embedding_model()`，而非在初始化时绑定固定实例。这样模型热替换后向量存储无需重建。

### Decision 5: Python 代码执行 — 复用现有逻辑 + 安全限制

**选择**: Python Agent 服务直接复用 `subprocess` 调用 Python（对应 `LocalCodePoolExecutorService`），Docker 模式用 `docker-py`。

**理由**:
- Python 服务本身就是 Python 运行时，本地执行最自然
- Docker 模式用 `docker-py` 替代 `docker-java`
- AI 模拟模式用 LangChain LLM 调用

**安全限制** (Local 模式):
- **资源限制**: 通过 `subprocess` 的 `timeout` 参数限制执行时间（默认 30s），通过 `resource.setrlimit()` 限制内存（默认 512MB）
- **文件系统隔离**: 限制工作目录为临时目录，禁止访问项目源码和配置文件
- **模块导入限制**: 通过 AST 检查禁止导入 `os.system`, `subprocess.call` 等危险调用（白名单模式：允许 pandas, numpy, matplotlib 等数据分析库）
- **网络隔离**: 非 Docker 模式下不强制限制网络（用户数据可能需要 HTTP 访问），但记录网络调用日志

### Decision 6: Java 后端改造 — 最小化变更

**选择**: Java 后端只修改 `GraphController` 和 `GraphServiceImpl`，改为调用 Python Agent 服务。

**变更范围**:
- `GraphController` — 不变，仍接收前端 SSE 请求
- `GraphServiceImpl` — 改为 HTTP 客户端，调用 Python `/agent/stream`，代理 SSE 流
- 新增 `AgentServiceClient` — HTTP 客户端封装
- 新增配置 `agent-service.url` — Python 服务地址
- **移除**:
  - `workflow/` 包 — 16 个节点 + 11 个 dispatcher
  - `service/llm/` 包 — LlmService, StreamLlmService, BlockLlmService, LlmServiceFactory
  - `service/nl2sql/` 包 — Nl2SqlServiceImpl（所有方法已迁移到 Python `python-nl2sql-utils`，节点内部不再调用 Java 端）
  - `service/vectorstore/` 包 — AgentVectorStoreService, DynamicFilterService, SimpleVectorStoreInitialization
  - `service/hybrid/` 包 — HybridRetrievalStrategy, FusionStrategy
  - `service/code/` 包 — CodePoolExecutorService 及三种实现
  - `service/langfuse/` 包 — LangfuseService, OpenTelemetryConfig
  - `splitter/` 包 — 5 种文本分割器
  - `connector/` 包 — 7 种数据库 accessor + connection pool + DDL（DatasourceController 的连接测试改为调用 Python 服务）
  - `aop/NodeEntryLoggingAspect.java` — 节点入口日志切面
  - `prompt/PromptConstant.java`, `PromptHelper.java`, `PromptLoader.java` — Prompt 常量和工具类
  - `strategy/EnhancedTokenCountBatchingStrategy.java` — 增强批处理策略
- **保留**: 所有 Controller、CRUD Service、`service/agent/`（改造后）、`service/datasource/`（含 `DatasourceTypeHandler` 及其注册表，它们不依赖 connector/）、`service/knowledge/`（改造后）、`service/semantic/`、`service/prompt/`、`service/file/`、`service/mcp/`（MCP 工具改为调用 Python 服务）、`dto/prompt/` DTO 类（被保留的 `UserPromptService` 使用）
- **改造**:
  - `service/knowledge/AgentKnowledgeService` — embedding 逻辑改为调用 Python `/knowledge/embed` 端点（见 Decision 15）
  - `service/knowledge/AgentKnowledgeResourceManager` — 移除对 `AgentVectorStoreService` 的依赖，向量删除改为调用 Python `/knowledge/delete-vector`
  - `service/knowledge/TextSplitterFactory` — 移除（已迁移到 Python `services/text_splitters/`）
  - `service/knowledge/AgentKnowledgeResourceCleanerTask` — 清理逻辑改为调用 Python `/knowledge/delete-vector`
  - `service/business/BusinessKnowledgeService` — embedding 改为调用 Python（同上）
  - `service/datasource/DatasourceService` — `testConnection()`、`getDatasourceTables()`、`getTableColumns()` 改为调用 Python 对应端点（见 Decision 17）
  - `AgentDatasourceServiceImpl.initializeSchemaForAgentWithDatasource()` — 改为调用 Python `/datasource/{id}/init-schema`
  - `AgentStartupInitialization` — 改为调用 Python 健康检查 + schema 初始化（或完全移除由 Python 启动时自行初始化）
  - `AgentServiceImpl` — 移除对 `AgentVectorStoreService` 的依赖（该依赖用于 agent 删除时清理向量，改为调用 Python 或移除）
- **额外移除**:
  - `service/schema/` 包（`SchemaServiceImpl`、`TableMetadataService`）— 整体依赖 connector/，无纯 CRUD 方法，schema 初始化已移至 Python 端
  - `prompt/PromptConstant.java`、`PromptHelper.java`、`PromptLoader.java` — Prompt 工作流工具类（被 workflow 节点使用，节点已移除）。注意：`dto/prompt/` 下的 DTO 类（`PromptConfigDTO`、`IntentRecognitionOutputDTO` 等）和 `service/prompt/` 下的 `UserPromptService` 保留不变

**SessionTitleService 处理**: `service/chat/SessionTitleService.java` 依赖被移除的 LlmService，改为调用 Python Agent 服务的标题生成接口。Python 端在 `services/session_title.py` 中实现异步标题生成（15s 超时 + 并发控制），Java 端通过 HTTP 调用。这样 Java 端保留的 `service/chat/` 包不依赖任何被移除的类。

### Decision 7: Python 项目结构

```
data-agent-backend/
├── pyproject.toml
├── Dockerfile
├── config/
│   ├── settings.py          # 配置管理
│   └── settings.yaml        # 配置文件
├── api/
│   ├── __init__.py
│   ├── main.py              # FastAPI app
│   ├── schemas.py           # Pydantic 请求/响应模型 (camelCase alias)
│   ├── routes/
│   │   ├── agent.py         # /agent/stream, /agent/nl2sql
│   │   └── health.py        # /health
│   └── middleware.py
├── graph/
│   ├── __init__.py
│   ├── state.py             # DataAgentState TypedDict (30+ 状态键)
│   ├── builder.py           # StateGraph 构建
│   ├── nodes/               # 16 个节点实现
│   │   ├── intent_recognition.py
│   │   ├── evidence_recall.py
│   │   ├── query_enhance.py
│   │   ├── schema_recall.py
│   │   ├── table_relation.py
│   │   ├── feasibility_assessment.py
│   │   ├── planner.py
│   │   ├── plan_executor.py
│   │   ├── sql_generate.py
│   │   ├── sql_execute.py
│   │   ├── semantic_consistency.py
│   │   ├── python_generate.py
│   │   ├── python_execute.py
│   │   ├── python_analyze.py
│   │   ├── report_generator.py
│   │   └── human_feedback.py
│   └── dispatchers/         # 条件路由函数
│       ├── intent_dispatcher.py
│       ├── query_enhance_dispatcher.py
│       ├── schema_recall_dispatcher.py
│       ├── table_relation_dispatcher.py
│       ├── feasibility_dispatcher.py
│       ├── plan_executor_dispatcher.py
│       ├── sql_generate_dispatcher.py
│       ├── semantic_consistency_dispatcher.py
│       ├── sql_execute_dispatcher.py
│       ├── python_execute_dispatcher.py
│       └── human_feedback_dispatcher.py
├── services/
│   ├── __init__.py
│   ├── llm_service.py       # LLM 调用抽象
│   ├── model_registry.py    # 模型热替换 (CHAT + EMBEDDING)
│   ├── vector_store.py      # 向量存储 (InMemoryVectorStore + embedding proxy)
│   ├── code_executor.py     # Python 代码执行 (安全限制)
│   ├── datasource_connector.py  # 多数据库连接 + get_agent_datasource_config
│   ├── multi_turn_context.py    # 多轮对话 + PlannerNode 输出追踪
│   ├── prompt_loader.py     # Prompt 加载 + UserPromptConfig 优化
│   ├── nl2sql_utils.py      # SQL 工具 (sql_trim, generate_sql fix, fine_select)
│   ├── observability.py     # Langfuse/OpenTelemetry 集成
│   ├── knowledge_embedding.py # 知识文档 embedding 流水线 (文本分割 + 向量化 + 写入)
│   ├── session_title.py     # 异步标题生成 (15s 超时 + 并发控制)
│   ├── session_event.py     # per-agent SSE sink + 心跳
│   └── text_splitters/      # 文本分割器工厂
│       ├── __init__.py
│       ├── factory.py
│       ├── token_splitter.py
│       ├── recursive_splitter.py
│       ├── sentence_splitter.py
│       ├── semantic_splitter.py
│       └── paragraph_splitter.py
├── db/
│   ├── __init__.py
│   ├── connection.py        # SQLAlchemy engine
│   ├── models.py            # ORM models (只读 agent/datasource/knowledge 等)
│   └── repositories.py      # 数据访问层
├── prompts/                 # Prompt 模板文件（17 个，从 Java prompts/*.txt 迁移）
│   ├── intent-recognition.txt
│   ├── evidence-query-rewrite.txt
│   ├── agent-knowledge.txt
│   ├── query-enhancement.txt
│   ├── feasibility-assessment.txt
│   ├── mix-selector.txt
│   ├── semantic-consistency.txt
│   ├── new-sql-generate.txt
│   ├── planner.txt
│   ├── report-generator-plain.txt
│   ├── sql-error-fixer.txt
│   ├── python-generator.txt
│   ├── python-analyze.txt
│   ├── business-knowledge.txt
│   ├── semantic-model.txt
│   ├── json-fix.txt
│   └── data-view-analyze.txt
├── scripts/                 # 启动/迁移脚本
│   └── migrate_vectors.py   # 向量索引重建脚本
└── tests/
```

### Decision 8: 跨服务可观测性 — W3C Trace Context

**选择**: Java 后端通过 HTTP header `traceparent` (W3C Trace Context) 传递 trace ID，Python 端使用 OpenTelemetry SDK 接收并延续同一 trace。

**理由**:
- W3C Trace Context 是 W3C 标准，OpenTelemetry 原生支持
- Java 端 `LangfuseService` 已基于 OpenTelemetry，自然支持 `traceparent` header
- Python 端通过 `opentelemetry-sdk` 的 `TraceContextTextMapPropagator` 自动提取
- Langfuse 通过 OTLP exporter 接收两端的 spans，实现端到端追踪

**实现**:
```
Java 端 (GraphServiceImpl):
  1. 创建 Span，获取 traceId
  2. 设置 traceparent header: "00-{traceId}-{spanId}-01"
  3. WebClient 调用 Python 时携带该 header

Python 端 (api/main.py):
  1. opentelemetry propagator 从请求 header 提取 trace context
  2. 创建 child span，关联到同一 trace
  3. 各节点执行时记录 spans，完成后通过 OTLP exporter 上报
```

### Decision 9: SessionTitleService 迁移 — Python 端实现

**选择**: `SessionTitleService` 的 LLM 标题生成逻辑迁移到 Python 端 `services/session_title.py`，Java 端通过 HTTP 调用。

**理由**:
- Java 端 LlmService 被移除后，SessionTitleService 失去依赖
- 标题生成是纯 LLM 调用，天然属于 Python Agent 服务范畴
- Python 端实现异步 LLM 调用 + 15s 超时 + 并发控制，Java 端保持简单

**接口**: `POST /agent/generate-title` → `{"title": "..."}`

### Decision 10: 部署架构 — 独立服务 + docker-compose

**选择**: Java 和 Python 服务独立部署，提供 docker-compose 编排。

**网络拓扑**:
```
Frontend (3000) → Java Backend (8065) → Python Agent Service (8000)
                       ↓                        ↓
                   MySQL (3306)           MySQL (3306)
                                          Langfuse (OTLP)
```

**健康检查**: Python 服务提供 `GET /health` 端点，Java 启动时检查 Python 服务可用性。

### Decision 11: API 版本化 — 不加版本前缀

**选择**: Python Agent 服务 API 不加 `/v1/` 前缀，直接使用 `/agent/stream`。

**理由**:
- 内部服务，不对外暴露，版本管理通过部署版本控制
- Java 后端是唯一消费者，接口变更通过协调部署解决
- 减少路径复杂度

### Decision 12: NL2SQL-only 模式路由 — 确认 Java 实际行为

**选择**: IntentRecognitionDispatcher **不检查** `is_only_nl2sql`，路由纯粹基于意图分类（闲聊→END，其他→evidence_recall）。

**实际流程**:
1. IntentRecognition → 分类为"数据分析" → evidence_recall（正常流程）
2. 全链路执行到 PlannerNode
3. PlannerNode 检查 `is_only_nl2sql=true` → 返回硬编码单步 SQL 计划
4. PlanExecutorNode 路由到 sql_generate（跳过 python_generate 等）

**已验证**: 通过 Java 源码 `IntentRecognitionDispatcher.java` 确认不检查该标志。

### Decision 13: 配置缓存失效 — MySQL 事务隔离

**选择**: Java 写入配置后，Python 通过数据库查询获取最新值，依赖 MySQL 事务隔离级别（READ COMMITTED）保证一致性。

**场景**: Java 端修改 model_config 后，Python 端 ModelRegistry 调用 `refresh_chat()` 时重新查询数据库获取最新配置。

**缓存策略**: ModelRegistry 使用懒加载 + 显式刷新，不使用 TTL 自动过期（避免陈旧数据风险）。

### Decision 14: 实施策略 — 先拷贝再重构

**选择**: 先将 `data-agent-management/` 完整拷贝为 `data-agent-backend/`，然后在 `data-agent-backend/` 中逐步将 Java Agent 核心代码替换为 Python 实现。`data-agent-management/` 全程不修改，作为能力参照基准。

**理由**:
- **可验证性**: 保留原始 Java 实现作为参照，可随时对比确认 Python 重写是否与原有能力一致
- **安全性**: 不修改 `data-agent-management/`，避免破坏现有可运行系统
- **渐进式**: 可以逐模块替换（先替换 workflow，再替换 llm，再替换 vectorstore...），每步都可对照验证
- **回滚简单**: 如果 Python 实现有问题，原系统始终可用

**实施步骤**:
1. 完整拷贝 `data-agent-management/` → `data-agent-backend/`
2. 在 `data-agent-backend/` 中创建 `python/` 目录存放 Python Agent 服务代码
3. 逐步将 `data-agent-backend/` 中的 Java Agent 核心代码（workflow、llm、vectorstore、code、nl2sql、langfuse、splitter、connector）替换为 Python 调用
4. `data-agent-backend/` 中的 Java REST API 层（Controller、CRUD Service、Mapper）保留不变
5. 最终 `data-agent-backend/` = Java REST API 层 + Python Agent 服务

**目录结构**:
```
data-agent-management/          # 原始参照，不修改
data-agent-backend/             # 从 data-agent-management 拷贝而来
├── src/main/java/...           # Java REST API 层（保留）+ 精简后的 Agent 调用层
├── src/main/resources/         # 配置文件、prompt 模板
└── python/                     # 新增：Python Agent 服务
    ├── pyproject.toml
    ├── api/                    # FastAPI 路由
    ├── graph/                  # LangGraph 节点 + dispatcher
    ├── services/               # LLM、向量、代码执行等服务
    ├── db/                     # SQLAlchemy ORM + Repository
    ├── prompts/                # Prompt 模板（从 resources/prompts/ 迁移）
    └── tests/
```

**验证方法**: 对同一用户查询，分别通过 `data-agent-management`（原始 Java）和 `data-agent-backend`（重构后）执行，对比 SSE 输出是否一致。

### Decision 15: 知识 Embedding 流水线 — Java CRUD + Python Embedding

**选择**: Java 端保留知识文档的 CRUD 操作（数据库记录管理、文件存储），但将 embedding 核心逻辑（文本分割、向量化、向量写入）委托给 Python Agent 服务。

**问题**: 当前 Java 端 `AgentKnowledgeService.createKnowledge()` 的完整链路为：
```
创建 DB 记录 → 发布 Spring Event → @TransactionalEventListener
  → TextSplitterFactory 选择分割器 → 文本分割
  → EmbeddingModel 向量化 → VectorStore 写入
  → 文件生命周期管理
```
移除 `splitter/` 和 `service/vectorstore/` 包后，Java 端无法执行 embedding。

**架构**:
```
Java (AgentKnowledgeController.createKnowledge)
  → 1. 创建 DB 记录（状态=PENDING）
  → 2. 保存文件到本地/OSS
  → 3. HTTP POST 调用 Python /knowledge/embed（传递文件内容 Base64 + 元数据）
  → 4. 更新状态=COMPLETED/FAILED

Python (/knowledge/embed)
  → 1. 接收文件内容 + 元数据
  → 2. TextSplitterFactory 选择分割器
  → 3. 文本分割
  → 4. EmbeddingModel 向量化
  → 5. VectorStore 写入（带 agent_id, vector_type 等元数据）
  → 6. 返回成功/失败
```

**两种知识类型的处理**:

| 类型 | 触发方式 | 文件内容来源 | vector_type |
|------|---------|------------|-------------|
| AgentKnowledge DOCUMENT | 文件上传 | multipart 文件内容（Base64） | AGENT_KNOWLEDGE |
| AgentKnowledge QA/FAQ | 文本输入 | content 字段直接传递 | AGENT_KNOWLEDGE |
| BusinessKnowledge | 文本输入 | description + synonyms 字段 | BUSINESS_TERM |

**Python API 设计**:
```
POST /knowledge/embed
  body: {
    knowledge_id: int,
    agent_id: int,
    knowledge_type: "AGENT_KNOWLEDGE" | "BUSINESS_TERM",
    content: str | None,          # QA/FAQ/BusinessKnowledge 的文本内容
    file_content: str | None,     # DOCUMENT 的 Base64 编码文件内容
    file_type: str | None,        # 文件类型 (txt/pdf/docx/md)
    splitter_type: str | None,    # 分割策略 (token/recursive/sentence/semantic/paragraph)
  }
  response: { success: bool, error: str | None }

POST /knowledge/delete-vector
  body: {
    knowledge_id: int,
    agent_id: int,
    knowledge_type: "AGENT_KNOWLEDGE" | "BUSINESS_TERM",
  }
  response: { success: bool, error: str | None }

POST /knowledge/batch-embed
  body: {
    agent_id: int,
    knowledge_type: "AGENT_KNOWLEDGE" | "BUSINESS_TERM",
    items: [{ knowledge_id, content, file_content, file_type, splitter_type }]
  }
  response: { success: bool, results: [{ knowledge_id, success, error }] }
```

**理由**:
- Java 端保留 CRUD 和文件存储的成熟实现（MyBatis + Local/OSS 文件存储）
- Python 端复用已有的 text splitter 和 vector store 组件
- 通过 HTTP 调用保持服务边界清晰
- 文件内容通过 Base64 传递，避免 Python 端依赖 Java 文件路径（见 Decision 16）

**替代方案 1**: Java 端直接调用 Python 的 text splitter 和 embedding 模型 — 需要 Java 引入 Python 依赖或 gRPC，增加复杂度。
**替代方案 2**: 将知识 CRUD 也迁移到 Python — 需要重写所有知识管理 REST 端点（~22 个），工作量大且偏离"保留 Java REST 层"的架构目标。

### Decision 16: 跨服务文件访问 — Base64 内容传递

**选择**: Java 端在调用 Python embedding 服务时，将文件内容以 Base64 编码传递到请求体中。

**理由**:
- Python 端无需知道 Java 的文件存储路径（LOCAL 或 OSS）
- Python 端无需实现 OSS SDK 读取
- 避免文件路径耦合（Java 可随时切换存储方式而不影响 Python）
- 知识文档文件通常较小（<10MB），Base64 传输开销可接受

**实现**:
```java
// Java 端 AgentKnowledgeService
byte[] fileContent = fileStorageService.readFile(knowledge.getFilePath());
String base64Content = Base64.getEncoder().encodeToString(fileContent);
knowledgeEmbeddingClient.embed(knowledgeId, agentId, base64Content, ...);
```

**失败处理**: Python embedding 失败时，Java 端将 `embedding_status` 设为 FAILED 并记录 `error_msg`。用户可通过 `POST /api/agent-knowledge/retry-embedding/{id}` 重试。

### Decision 17: DatasourceService 数据库操作 — 全面委托 Python

**选择**: `DatasourceService` 中所有依赖 `connector/` 包的方法全部改为调用 Python Agent 服务。

**受影响方法** (经源码依赖分析确认):

| Java 方法 | Python 端点 | 说明 |
|-----------|------------|------|
| `testConnection()` | `POST /datasource/test` | 连接测试 |
| `getDatasourceTables()` | `POST /datasource/{id}/tables` | 获取表列表 |
| `getTableColumns()` | `POST /datasource/{id}/tables/{table}/columns` | 获取列信息 |

**保留**: `DatasourceController` 的 CRUD 操作（创建/更新/删除数据源配置、逻辑关系管理）仍在 Java 端处理（纯 MyBatis，无 connector 依赖）。

**理由**: 经源码分析，`connector/` 包的移除会导致 `DatasourceServiceImpl` 中 3 个公共方法编译失败（直接依赖 `AccessorFactory`/`Accessor`/`DBConnectionPoolFactory`），以及 `SchemaServiceImpl` 和 `TableMetadataService` 整体编译失败。必须将所有数据库元数据操作委托给 Python。

### Decision 18: Schema 初始化 — Python 端全权负责

**选择**: 移除 Java 端的 `service/schema/` 包（`SchemaServiceImpl`、`TableMetadataService`），schema 初始化完全由 Python Agent 服务负责。

**受影响链路** (经源码依赖分析确认):
```
AgentStartupInitialization
  → agentVectorStoreService.hasDocuments()         ← service/vectorstore/ 被移除
  → agentDatasourceService.initializeSchemaForAgentWithDatasource()
    → schemaService.schema()                       ← service/schema/ 依赖 connector/
      → accessorFactory.getAccessorByDbConfig()
      → accessor.showForeignKeys()
      → accessor.fetchTables()
      → TableMetadataService.batchEnrichTableMetadata()
```

**方案**: `AgentStartupInitialization` 改为调用 Python `POST /datasource/{id}/init-schema` 端点，或完全移除（由 Python 服务启动时自行初始化，见 `background-tasks` spec 的 "Agent 启动初始化" requirement）。

**Python 端 init-schema 流程**:
1. 查询 `agent_datasource` 表获取激活数据源
2. 查询 `datasource` 表获取连接配置
3. 使用 SQLAlchemy 连接目标数据库
4. 获取表列表、列信息、外键关系
5. 创建 TABLE/COLUMN 类型的向量文档
6. 通过 embedding model 向量化并写入向量存储

**额外移除的 Java 包**:
- `service/schema/SchemaServiceImpl` — 100% 依赖 connector/
- `service/schema/TableMetadataService` — 100% 依赖 connector/

## Risks / Trade-offs

**[Risk] SSE 代理延迟** → Java 层做透明代理增加一跳延迟。Mitigation: 使用 `WebClient` 非阻塞代理，延迟可忽略（<1ms per chunk）。

**[Risk] Python 服务可用性** → 新增一个服务意味着多一个故障点。Mitigation: Java 端增加超时和降级逻辑，Python 服务健康检查。

**[Risk] 状态一致性** → Java 和 Python 共享数据库，但 LangGraph 的 checkpoint 状态需要独立存储。Mitigation: LangGraph 使用 `MemorySaver`（开发）或 `PostgresSaver`（生产），threadId 作为 key。

**[Risk] Prompt 同步** → Java 端 `UserPromptConfig` 表管理 prompt，Python 需要读取。Mitigation: Python 服务直接查询同一张表，或通过 Java API 获取。

**[Risk] 代码执行安全** → Python 本地执行任意代码无 JVM 沙箱保护。Mitigation: subprocess 资源限制（timeout + memory）+ 临时目录隔离 + AST 模块导入检查（白名单）。

**[Risk] 向量数据格式不兼容** → Java JSON 格式与 Python pickle 格式不兼容。Mitigation: 采用重新 embedding 策略（数据库是 source of truth），不迁移旧向量文件。

**[Risk] SessionTitleService 依赖断裂** → Java 保留的 chat 服务依赖被移除的 LlmService。Mitigation: 标题生成迁移到 Python 端，Java 通过 HTTP 调用。

**[Risk] 冷启动时间** → Python 服务启动需加载模型和向量索引。Mitigation: 预加载 + Java 端健康检查等待 + 向量索引懒加载。

**[Risk] 双服务数据竞争** → Java 写配置后 Python 立即读取可能读到旧数据。Mitigation: MySQL READ COMMITTED 事务隔离 + ModelRegistry 显式刷新（非 TTL 自动过期）。

**[Risk] 前端字段名不匹配** → Python 返回 snake_case 但前端期望 camelCase。Mitigation: Pydantic `alias_generator=to_camel` 确保 JSON 序列化输出 camelCase。

**[Trade-off] 跨语言调用复杂度** → 比单体应用多了服务间通信。收益是技术栈解耦，Python AI 生态更丰富。

**[Trade-off] 部署复杂度** → 需要部署两个服务。收益是独立扩展（Python GPU 密集，Java CPU 密集）。

**[Risk] 知识 Embedding 跨服务调用失败** → Java 调用 Python embedding 服务时可能超时或服务不可用。Mitigation: Java 端设置合理超时（30s），失败时标记 embedding_status=FAILED，支持用户手动重试；大文件异步处理，不阻塞 Java 主线程。

**[Risk] Base64 文件传输开销** → 大文件 Base64 编码增加 33% 传输体积。Mitigation: 知识文档通常 <10MB，可接受；超大文件可考虑分块传输或共享存储（后续优化）。

**[Trade-off] 知识 Embedding 延迟** → 用户创建知识文档后需要等待 Python 完成 embedding 才能使用。收益是保持数据一致性；替代方案是异步处理（已在 background-tasks 中实现，通过事件驱动）。

**[Risk] Schema 初始化跨服务依赖** → Agent 启动初始化和数据源管理操作（表列表、列信息）现在依赖 Python 服务可用性。Mitigation: Python 服务健康检查 + Java 端超时降级 + 初始化失败时记录日志但不阻塞应用启动。
