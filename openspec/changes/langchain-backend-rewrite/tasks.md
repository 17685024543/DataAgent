## 1. 项目初始化 — 拷贝 + Python 环境搭建

> **实施策略**: 先完整拷贝 `data-agent-management/` → `data-agent-backend/`，保留原始 Java 代码作为能力参照基准。`data-agent-management/` 全程不修改。Python Agent 服务代码放在 `data-agent-backend/python/` 目录下。

- [x] 1.1 完整拷贝 `data-agent-management/` → `data-agent-backend/`（保留所有 Java 源码、配置、prompt 模板作为参照）
- [x] 1.2 创建 `data-agent-backend/python/` 目录结构（api, graph, services, db, prompts, tests, config）
- [x] 1.3 创建 `data-agent-backend/python/pyproject.toml` — 依赖：fastapi, uvicorn, langchain, langgraph, langchain-openai, sqlalchemy, pymysql, elasticsearch, docker, mcp, opentelemetry-exporter-otlp, tiktoken
- [x] 1.4 创建 `data-agent-backend/python/config/settings.yaml` 和 `config/settings.py` — 数据库连接、LLM 配置、向量存储配置、代码执行配置、Langfuse 配置
- [x] 1.5 创建 `data-agent-backend/python/db/connection.py` — SQLAlchemy engine 连接 MySQL `saa_data_agent` 数据库
- [x] 1.6 创建 `data-agent-backend/python/db/models.py` — ORM 模型（只读：Agent, ModelConfig, Datasource, UserPromptConfig, AgentKnowledge, BusinessKnowledge, LogicalRelation, SemanticModel, ChatSession, ChatMessage, AgentDatasource, AgentPresetQuestion, AgentDatasourceTables）
- [x] 1.7 创建 `data-agent-backend/python/db/repositories.py` — 数据访问层（查询 active model config, agent config, prompt config, datasource config, recalled knowledge IDs, logical relations, semantic models 等）
- [x] 1.8 将 `data-agent-backend/src/main/resources/prompts/*.txt`（17 个模板文件）拷贝到 `data-agent-backend/python/prompts/`

## 2. LLM 与模型服务

- [x] 2.1 创建 `services/model_registry.py` — ModelRegistry 类，支持 ChatOpenAI 和 OpenAIEmbeddings 的懒加载 + 双重检查锁热替换，DummyEmbeddingModel 降级
- [x] 2.2 创建 `services/llm_service.py` — LLM 服务抽象，支持 stream（async generator）和 block（ainvoke）两种模式，自定义 completionsPath/embeddingsPath
- [x] 2.3 创建 `services/prompt_loader.py` — 从 `prompts/*.txt` 文件加载 prompt 模板，支持 `{{variable}}` 渲染；从 `user_prompt_config` 表加载优化配置
- [x] 2.4 实现 BeanOutputConverter 等价逻辑 — 为结构化输出节点生成 JSON schema 格式指令，注入 prompt

## 3. 向量存储服务

- [x] 3.1 创建 `services/vector_store.py` — InMemoryVectorStore 封装，支持 pickle 文件持久化（启动加载、关闭保存）
- [x] 3.2 实现元数据过滤搜索 — `search(agent_id, query, vector_type)` 带 filter
- [x] 3.3 实现文档 CRUD — `add_documents`, `delete_by_vector_type`, `delete_by_metadata`，含元数据校验
- [x] 3.4 实现 ElasticsearchStore 可选集成 — 通过配置切换
- [x] 3.5 实现混合检索 — 向量 + 关键词并行搜索，RRF 融合
- [x] 3.6 实现 DynamicFilterService — 按知识类型从 MySQL 查询有效文档 ID，构建过滤表达式
- [x] 3.7 实现批量删除 — InMemoryVectorStore 的循环查询 + ID 删除 + 去重逻辑
- [x] 3.8 实现 `has_documents()` 轻量存在性检查（top_k=1）

## 4. 文本分割器

