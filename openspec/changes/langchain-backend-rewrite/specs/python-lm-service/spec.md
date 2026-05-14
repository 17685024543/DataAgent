## ADDED Requirements

### Requirement: OpenAI 兼容聊天模型
系统 SHALL 使用 `langchain-openai.ChatOpenAI` 作为聊天模型实现，通过可配置的 `base_url` 支持任意 OpenAI 兼容 API。

#### Scenario: 从数据库配置创建聊天模型
- **WHEN** 模型注册表从数据库读取活跃的 CHAT 配置
- **THEN** 使用配置中的 `base_url`、`api_key`、`model`、`temperature`、`max_tokens` 创建 `ChatOpenAI` 实例

#### Scenario: 无 API Key 的自定义提供商
- **WHEN** 提供商为 "custom"（如本地 Ollama）
- **THEN** 创建模型时不需要 `api_key`

### Requirement: OpenAI 兼容 embedding 模型
系统 SHALL 使用 `langchain-openai.OpenAIEmbeddings` 作为 embedding 模型实现。

#### Scenario: 从数据库配置创建 embedding 模型
- **WHEN** 模型注册表从数据库读取活跃的 EMBEDDING 配置
- **THEN** 使用配置中的 `base_url`、`api_key`、`model` 创建 `OpenAIEmbeddings` 实例

### Requirement: 模型热替换
系统 SHALL 支持在运行时切换活跃模型，无需重启服务。

#### Scenario: 刷新聊天模型
- **WHEN** 调用 `model_registry.refresh_chat()`
- **THEN** 缓存的聊天模型被清除；下次 `get_chat_model()` 从数据库读取最新配置

#### Scenario: 刷新 embedding 模型
- **WHEN** 调用 `model_registry.refresh_embedding()`
- **THEN** 缓存的 embedding 模型被清除；下次 `get_embedding_model()` 从数据库读取最新配置

### Requirement: 流式 LLM 调用
系统 SHALL 支持通过 `ChatOpenAI.astream()` 逐 token 流式返回 LLM 响应。

#### Scenario: 流式聊天响应
- **WHEN** 节点调用 `llm_service.stream(system_prompt, user_prompt)`
- **THEN** 返回异步生成器，逐 token 产出

### Requirement: 阻塞 LLM 调用
系统 SHALL 支持通过 `ChatOpenAI.ainvoke()` 阻塞式 LLM 调用。

#### Scenario: 阻塞聊天响应
- **WHEN** 节点调用 `llm_service.call(system_prompt, user_prompt)`
- **THEN** 返回完整响应（等待完成后）

### Requirement: HTTP 代理支持
系统 SHALL 支持 HTTP 和 SOCKS 代理配置，包括认证代理。

#### Scenario: 启用代理
- **WHEN** 模型配置有 `proxy_enabled=true` 及 `proxy_host` 和 `proxy_port`
- **THEN** LLM API 调用通过指定代理路由

#### Scenario: 认证代理
- **WHEN** 模型配置有 `proxy_enabled=true` 及 `proxy_username` 和 `proxy_password`
- **THEN** 代理请求包含 Basic 认证凭据

#### Scenario: 代理 URL 构造
- **WHEN** 配置了代理
- **THEN** 代理 URL 构造为 `http://[username:password@]host:port` 并传递给 httpx client

### Requirement: 向量存储 embedding 模型依赖
系统 SHALL 确保向量存储始终通过代理模式引用最新的 embedding 模型，而非直接实例。

#### Scenario: 向量存储的 embedding 代理
- **WHEN** InMemoryVectorStore 初始化
- **THEN** 接收一个 proxy/wrapper，在调用时委托给 `model_registry.get_embedding_model()`，而非在初始化时绑定

#### Scenario: 模型切换无需重建向量存储
- **WHEN** 通过 `model_registry.refresh_embedding()` 切换 embedding 模型
- **THEN** 现有向量存储继续使用新模型进行未来查询；已索引的向量不会被重新 embedding

### Requirement: DummyEmbeddingModel 降级
系统 SHALL 在没有活跃 embedding 配置时提供 dummy embedding 模型降级，返回 dimensions=1536 以满足 VectorStore 初始化，但在实际 embed 调用时抛出异常。

#### Scenario: 无 embedding 配置
- **WHEN** 数据库中没有活跃的 EMBEDDING 配置
- **THEN** 返回 dimensions=1536 的 DummyEmbeddingModel

#### Scenario: Dummy 模型 embed 尝试
- **WHEN** 在 DummyEmbeddingModel 上调用 `embed_query()` 或 `embed_documents()`
- **THEN** 抛出异常，提示未配置 embedding 模型

#### Scenario: 无 embedding 配置时服务启动
- **WHEN** Python Agent 服务启动时没有 embedding 配置
- **THEN** 服务正常启动（不崩溃）；向量搜索操作优雅地返回空结果

### Requirement: 自定义 API 路径覆盖
系统 SHALL 支持自定义 `completionsPath` 和 `embeddingsPath`，适配非标准 API 端点。

#### Scenario: 自定义 completions 路径
- **WHEN** 模型配置有 `completions_path="/v1/chat/completions"`
- **THEN** ChatOpenAI 使用自定义路径而非默认路径

#### Scenario: 自定义 embeddings 路径
- **WHEN** 模型配置有 `embeddings_path="/v1/embeddings"`
- **THEN** OpenAIEmbeddings 使用自定义路径而非默认路径

### Requirement: 流式 token 用量追踪
系统 SHALL 在流式响应中返回 token 使用量，与 Java 端 `OpenAiChatOptions.streamUsage(true)` 一致。

#### Scenario: 流式 token 统计
- **WHEN** ChatOpenAI 以流式模式调用且 `stream_usage=True`
- **THEN** 每个 chunk 包含 token 使用量信息（prompt_tokens, completion_tokens）

### Requirement: 线程安全模型注册表
系统 SHALL 使用线程安全的懒初始化和双重检查锁进行模型缓存。

#### Scenario: 并发访问
- **WHEN** 多个并发请求访问 `get_chat_model()`
- **THEN** 只创建一个模型实例并共享
