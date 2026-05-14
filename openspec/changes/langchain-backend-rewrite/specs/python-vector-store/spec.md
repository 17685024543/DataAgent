## ADDED Requirements

### Requirement: 内存向量存储与文件持久化
系统 SHALL 使用 `langchain_core.vectorstores.InMemoryVectorStore` 作为默认向量存储，支持 pickle 文件持久化。

#### Scenario: 启动加载
- **WHEN** Python Agent 服务启动且 `vector_store.type=simple`
- **THEN** 从配置的文件路径（默认 `./vectorstore/vectorstore.pkl`）加载向量存储

#### Scenario: 关闭保存
- **WHEN** Python Agent 服务关闭
- **THEN** 向量存储状态序列化到配置的文件路径

#### Scenario: 向量数据迁移策略
- **WHEN** 从 Java SimpleVectorStore（JSON 格式）迁移到 Python
- **THEN** 采用重新 embedding 策略（数据库是 source of truth），不迁移旧向量文件

### Requirement: Elasticsearch 向量存储
系统 SHALL 支持 `ElasticsearchStore` 作为可选的向量存储后端。

#### Scenario: ES 向量存储初始化
- **WHEN** 配置 `vector_store.type=elasticsearch`
- **THEN** 使用配置的索引名和连接信息创建 `ElasticsearchStore`

### Requirement: 元数据过滤搜索
系统 SHALL 支持带元数据过滤器的相似度搜索（agentId, vectorType）。

#### Scenario: 带 agent 过滤的搜索
- **WHEN** 调用 `search(agent_id="1", query="sales", vector_type="TABLE")`
- **THEN** 仅返回匹配 `agent_id="1"` 且 `vector_type="TABLE"` 的文档

### Requirement: 文档 CRUD 操作
系统 SHALL 支持向量存储文档的添加、删除和查询操作。

#### Scenario: 添加文档
- **WHEN** 调用 `add_documents(agent_id, documents)`
- **THEN** 文档经过元数据一致性校验后添加到存储

#### Scenario: 按向量类型删除
- **WHEN** 调用 `delete_by_vector_type(agent_id, vector_type)`
- **THEN** 移除匹配 agent 和类型的所有文档

### Requirement: 混合检索与 RRF 融合
系统 SHALL 支持向量相似度和关键词搜索的混合检索，通过 Reciprocal Rank Fusion 融合结果。

#### Scenario: 启用混合搜索
- **WHEN** `enable_hybrid_search=true` 且向量存储类型为 `elasticsearch`
- **THEN** 并行执行向量 + 关键词查询，通过 RRF 融合结果

#### Scenario: 禁用混合搜索
- **WHEN** `enable_hybrid_search=false`
- **THEN** 仅使用向量相似度搜索

### Requirement: 可配置搜索参数
系统 SHALL 支持可配置的 `top_k`、`similarity_threshold`，以及按类型的覆盖值。

#### Scenario: 表 Schema 召回使用较低阈值
- **WHEN** 搜索表 Schema 文档
- **THEN** 使用 `table_similarity_threshold`（默认 0.2）而非默认阈值（0.4）

### Requirement: DynamicFilterService 知识类型感知过滤
系统 SHALL 在向量搜索前查询 MySQL 获取已启用知识文档的 ID，若无有效 ID 则返回 null。

#### Scenario: Agent 知识过滤
- **WHEN** 搜索 AGENT_KNOWLEDGE 类型文档
- **THEN** 查询 agent_knowledge 表获取已召回的知识 ID 并构建过滤器

#### Scenario: 业务术语过滤
- **WHEN** 搜索 BUSINESS_TERM 类型文档
- **THEN** 查询 business_knowledge 表获取已召回的知识 ID 并构建过滤器

#### Scenario: 无有效文档
- **WHEN** agent 没有已召回的知识 ID
- **THEN** 搜索直接返回空结果，不查询向量存储

### Requirement: InMemoryVectorStore 批量删除
系统 SHALL 实现批量删除：循环查询文档（带 top_k 限制）+ 收集 ID + 按 ID 删除 + 去重。

#### Scenario: 大批量删除
- **WHEN** 在 InMemoryVectorStore 上调用 `delete_by_vector_type` 且文档数量大
- **THEN** 按 `batch_del_topk_limit`（默认 5000）分批删除并去重

### Requirement: 添加时元数据校验
系统 SHALL 在添加文档前校验 TABLE/COLUMN 文档必须有 datasourceId，知识文档必须有匹配的 agentId。

#### Scenario: 无效元数据
- **WHEN** 添加没有 datasourceId 的 TABLE 文档
- **THEN** 抛出校验错误

### Requirement: hasDocuments 存在性检查
系统 SHALL 支持轻量级的存在性检查（top_k=1 查询）。

#### Scenario: 检查存在性
- **WHEN** 调用 `has_documents(agent_id)`
- **THEN** 若 agent 有任何文档返回 true，否则返回 false

### Requirement: Embedding Model 代理模式
系统 SHALL 确保向量存储通过代理模式引用最新的 embedding 模型，而非直接绑定实例。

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