- [x] 4.1 创建 `services/text_splitters/` — TextSplitterFactory 工厂，根据 splitter_type 选择策略
- [x] 4.2 实现 TokenTextSplitter — 基于 tiktoken 的 token 分割
- [x] 4.3 实现 RecursiveCharacterTextSplitter — 递归字符分割
- [x] 4.4 实现 SentenceSplitter — 句子级分割，支持中英混合文本、长句拆分、句子重叠
- [x] 4.5 实现 SemanticTextSplitter — 基于 embedding 相似度的语义分割，滑动窗口上下文
- [x] 4.6 实现 ParagraphTextSplitter — 段落级分割，智能重叠提取
- [x] 4.7 实现 EnhancedTokenCountBatchingStrategy — 双重限制批次策略（max_token_count + max_text_count）

## 5. 数据库连接器与代码执行

- [x] 5.1 创建 `services/datasource_connector.py` — 多数据库连接器，支持 MySQL/PostgreSQL/Oracle/SQLServer/Dameng/Hive/H2
- [x] 5.2 实现连接测试、表列表、列列表、SQL 执行方法
- [x] 5.3 读取 `logical_relation` 表获取逻辑外键关系，按表名过滤合并
- [x] 5.4 实现 `get_agent_datasource_config(agent_id)` — 查询 agent_datasource 表获取激活数据源，再查询 datasource 表获取连接配置
- [x] 5.5 实现 SQL 执行限制 — 超时控制（默认 30s）、最大结果行数（默认 1000）、只读强制（拒绝非 SELECT 语句）
- [x] 5.6 实现 Schema 召回支持 — `get_table_documents_by_datasource()` 向量检索表文档 + `get_column_documents_by_table_name()` 按表名检索列文档
- [x] 5.7 创建 `services/code_executor.py` — 本地 Python 执行（subprocess + 超时 + 解释器发现）
- [x] 5.8 实现 Docker 执行模式（docker-py，支持远程模式、自动拉取镜像、Windows 降级）
- [x] 5.9 实现 AI 模拟执行模式（调用 LLM 模拟）
- [x] 5.10 实现代码执行安全限制 — Local 模式下限制文件系统访问范围、禁止危险模块导入（os.system, subprocess 的危险参数）

## 6. LangGraph 状态与图构建

- [x] 6.1 创建 `graph/state.py` — DataAgentState TypedDict，定义全部 30+ 状态键
- [x] 6.2 创建 `graph/builder.py` — StateGraph 构建函数，注册 16 个节点和所有边/条件路由，interrupt_before=human_feedback
- [x] 6.3 创建 `services/multi_turn_context.py` — 多轮对话上下文管理器（滑动窗口、从 ChatSession/ChatMessage 读取、PlannerNode 流式输出追踪 append_planner_chunk、turn 生命周期管理 begin_turn/finish_turn/restart_last_turn）

## 7. LangGraph 节点实现

