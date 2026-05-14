## ADDED Requirements

### Requirement: 多数据库方言支持
系统 SHALL 支持连接 7 种数据库方言：MySQL、PostgreSQL、Oracle、SQL Server、达梦、Hive、H2。

#### Scenario: MySQL 连接
- **WHEN** 数据源配置有 `type=MySQL` 及 host/port/database/credentials
- **THEN** 使用 `mysql+pymysql://` 驱动创建 SQLAlchemy engine

#### Scenario: PostgreSQL 连接
- **WHEN** 数据源配置有 `type=PostgreSQL`
- **THEN** 使用 `postgresql+psycopg2://` 驱动创建 SQLAlchemy engine

### Requirement: 连接测试
系统 SHALL 支持测试数据库连接性并返回成功/失败状态。

#### Scenario: 连接测试成功
- **WHEN** 对有效数据源调用 `test_connection(datasource_id)`
- **THEN** 执行测试查询并返回成功状态

#### Scenario: 连接测试失败
- **WHEN** 连接参数无效
- **THEN** 返回错误信息和失败状态

### Requirement: Schema 元数据提取
系统 SHALL 从连接的数据库中提取表和列的元数据。

#### Scenario: 列出表
- **WHEN** 调用 `list_tables(datasource_id)`
- **THEN** 从数据库 schema 返回表名列表

#### Scenario: 列出列
- **WHEN** 调用 `list_columns(datasource_id, table_name)`
- **THEN** 返回列名、类型、注释和主键信息

### Requirement: SQL 执行
系统 SHALL 对连接的数据库执行 SQL 查询并返回结果集。

#### Scenario: 执行 SELECT 查询
- **WHEN** 调用 `execute_sql(datasource_id, "SELECT * FROM users LIMIT 10")`
- **THEN** 返回结果行和列名

#### Scenario: 查询超时
- **WHEN** SQL 执行超过配置的超时时间
- **THEN** 查询被取消，返回超时错误

### Requirement: 逻辑外键关系支持
系统 SHALL 从数据库读取逻辑外键关系用于表关系分析。

#### Scenario: 获取逻辑关系
- **WHEN** 调用 `get_logical_relations(datasource_id)`
- **THEN** 返回源/目标表/列对及关系类型

### Requirement: Agent 数据源解析
系统 SHALL 通过 agent_datasource 和 datasource 表解析给定 agent 的活跃数据源配置。

#### Scenario: 获取 agent 数据源配置
- **WHEN** 调用 `get_agent_datasource_config(agent_id)`
- **THEN** 查询 `agent_datasource` 表获取活跃记录，再查询 `datasource` 表获取连接详情，返回包含 host/port/database/type/username/password 的配置对象

#### Scenario: 无活跃数据源
- **WHEN** agent 在 `agent_datasource` 表中没有活跃数据源
- **THEN** 返回 None，调用方发出友好的错误消息

### Requirement: SQL 执行限制
系统 SHALL 对 SQL 执行施加可配置的限制。

#### Scenario: 查询超时
- **WHEN** SQL 执行超过 `sql_execution_timeout_seconds`（默认 30）
- **THEN** 查询被取消，返回超时错误

#### Scenario: 最大结果行数
- **WHEN** 结果集超过 `max_result_rows`（默认 1000）
- **THEN** 结果被截断到限制值，带警告标志

#### Scenario: 只读强制
- **WHEN** SQL 语句不是 SELECT（如 INSERT、UPDATE、DELETE、DROP）
- **THEN** 执行被拒绝，返回错误信息

### Requirement: Schema 召回支持
系统 SHALL 支持结合向量搜索和数据库元数据的 schema 召回操作。

#### Scenario: 表文档向量搜索
- **WHEN** 调用 `get_table_documents_by_datasource(datasource_id, query)`
- **THEN** 按 datasource_id 过滤执行表文档的向量相似度搜索，返回匹配文档及表元数据（name、comment、columns）

#### Scenario: 按表名列查询列文档
- **WHEN** 调用 `get_column_documents_by_table_name(datasource_id, table_names)`
- **THEN** 从向量存储中检索指定表的列文档，按 datasource_id 过滤

### Requirement: 数据库访问层 (ORM + Repository)
系统 SHALL 提供 SQLAlchemy ORM 模型和数据访问层，连接与 Java 后端共享的 MySQL `saa_data_agent` 数据库，读取 Agent 工作流所需的配置和业务数据。

#### Scenario: SQLAlchemy 连接配置
- **WHEN** Python Agent 服务启动
- **THEN** 使用 `mysql+pymysql://` 驱动创建 SQLAlchemy engine，连接配置从 `config/settings.yaml` 读取（host/port/database/username/password），连接池大小可配置（默认 5，最大 10）

#### Scenario: ORM 只读模型
- **WHEN** Python 服务需要读取业务数据
- **THEN** 通过 SQLAlchemy ORM 模型访问以下表（只读，不执行 INSERT/UPDATE/DELETE）：Agent、ModelConfig、Datasource、UserPromptConfig、AgentKnowledge、BusinessKnowledge、LogicalRelation、SemanticModel、ChatSession、ChatMessage、AgentDatasource、AgentPresetQuestion、AgentDatasourceTables

#### Scenario: Repository 数据访问方法
- **WHEN** 各节点或服务需要查询数据库
- **THEN** 通过 Repository 层提供以下查询方法：
  - `get_active_model_config(model_type)` — 查询 model_config 表中已激活的 CHAT/EMBEDDING 配置
  - `get_agent_config(agent_id)` — 查询 agent 表获取 agent 详情
  - `get_prompt_config(prompt_type, agent_id)` — 查询 user_prompt_config 表获取已启用的 prompt 优化配置
  - `get_datasource_config(datasource_id)` — 查询 datasource 表获取连接配置
  - `get_agent_datasource(agent_id)` — 查询 agent_datasource 表获取活跃数据源绑定
  - `get_logical_relations(datasource_id, table_names)` — 查询 logical_relation 表获取逻辑外键
  - `get_semantic_models(agent_id, table_names)` — 查询 semantic_model 表获取语义模型
  - `get_agent_knowledge_by_ids(knowledge_ids)` — 按 ID 列表批量查询 agent_knowledge 表
  - `get_business_knowledge_by_ids(knowledge_ids)` — 按 ID 列表批量查询 business_knowledge 表
  - `get_chat_messages(session_id, limit)` — 查询最近 N 条会话消息用于多轮上下文
  - `get_published_agents()` — 查询已发布的 agent 列表（用于启动初始化）

#### Scenario: 数据库不可用降级
- **WHEN** MySQL 连接失败或超时
- **THEN** 返回清晰的错误信息，不静默失败；启动时数据库不可用则服务启动失败并记录错误日志