- [x] 7.1 实现 `graph/nodes/intent_recognition.py` — 意图识别（LLM + BeanOutputConverter JSON schema 注入 + robust JSON 提取）
- [x] 7.2 实现 `graph/nodes/evidence_recall.py` — 证据召回（查询重写 LLM 调用 + 双类型检索 BUSINESS_TERM/AGENT_KNOWLEDGE + QA/FAQ DB 回填 + 100 字摘要截断）
- [x] 7.3 实现 `graph/nodes/query_enhance.py` — 查询增强（LLM + current_time_info 动态注入 + BeanOutputConverter）
- [x] 7.4 实现 `graph/nodes/schema_recall.py` — Schema 召回（查找 active datasource + 向量检索 table 文档 + 按表名列查询 column 文档 + 友好错误消息）
- [x] 7.5 实现 `graph/nodes/table_relation.py` — 表关系（LLM + 逻辑外键合并 + 语义模型注入 + schema supplement advice + fine_select() 两阶段 LLM 表粒度筛选）
- [x] 7.6 实现 `graph/nodes/feasibility_assessment.py` — 可行性评估（LLM 分类：数据分析/需要澄清/闲聊）
- [x] 7.7 实现 `graph/nodes/planner.py` — 计划器（LLM + BeanOutputConverter + NL2SQL-only 硬编码计划 + 计划修复注入用户反馈）
- [x] 7.8 实现 `graph/nodes/plan_executor.py` — 计划执行器（JSON 结构校验 + human review gate + 修复计数 + 按 toolToUse 分步路由）
- [x] 7.9 实现 `graph/nodes/sql_generate.py` — SQL 生成（LLM 流式 + 最大重试 10 次 + 重试感知：区分执行失败/语义校验失败 + SQL trim 去 markdown）
- [x] 7.10 实现 `graph/nodes/semantic_consistency.py` — SQL 校验（LLM 语义一致性检查，"不通过" 前缀标识失败）
- [x] 7.11 实现 `graph/nodes/sql_execute.py` — SQL 执行（调用 connector + 可选 ECharts 图表配置生成 LLM 调用 + 结果按 step_N 累积 + SQL_RESULT_LIST_MEMORY）
- [x] 7.12 实现 `graph/nodes/python_generate.py` — Python 代码生成（LLM + 重试时附带上次代码和错误 + 内存/超时限制注入 + 仅传前 5 行样本数据 + 去 $$$python 标记）
- [x] 7.13 实现 `graph/nodes/python_execute.py` — Python 执行（调用 code_executor + 重试计数 + 降级模式）
- [x] 7.14 实现 `graph/nodes/python_analyze.py` — Python 分析（LLM + 降级模式检测 + 结果存为 step_N_analysis）
- [x] 7.15 实现 `graph/nodes/report_generator.py` — 报告生成（LLM 流式 + UserPromptConfig 优化注入 + 多步结果聚合 SQL+Python + ECharts JSON 示例）
- [x] 7.16 实现 `graph/nodes/human_feedback.py` — 人工反馈（最大 3 次修复 + WAIT_FOR_FEEDBACK 状态 + 拒绝时重置 PLAN_CURRENT_STEP=1）
- [x] 7.17 实现节点执行日志 — 每个节点入口记录 INFO 级别日志（节点类名使用 Java 格式如 IntentRecognitionNode + thread_id），等价于 Java NodeEntryLoggingAspect

## 8. LangGraph 条件路由实现

- [x] 8.1 实现 `graph/dispatchers/intent_dispatcher.py` — 路由到 evidence_recall 或 __end__（仅检查意图类型：闲聊→END，其他→evidence_recall；is_only_nl2sql 由此 dispatcher 传递到 state，由下游 PlannerNode/PlanExecutorNode 消费）
- [x] 8.2 实现 `graph/dispatchers/query_enhance_dispatcher.py` — 路由到 schema_recall 或 __end__
- [x] 8.3 实现 `graph/dispatchers/schema_recall_dispatcher.py` — 路由到 table_relation 或 __end__
- [x] 8.4 实现 `graph/dispatchers/table_relation_dispatcher.py` — 路由到 feasibility_assessment、__end__ 或自重试（retry count + exception 检测）
- [x] 8.5 实现 `graph/dispatchers/feasibility_dispatcher.py` — 路由到 planner 或 __end__
- [x] 8.6 实现 `graph/dispatchers/plan_executor_dispatcher.py` — 路由到 planner/repair、sql_generate、python_generate、report_generator、human_feedback、__end__
- [x] 8.7 实现 `graph/dispatchers/sql_generate_dispatcher.py` — 路由到自重试、__end__ 或 semantic_consistency
- [x] 8.8 实现 `graph/dispatchers/semantic_consistency_dispatcher.py` — 路由到 sql_generate（fail）或 sql_execute（pass）
- [x] 8.9 实现 `graph/dispatchers/sql_execute_dispatcher.py` — 路由到 sql_generate（retry）或 plan_executor（success）
- [x] 8.10 实现 `graph/dispatchers/python_execute_dispatcher.py` — 路由到 python_analyze、__end__ 或 python_generate（retry）
- [x] 8.11 实现 `graph/dispatchers/human_feedback_dispatcher.py` — 路由到 planner（rejected）、plan_executor（approved）或 __end__（WAIT_FOR_FEEDBACK）

## 9. FastAPI 服务层

- [x] 9.1 创建 `api/main.py` — FastAPI app 初始化，lifespan 管理（启动加载向量存储、Agent schema 初始化、关闭保存）
- [x] 9.2 创建 `api/schemas.py` — Pydantic 请求/响应模型（GraphRequest snake_case, GraphNodeResponse camelCase 别名, TextType enum: JSON/PYTHON/SQL/MARK_DOWN/RESULT_SET/TEXT）
- [x] 9.3 创建 `api/routes/agent.py` — `POST /agent/stream` SSE 端点（构建图 → 执行 → 流式输出 SSE 事件）
- [x] 9.4 实现 `POST /agent/nl2sql` 同步端点（构建图 → invoke → 返回 SQL）
- [x] 9.5 实现 TextType marker 状态机 — 6 种类型（JSON/PYTHON/SQL/MARK_DOWN/RESULT_SET/TEXT）的 start/end 标记检测、剥离、状态转换，含 chunk 缓冲处理跨 chunk 分裂的 marker；注意 JSON/PYTHON/SQL 共享相同 endSign `$$$`，RESULT_SET startSign 为 `$$$result_set`
- [x] 9.6 实现 SSE 事件格式化 — complete/error 事件、空文本过滤
- [x] 9.7 实现 human feedback resume 逻辑 — 通过 `graph.update_state()` + `graph.stream(None, config)` 恢复，含并发 feedback 互斥锁
- [x] 9.8 创建 `api/routes/health.py` — `GET /health` 健康检查
- [x] 9.9 实现 SSE 客户端断连检测 — 取消正在执行的 graph，释放资源
- [x] 9.10 实现配置校验 — 启动时校验 max_sql_retry_count、max_plan_repair_attempts、similarity_threshold 等参数合法性
- [x] 9.11 创建 `api/routes/datasource.py` — 新增供 Java 代理调用的数据源端点：`POST /datasource/test`（连接测试）、`POST /datasource/{id}/tables`（获取表列表）、`POST /datasource/{id}/tables/{table}/columns`（获取列信息）、`POST /datasource/{id}/init-schema`（schema 初始化：表列表 → 列信息 → 文档创建 → 向量化写入）
- [x] 9.12 创建 `api/routes/generate_title.py` — `POST /agent/generate-title` 端点（调用 session_title.py 生成标题）

## 10. 边界条件与错误处理

- [x] 10.1 实现状态键默认值机制 — dispatcher 读取未写入的状态键时返回安全默认值，不抛异常
- [x] 10.2 修复 Python 降级模式可达性 — 重试耗尽时直接设置 python_fallback_mode=true，不抛异常
- [x] 10.3 修复 QueryEnhanceNode 解析失败 — JSON 解析失败时写入默认值而非空 map
- [x] 10.4 ~~NL2SQL-only 早期短路~~ — 经核查 Java 源码，IntentRecognitionDispatcher 不检查 is_only_nl2sql，该标志由 PlannerNode（硬编码计划）和 PlanExecutorNode（路由到 sql_generate）消费，无需额外实现
- [x] 10.5 实现 retry limits 统一配置化 — max_plan_repair_attempts(3)、max_table_relation_retries(3)、max_sql_retry_count(10)、max_python_retry_count(5) 均从配置读取
- [x] 10.6 实现节点错误状态传播 — LLM 调用失败时写入错误状态到 state，而非让异常未捕获
- [x] 10.7 实现 Prompt 模板变量完整性校验 — 渲染时检查所有必需变量已传入，缺失时用空字符串兜底

## 11. 可观测性

- [x] 11.1 创建 `services/observability.py` — Langfuse/OpenTelemetry 集成，OTLP HTTP exporter + BatchSpanProcessor
- [x] 11.2 实现 per-thread token 累积 — accumulate_tokens() + flush to span on completion
- [x] 11.3 实现 span 属性记录 — input/output/agent_id/thread_id/tokens/error
- [x] 11.4 实现 W3C Trace Context 接收 — 从 `traceparent` header 提取 trace_id，创建 child span 关联到 Java 端 trace

## 12. 会话事件系统

- [x] 12.1 创建 `services/session_title.py` — 异步 LLM 标题生成（15s 超时 + 并发控制 + 首条消息 20 字 fallback）
- [x] 12.2 创建 `services/session_event.py` — per-agent SSE sink 管理、2s 心跳、订阅计数、自动清理

## 13. 后台任务

- [x] 13.1 实现知识资源清理定时任务 — 每小时清理 30 分钟前软删除的记录（向量 + 文件），批量 100
- [x] 13.2 实现 Agent 启动初始化 — 服务启动时为已发布 agent 初始化 schema 到向量存储，1s 节流
- [x] 13.3 ~~实现知识 embedding 事件处理~~ — 在新架构中，Java 端直接同步调用 Python `/knowledge/embed` API（见任务组 14），不再使用 Spring 事件机制。Python 端在 API 内部处理 embedding 状态流转

## 14. 知识 Embedding 服务（Python 端）

> **背景**: Java 端移除了 `splitter/` 和 `service/vectorstore/` 包后，知识文档的 embedding 流水线（文本分割 → 向量化 → 写入向量存储）需要在 Python 端实现。Java 端通过 HTTP 调用 Python API。详见 `specs/knowledge-embedding-service/spec.md` 和 `specs/file-storage-bridge/spec.md`。

- [x] 14.1 创建 `api/routes/knowledge.py` — 定义三个端点：`POST /knowledge/embed`、`POST /knowledge/delete-vector`、`POST /knowledge/batch-embed`
- [x] 14.2 创建 `api/schemas.py` 中的 knowledge 相关 Pydantic 模型 — `KnowledgeEmbedRequest`(knowledge_id, agent_id, knowledge_type, content?, file_content?, file_type?, splitter_type?)、`KnowledgeEmbedResponse`(success, error?)、`KnowledgeBatchEmbedRequest`、`KnowledgeBatchEmbedResponse`
- [x] 14.3 实现 `services/knowledge_embedding.py` — 核心 embedding 流水线：接收请求 → 文件内容 Base64 解码 → 选择 TextSplitter → 分割 → 通过 ModelRegistry 获取 embedding 模型 → 向量化 → 写入 VectorStore（带 agent_id, vector_type, knowledge_id 元数据）
- [x] 14.4 实现文件类型文本提取 — txt/md 直接 UTF-8 解码；pdf 使用 PyPDF2；docx 使用 python-docx；不支持的类型返回错误
- [x] 14.5 实现 QA/FAQ 不分割逻辑 — 当 content 为 QA/FAQ 类型（无 file_content）时，跳过文本分割，直接将整条 content 作为单个文档向量化
- [x] 14.6 实现 BusinessKnowledge embedding — 接收拼接的 description+synonyms 文本，向量类型为 BUSINESS_TERM
- [x] 14.7 实现向量删除 — `POST /knowledge/delete-vector` 按 knowledge_id 元数据过滤并删除向量文档（幂等，文档不存在不报错）
- [x] 14.8 实现批量 embedding — `POST /knowledge/batch-embed` 逐条处理，每条独立成功/失败，返回每个条目的结果
- [x] 14.9 在 `db/models.py` 中添加 `AgentKnowledge` 和 `BusinessKnowledge` ORM 模型的 `embedding_status` 和 `error_msg` 字段映射（如果尚未包含）
- [x] 14.10 添加依赖 — `pyproject.toml` 中添加 `pypdf2`(PDF 提取) 和 `python-docx`(DOCX 提取)

## 15. MCP 服务器

- [x] 15.1 创建 `services/mcp_server.py` — 使用 Python MCP SDK（`mcp` 包）实现 MCP 服务器，stdio 传输模式
- [x] 15.2 实现 `listAgents` 工具 — 查询 agent 列表，支持可选 status/keyword 过滤参数
- [x] 15.3 实现 `nl2sql` 工具 — 接收 query + agent_id 参数，构建 LangGraph 图同步执行（invoke），返回生成的 SQL 和执行结果
- [x] 15.4 实现工具注册 — 使用 `@mcp.tool()` 装饰器注册工具，自动生成 JSON schema 描述

## 16. Java 后端改造（在 data-agent-backend/ 中操作，不修改 data-agent-management/）

> **注意**: 以下所有改动都在 `data-agent-backend/` 的 Java 代码中进行。`data-agent-management/` 保持原样作为参照基准。

- [x] 16.1 新增 `AgentServiceClient.java` — HTTP 客户端封装，调用 Python Agent 服务（POST /agent/stream, POST /agent/nl2sql）
- [x] 16.2 新增配置 `agent-service.url` — Python Agent 服务地址（application.yml）
- [x] 16.3 改造 `GraphServiceImpl.java` — `graphStreamProcess()` 改为调用 Python SSE 端点并代理流；`nl2sql()` 改为调用 Python 同步端点
- [x] 16.4 实现 GET→POST 参数转换 — `GraphController` 将 GET query string 参数转换为 POST JSON body，camelCase→snake_case 字段名映射（agentId→agent_id, threadId→thread_id 等）
- [x] 16.5 实现 threadId 自动生成 — 前端未提供 threadId 时生成 UUID.randomUUID().toString()
- [x] 16.6 实现 W3C traceparent header 传递 — `AgentServiceClient` 调用 Python 时携带 `traceparent` header
- [x] 16.7 移除 `workflow/` 包 — 16 个节点类 + 11 个 dispatcher 类
- [x] 16.8 移除 `service/llm/` 包 — LlmService, StreamLlmService, BlockLlmService, LlmServiceFactory
- [x] 16.9 移除 `service/vectorstore/` 包 — AgentVectorStoreService, DynamicFilterService, SimpleVectorStoreInitialization
- [x] 16.10 移除 `service/hybrid/` 包 — HybridRetrievalStrategy, FusionStrategy 及其实现
- [x] 16.11 移除 `service/code/` 包 — CodePoolExecutorService 及三种实现
- [x] 16.12 移除 `service/langfuse/` 包 — LangfuseService, OpenTelemetryConfig
- [x] 16.13 移除 `splitter/` 包 — 5 种文本分割器实现
- [x] 16.14 清理 `DataAgentConfiguration.java` — 移除 StateGraph bean、VectorStore bean、EmbeddingModel proxy、LlmServiceFactory bean、CodeExecutor bean、TextSplitter beans 等
- [x] 16.15 清理 `pom.xml` — 移除不再需要的依赖（spring-ai-alibaba-graph-core, spring-ai-transformers, spring-ai-starter-vector-store-elasticsearch, docker-java 等）
- [x] 16.16 更新 `McpServerService.java` — nl2sql 工具改为调用 Python Agent 服务
- [x] 16.17 改造 `SessionTitleService.java` — 移除对 LlmService 的依赖，改为 HTTP 调用 Python `POST /agent/generate-title` 端点；保留现有的并发控制（ConcurrentHashMap.newKeySet）和 fallback 逻辑（截取前 20 字）
- [x] 16.18 改造 `DatasourceService.testConnection()` — 移除对 `connector/` 包的依赖，改为 HTTP 调用 Python `POST /datasource/test` 端点；Python 端使用 SQLAlchemy 测试连接
- [x] 16.18a 改造 `DatasourceService.getDatasourceTables()` — 改为 HTTP 调用 Python `POST /datasource/{id}/tables` 端点；Python 端使用 SQLAlchemy 获取表列表
- [x] 16.18b 改造 `DatasourceService.getTableColumns()` — 改为 HTTP 调用 Python `POST /datasource/{id}/tables/{table}/columns` 端点；Python 端使用 SQLAlchemy 获取列信息
- [x] 16.18c 改造 `AgentDatasourceServiceImpl.initializeSchemaForAgentWithDatasource()` — 该方法内部调用 `SchemaServiceImpl.schema()`（依赖 connector/），改为 HTTP 调用 Python `POST /datasource/{id}/init-schema` 端点；Python 端执行完整的 schema 初始化（表列表 → 列信息 → 文档创建 → 向量化）
- [x] 16.18d 改造或移除 `AgentStartupInitialization` — 该类依赖 `AgentVectorStoreService.hasDocuments()`（被移除）和 `AgentDatasourceServiceImpl.initializeSchemaForAgentWithDatasource()`（改为调用 Python）。两种方案：(A) 改为调用 Python `GET /health` + `POST /datasource/{id}/init-schema`，(B) 完全移除，由 Python 服务启动时自行初始化（background-tasks spec 已覆盖）
- [x] 16.18e 移除 `service/schema/` 包 — `SchemaServiceImpl` 和 `TableMetadataService` 整体依赖 connector/，无纯 CRUD 方法，必须移除；schema 初始化已改为由 Python 端执行
- [x] 16.18f 改造 `AgentServiceImpl` — 移除对 `AgentVectorStoreService` 的依赖（该依赖用于 agent 删除时清理关联向量）；改为调用 Python `/knowledge/delete-vector` 按 agent_id 批量删除，或在删除 agent 时仅做软删除由 Python 定时任务清理
- [x] 16.18g 改造 `AgentKnowledgeResourceManager` — 移除对 `AgentVectorStoreService` 和 `TextSplitter` 的依赖；向量删除操作改为调用 Python `POST /knowledge/delete-vector`；文本分割不再在 Java 端执行
- [x] 16.18h 改造 `AgentKnowledgeResourceCleanerTask` — 该定时任务清理软删除的知识资源（向量 + 文件）；向量清理改为调用 Python `/knowledge/delete-vector`；文件清理保留 Java 端 `FileStorageService` 逻辑
- [x] 16.18i 移除 `service/knowledge/TextSplitterFactory.java` — 文本分割器工厂（已迁移到 Python `services/text_splitters/`，Java 端不再需要）
- [x] 16.19 改造 `AgentKnowledgeService` embedding 流水线 — `createKnowledge()` 的 embedding 部分改为调用 Python `POST /knowledge/embed`；删除时改为调用 Python `POST /knowledge/delete-vector`；`retryEmbedding()` 重新读取文件并调用 Python
- [x] 16.20 改造 `BusinessKnowledgeService` embedding 流水线 — `addKnowledge()` 和 `refreshAllKnowledgeToVectorStore()` 改为调用 Python `POST /knowledge/embed` 和 `POST /knowledge/batch-embed`；`retryEmbedding()` 同理
- [x] 16.21 扩展 `FileStorageService` — 新增 `readFile(filePath): byte[]` 方法；`LocalFileStorageServiceImpl` 使用 `Files.readAllBytes()`；`OssFileStorageServiceImpl` 使用 OSS SDK `getObject()`
- [x] 16.22 新增 `KnowledgeEmbeddingClient.java` — HTTP 客户端封装，调用 Python knowledge embedding API（embed, delete-vector, batch-embed）
- [x] 16.23 移除 `connector/` 包 — 7 种数据库 accessor + connection pool + DDL（DatasourceController 的连接测试已改为调用 Python）
- [x] 16.24 移除 `service/nl2sql/` 包 — Nl2SqlServiceImpl（所有方法已迁移到 Python `python-nl2sql-utils`，节点内部不再调用 Java 端）
- [x] 16.25 移除 `aop/NodeEntryLoggingAspect.java` — 节点入口日志切面（Python 端已实现等价的日志记录）
- [x] 16.26 移除 `prompt/PromptConstant.java`, `PromptHelper.java`, `PromptLoader.java` — Prompt 工作流工具类（被 workflow 节点使用，节点已移除）。保留 `dto/prompt/` 下的 DTO 类（`PromptConfigDTO`, `IntentRecognitionOutputDTO`, `EvidenceQueryRewriteDTO`, `QueryEnhanceOutputDTO`, `SemanticConsistencyDTO`, `SqlGenerationDTO`）和 `service/prompt/` 下的 `UserPromptService`（纯 CRUD，被 `PromptConfigController` 使用）
- [x] 16.27 移除 `strategy/EnhancedTokenCountBatchingStrategy.java` — 增强批处理策略（Python 端已实现等价的 EnhancedTokenCountBatchingStrategy）
- [x] 16.28 验证编译通过 — 移除所有包后执行 `mvnw clean compile`，修复所有编译错误。重点检查：`DatasourceServiceImpl`（已移除 connector 依赖的 3 个方法）、`AgentServiceImpl`（已移除 AgentVectorStoreService 依赖）、`AgentKnowledgeResourceManager`（已移除向量/分割依赖）、`AgentKnowledgeResourceCleanerTask`、`DataAgentConfiguration`（已清理 bean 定义）、`PromptHelper` 的使用者（确认无保留代码引用）
- [x] 16.29 更新 `application.yml` — 添加 `agent-service.url` 配置项；添加 `agent-service.enabled` 开关（默认 false，开发阶段可切换）

## 17. SQL 工具服务

- [x] 17.1 创建 `services/sql_utils.py` — sql_trim() 函数（去 markdown 代码块包裹，调用 MarkdownParserUtil 等价逻辑）
- [x] 17.2 实现 generate_sql() 的 fix 模式 — 传入已有 SQL + 错误信息时，使用 error-fixer prompt 模板修复
- [x] 17.3 实现 fine_select() 两阶段表筛选 — Phase 1: LLM 从候选表中选择相关表；Phase 2: LLM 验证并精炼选择
- [x] 17.4 实现 perform_semantic_consistency() — LLM 语义一致性审计：组装 SemanticConsistencyDTO，使用 semantic-consistency prompt 模板，审计维度（语义一致性 + 结构正确性），"不通过" 前缀判定失败

## 18. 测试与验证

> **验证策略**: 对同一用户查询，分别通过 `data-agent-management`（原始 Java）和 `data-agent-backend`（重构后）执行，对比 SSE 输出是否一致，确认重构后能力完全一致。

- [x] 18.1 编写 Python 单元测试 — 各节点逻辑、dispatcher 路由、LLM 服务、向量存储、TextType marker 状态机
- [x] 18.2 编写 Python 集成测试 — 完整图执行（mock LLM）、SSE 端点、human feedback resume
- [x] 18.3 编写边界条件测试 — marker 跨 chunk 分裂、并发 feedback、状态键缺失、JSON 解析失败
- [x] 18.4 **对比验证**: 同一查询分别通过 data-agent-management 和 data-agent-backend 执行，对比 SSE 输出一致性
- [x] 18.5 验证 NL2SQL-only 模式（PlannerNode 硬编码计划 → PlanExecutor 路由到 sql_generate）
- [x] 18.6 验证人工反馈流程（approve + reject + max repair + 并发 feedback）
- [x] 18.7 验证多轮对话上下文（含 PlannerNode 输出追踪）
- [x] 18.8 验证 ECharts 图表配置生成
- [x] 18.9 验证知识 embedding 生命周期（创建→embedding→完成/失败）
- [x] 18.10 验证 SSE 断连后资源释放
- [x] 18.11 验证 Python 降级模式可达性（重试耗尽后正常继续）
- [x] 18.12 验证 GET→POST 参数转换和 camelCase SSE 响应字段
- [x] 18.13 验证跨服务 trace_id 传递（Java traceparent → Python child span）
- [x] 18.14 验证 MCP 服务器工具发现和执行（listAgents + nl2sql）
- [x] 18.15 验证知识 embedding 完整流程 — 创建 AgentKnowledge(DOCUMENT) → 文件上传 → Java 调用 Python embed → 向量写入 → 证据召回可检索到
- [x] 18.16 验证知识 embedding 重试 — embedding 失败后点击重试 → 重新读取文件 → 重新调用 Python embed
- [x] 18.17 验证 BusinessKnowledge embedding — 创建业务术语 → Java 调用 Python embed → 向量写入 → 证据召回可检索到
- [x] 18.18 验证 DatasourceController 连接测试 — 创建数据源 → 测试连接 → Java 代理到 Python SQLAlchemy 测试
- [x] 18.19 验证 SessionTitleService — 创建会话 → 发送首条消息 → 标题自动生成（通过 Python 服务）

## 19. 部署与配置

- [x] 19.1 创建 `data-agent-backend/python/Dockerfile` — 基于 Python 3.11 slim，安装依赖，暴露 8000 端口
- [x] 19.2 创建 `data-agent-backend/docker-compose.yml` — 编排 Java(8065) + Python(8000) + MySQL(3306)；Python 依赖 MySQL 健康检查
- [x] 19.3 创建 `data-agent-backend/python/config/settings.yaml` 示例文件 — 包含所有配置项的默认值和注释
- [x] 19.4 创建 `data-agent-backend/.env.example` — 环境变量示例（数据库密码、API key、Langfuse 密钥等）
- [x] 19.5 更新 Java `application.yml` — 添加 `agent-service.url=http://localhost:8000` 和 `agent-service.enabled=false` 配置
- [x] 19.6 编写部署文档 — 说明如何启动 Java + Python 两个服务，配置说明，常见问题
