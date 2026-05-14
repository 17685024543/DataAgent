## ADDED Requirements

### Requirement: LangGraph StateGraph 16 节点
系统 SHALL 实现 LangGraph `StateGraph`，包含与现有 Spring AI Alibaba Graph 工作流完全一致的 16 个节点：intent_recognition、evidence_recall、query_enhance、schema_recall、table_relation、feasibility_assessment、planner、plan_executor、sql_generate、sql_execute、semantic_consistency、python_generate、python_execute、python_analyze、report_generator、human_feedback。

#### Scenario: 图构建
- **WHEN** Python Agent 服务启动
- **THEN** 编译 LangGraph `StateGraph`，注册所有 16 个节点及正确的边/dispatcher

#### Scenario: 节点执行顺序与现有后端一致
- **WHEN** 用户查询触发完整分析流程
- **THEN** 节点按与 Java 后端相同的顺序执行：intent → evidence → query_enhance → schema → table_relation → feasibility → planner → plan_executor → (sql/python/report) → result

### Requirement: 条件路由逻辑
系统 SHALL 实现 11 个条件 dispatcher，基于状态路由图执行，与现有 dispatcher 逻辑完全一致。

#### Scenario: NL2SQL-only 模式路由
- **WHEN** 输入状态中 `is_only_nl2sql` 为 `true`
- **THEN** intent_recognition dispatcher 仅基于分类路由（闲聊→END，其他→evidence_recall）；NL2SQL-only 标志由 PlannerNode（硬编码计划）和 PlanExecutorNode（路由到 sql_generate）消费

#### Scenario: SQL 生成重试
- **WHEN** SQL 生成失败且 `sql_generate_count` < 最大重试次数
- **THEN** sql_generate dispatcher 路由回 `sql_generate` 节点

#### Scenario: Python 执行重试与降级
- **WHEN** Python 执行失败且 `python_tries_count` < 最大重试次数
- **THEN** python_execute dispatcher 路由到 `python_analyze` 再回到 `python_generate`
- **WHEN** Python 执行失败且 `python_tries_count` >= 最大重试次数
- **THEN** python_execute dispatcher 启用降级模式并路由到 `plan_executor`

### Requirement: Human-in-the-loop 中断
系统 SHALL 支持在 `human_feedback` 节点前中断图执行，并通过用户反馈恢复。

#### Scenario: 图在人工反馈处暂停
- **WHEN** 图执行到达 `human_feedback` 节点且 `human_review_enabled=true`
- **THEN** 图执行暂停并返回当前状态

#### Scenario: 批准反馈恢复
- **WHEN** 图以 `human_feedback_data.feedback=true` 恢复
- **THEN** `human_feedback` 节点路由到 `plan_executor`

#### Scenario: 拒绝反馈恢复
- **WHEN** 图以 `human_feedback_data.feedback=false` 恢复
- **THEN** `human_feedback` 节点增加 `plan_repair_count` 并路由到 `planner`

#### Scenario: 超过最大修复尝试
- **WHEN** `plan_repair_count` 超过 3（可配置）
- **THEN** 图终止并报错

### Requirement: 状态 Schema 兼容性
系统 SHALL 定义 `DataAgentState` TypedDict，包含与现有 Java `Constant.java` 定义匹配的 30+ 个状态键。

#### Scenario: 所有状态键存在
- **WHEN** 图执行任何节点
- **THEN** `Constant.java` 中定义的所有状态键都可通过 state dict 访问

#### Scenario: 状态键默认值
- **WHEN** dispatcher 读取未写入的状态键（如节点失败时）
- **THEN** 返回安全默认值而非抛出异常

### Requirement: 多轮对话上下文管理
系统 SHALL 维护多轮对话历史（滑动窗口），注入到后续查询的 prompt 中。

#### Scenario: 从会话消息构建上下文
- **WHEN** 新查询到达且 `thread_id` 有历史消息
- **THEN** 从最近的会话消息构建 `multi_turn_context` 并传递给节点

#### Scenario: 计划拒绝时上下文重置
- **WHEN** 人工反馈拒绝计划
- **THEN** 回退最后一轮对话后重建上下文

### Requirement: 证据查询重写
系统 SHALL 在 evidence_recall 节点中，向量检索前调用 LLM 将用户查询重写为独立查询。

#### Scenario: 查询重写
- **WHEN** evidence_recall 节点执行且存在 multi_turn_context
- **THEN** LLM 将查询重写为自包含的，然后使用重写后的查询进行向量搜索

### Requirement: QA/FAQ 类型知识 DB 回填
系统 SHALL 在向量搜索后，对 QA/FAQ 知识类型从 MySQL 获取完整知识内容。

#### Scenario: QA 知识回填
- **WHEN** 向量搜索返回 `vector_type=AGENT_KNOWLEDGE` 且源知识类型为 QA/FAQ
- **THEN** 系统通过 `knowledgeId` 元数据从 MySQL 获取完整的 `AgentKnowledge` 实体以获取答案内容

#### Scenario: 100 字摘要截断
- **WHEN** 回填的知识内容超过 100 字
- **THEN** 截断到 100 字并添加省略号

### Requirement: 两阶段证据检索
系统 SHALL 分别检索 BUSINESS_TERM 和 AGENT_KNOWLEDGE 向量类型，然后合并结果。

#### Scenario: 双类型检索
- **WHEN** evidence_recall 节点执行
- **THEN** 执行两次独立的向量搜索（BUSINESS_TERM + AGENT_KNOWLEDGE）并合并结果

### Requirement: 逻辑外键合并
系统 SHALL 从 MySQL 获取 LogicalRelation 实体，合并到 table_relation 节点的 schema 外键列表中。

#### Scenario: 逻辑关系注入
- **WHEN** table_relation 节点有已召回的表名
- **THEN** 从 MySQL 获取匹配这些表的 LogicalRelation 记录并合并到 schema

### Requirement: 语义模型注入到计划器
系统 SHALL 按 agent ID 和选中的表名查询 SemanticModel 实体，将语义模型 prompt 注入到计划器。

#### Scenario: 语义模型 prompt
- **WHEN** table_relation 节点完成并选中了表
- **THEN** 查询 SemanticModel 记录，其 promptInfo 拼接成语义模型 prompt 存储到状态中

### Requirement: BeanOutputConverter 等价逻辑
系统 SHALL 为需要结构化输出的节点（intent_recognition、query_enhance、evidence_query_rewrite、planner）在 prompt 中注入 JSON schema 格式指令。

#### Scenario: 结构化输出格式注入
- **WHEN** intent_recognition 节点构建 prompt
- **THEN** 追加 IntentRecognitionOutputDTO 的 JSON schema 指令，引导 LLM 输出有效 JSON

### Requirement: NL2SQL-only 硬编码计划
系统 SHALL 在 is_only_nl2sql 为 true 时返回硬编码的 NL2SQL 计划，不调用 LLM。

#### Scenario: NL2SQL-only 计划
- **WHEN** planner 节点收到 is_only_nl2sql=true
- **THEN** 返回预构建的单步 SQL 计划，不调用 LLM

### Requirement: 带用户反馈注入的计划修复
系统 SHALL 将之前被拒绝的计划和用户反馈内容注入到 planner prompt 中用于重新生成。

#### Scenario: 计划修复
- **WHEN** planner 节点的 state 中有 plan_validation_error
- **THEN** 之前的计划和反馈包含在 prompt 中，让 LLM 生成修订计划

### Requirement: SQL 重试策略区分
系统 SHALL 区分 SQL 执行失败和语义校验失败，传递适当的错误上下文给重试。

#### Scenario: 执行失败重试
- **WHEN** sql_execute 失败
- **THEN** 错误信息和原始 SQL 传递给 sql_generate 重试

#### Scenario: 语义校验失败重试
- **WHEN** semantic_consistency 检查不通过
- **THEN** 校验结果传递给 sql_generate 重试

### Requirement: Python 降级/回退模式
系统 SHALL 在 Python 执行超过最大重试次数时进入降级模式，以固定错误信息继续流程。

#### Scenario: 降级激活
- **WHEN** python_tries_count >= 最大重试次数
- **THEN** python_fallback_mode 设为 true，python_execute 返回固定错误信息，流程继续

#### Scenario: 分析节点中的降级
- **WHEN** python_analyze 节点检测到 python_fallback_mode=true
- **THEN** 返回固定的降级消息，不调用 LLM

#### Scenario: 降级模式可达性
- **WHEN** 重试耗尽
- **THEN** python_fallback_mode MUST 被设为 true（不是抛出异常），流程继续到 python_analyze

### Requirement: SQL 结果图表配置生成
系统 SHALL 可选地调用 LLM 从 SQL 结果数据生成 ECharts 可视化配置。

#### Scenario: 图表配置生成
- **WHEN** sql_execute 完成且有结果数据且 enable_sql_result_chart=true
- **THEN** LLM 从结果生成 DisplayStyleBO（图表类型、标题、x 轴、y 轴），结果以 `$$result_set` markers 包裹

### Requirement: UserPromptConfig 优化注入
系统 SHALL 从 user_prompt_config 表加载 per-agent 优化配置，注入到 report_generator prompt。

#### Scenario: 优化注入
- **WHEN** report_generator 节点执行
- **THEN** 加载 type="report-generator" 且匹配 agent 的已启用 UserPromptConfig 记录，作为 optimization_section 注入

### Requirement: TextType marker 协议
系统 SHALL 在流式输出中嵌入内容类型 marker，向 SSE 层发出内容转换信号。

#### Scenario: SQL marker 嵌入
- **WHEN** sql_generate 节点流式输出
- **THEN** 输出以 `$$sql` ... `$$` markers 包裹

#### Scenario: Python marker 嵌入
- **WHEN** python_generate 节点流式输出
- **THEN** 输出以 `$$python` ... `$$` markers 包裹

#### Scenario: 报告 marker 嵌入
- **WHEN** report_generator 节点流式输出
- **THEN** 输出以 `$$markdown-report` ... `$$/markdown-report` markers 包裹

### Requirement: 最大 SQL 重试次数强制
系统 SHALL 强制可配置的 SQL 生成最大重试次数（默认 10），超过时终止并报错。

#### Scenario: 超过最大重试
- **WHEN** sql_generate_count >= max_sql_retry_count
- **THEN** 节点输出详细错误信息，流程结束

### Requirement: SSE 断连检测
系统 SHALL 检测客户端断连并停止图执行，避免浪费 LLM token。

#### Scenario: 流式中断连
- **WHEN** SSE 客户端在图执行期间断连
- **THEN** 图执行被取消，资源被清理

### Requirement: QueryEnhanceNode 错误传播
系统 SHALL 传播 query_enhance 节点的错误，而非返回空 map 导致下游 dispatcher 崩溃。

#### Scenario: JSON 解析失败
- **WHEN** query_enhance LLM 输出无法解析为 JSON
- **THEN** 节点向 state 写入默认/回退值并记录错误，NOT 空 map

### Requirement: NL2SQL-only 完整流水线与硬编码计划
NL2SQL-only 模式下，完整流水线 SHALL 执行（intent→evidence→schema→table_relation→feasibility→planner），但 PlannerNode 返回硬编码的单步 SQL 计划而不调用 LLM。PlanExecutor 然后直接路由到 sql_generate。

#### Scenario: NL2SQL-only 计划器快捷方式
- **WHEN** is_only_nl2sql 为 true 且 planner 节点执行
- **THEN** planner 返回预构建的单步 SQL 计划，不调用 LLM

#### Scenario: NL2SQL-only 计划执行器路由
- **WHEN** plan_executor 收到单步 SQL 计划且 is_only_nl2sql=true
- **THEN** 直接路由到 sql_generate，跳过 human_feedback 和其他节点

### Requirement: TextType marker chunk 缓冲
系统 SHALL 缓冲流式 chunk 以检测可能被分割到 chunk 边界的 marker。

#### Scenario: 分割 marker 检测
- **WHEN** marker（如 `$$sql`）被分割到两个 chunk 中（`$$` + `$sql`）
- **THEN** 缓冲区检测到完整 marker 并剥离，不向前端发送原始 marker 文本

### Requirement: 并发 feedback 保护
系统 SHALL 使用互斥锁防止同一 thread 的重复图执行。

#### Scenario: 重复 feedback 防护
- **WHEN** 两个 feedback 请求同时到达同一 thread_id
- **THEN** 只处理一个；第二个返回错误或等待

### Requirement: 状态键默认值
系统 SHALL 为所有状态键提供安全默认值，防止节点失败写入状态时崩溃。

#### Scenario: 缺失状态键
- **WHEN** dispatcher 读取从未写入的状态键（如因节点失败）
- **THEN** 返回安全默认值而非抛出异常

### Requirement: 硬编码重试限制配置化
系统 SHALL 将所有重试限制配置化：max_plan_repair_attempts（默认 3）、max_table_relation_retries（默认 3）、max_sql_retry_count（默认 10）、max_python_retry_count（默认 5）。

#### Scenario: 可配置限制
- **WHEN** 配置指定 max_plan_repair_attempts=5
- **THEN** human_feedback 节点允许最多 5 次修复尝试

### Requirement: SQL 工具函数
系统 SHALL 提供被多个节点使用的独立 SQL 工具函数。

#### Scenario: SQL 清理（markdown 剥离）
- **WHEN** LLM 返回以 markdown 代码块包裹的 SQL（如 `` ```sql\nSELECT ...\n``` ``）
- **THEN** `sql_trim()` 使用 markdown 解析器提取纯 SQL 文本，去除代码围栏和语言标签

#### Scenario: SQL 生成修复模式
- **WHEN** 调用 `generate_sql()` 时传入已有 SQL 和错误信息
- **THEN** 使用 error-fixer prompt 模板修复 SQL 而非从头生成

#### Scenario: 两阶段表粒度筛选
- **WHEN** table_relation 节点调用 `fine_select()` 并传入候选表
- **THEN** Phase 1: LLM 从候选表中选择相关表；Phase 2: LLM 验证并精炼选择。返回仅包含相关表和列的 SchemaDTO

### Requirement: Planner 输出追踪用于多轮对话上下文
系统 SHALL 在多轮上下文管理器中追踪 Planner 节点的流式输出，用于后续对话轮次。

#### Scenario: Planner chunk 累积
- **WHEN** PlannerNode 流式输出 token
- **THEN** 每个 chunk 通过 `append_planner_chunk(thread_id, chunk)` 追加到多轮上下文管理器

#### Scenario: 轮次生命周期管理
- **WHEN** 图执行开始
- **THEN** 调用 `begin_turn(thread_id)`；完成时调用 `finish_turn(thread_id)`；计划拒绝时调用 `restart_last_turn(thread_id)`

### Requirement: SQL 执行限制
系统 SHALL 对 SQL 执行施加可配置的限制以防止资源耗尽。

#### Scenario: 查询超时
- **WHEN** SQL 执行超过 `sql_execution_timeout`（默认 30 秒）
- **THEN** 查询被取消，返回超时错误

#### Scenario: 最大结果行数
- **WHEN** SQL 结果超过 `max_result_rows`（默认 1000）
- **THEN** 结果被截断到限制值，响应中包含警告

#### Scenario: LLM 结果集截断
- **WHEN** SQL 结果传递给下游 LLM 节点（如 report_generator）
- **THEN** 仅包含前 N 行（可配置，默认 5）作为样本数据；完整结果单独存储

### Requirement: Agent 数据源解析
系统 SHALL 通过 agent_datasource 关系解析 agent 的活跃数据源。

#### Scenario: 获取 agent 数据源配置
- **WHEN** 调用 `get_agent_datasource_config(agent_id)`
- **THEN** 查询 `agent_datasource` 表获取活跃数据源，再查询 `datasource` 表获取连接详情，返回等价于 DbConfigBO 的对象（host/port/database/type/credentials）

#### Scenario: 无活跃数据源
- **WHEN** agent 没有配置活跃数据源
- **THEN** 返回 None/null，schema_recall 节点向用户发出友好的错误消息

### Requirement: 节点错误状态传播
系统 SHALL 在 LLM 调用失败时将错误状态写入 state，而非让异常未捕获。

#### Scenario: LLM 调用失败
- **WHEN** 节点的 LLM 调用抛出异常
- **THEN** 节点捕获异常，向 state 写入错误信息，dispatcher 检测到错误后路由到适当处理（重试或终止）

### Requirement: 统一 Prompt 管理系统
系统 SHALL 提供统一的 prompt 模板加载、渲染和优化注入机制，与现有 Java PromptConstant/PromptHelper/PromptLoader 能力完全一致。

#### Scenario: Prompt 模板文件加载
- **WHEN** Python Agent 服务启动
- **THEN** 从 `prompts/*.txt` 目录加载全部 17 个 prompt 模板文件到内存缓存（ConcurrentHashMap 等价），模板文件列表：intent-recognition、evidence-query-rewrite、agent-knowledge、query-enhancement、feasibility-assessment、mix-selector、semantic-consistency、new-sql-generate、planner、report-generator-plain、sql-error-fixer、python-generator、python-analyze、business-knowledge、semantic-model、json-fix、data-view-analyze

#### Scenario: 模板变量渲染
- **WHEN** 节点构建 prompt 时
- **THEN** 使用 `{{variable}}` 占位符语法渲染模板，所有必需变量必须传入；缺失变量用空字符串兜底，不抛异常

#### Scenario: Schema 信息格式化
- **WHEN** 多个节点需要 schema 信息（semantic_consistency、sql_generate、table_relation 等）
- **THEN** 使用 `build_mix_mac_sql_db_prompt(schemaDTO, withColumnType)` 格式化 SchemaDTO 为文本：DB_ID 行 + 每表的 Table/Column 结构 + Foreign keys 段

#### Scenario: BeanOutputConverter JSON Schema 注入
- **WHEN** intent_recognition、query_enhance、evidence_query_rewrite、planner 节点构建 prompt
- **THEN** 在 prompt 末尾追加对应 DTO 的 JSON schema 格式指令（如 IntentRecognitionOutputDTO、QueryEnhanceOutputDTO、Plan），引导 LLM 输出有效 JSON

#### Scenario: UserPromptConfig 优化注入
- **WHEN** report_generator 节点执行
- **THEN** 查询 `user_prompt_config` 表中 type="report-generator"、匹配 agent_id、已启用的记录，将 optimization 字段作为 optimization_section 注入到 report-generator-plain 模板中

#### Scenario: Prompt 模板缓存失效
- **WHEN** 管理端通过 PromptConfigController 修改 prompt 模板配置
- **THEN** Python 端在下次使用该模板时从数据库重新加载最新配置（不使用 TTL 自动过期，依赖 MySQL READ COMMITTED 事务隔离）

### Requirement: 节点执行日志
系统 SHALL 在每个节点执行入口记录 INFO 级别日志，与现有 Java NodeEntryLoggingAspect 行为一致。

#### Scenario: 节点入口日志
- **WHEN** 任何工作流节点开始执行
- **THEN** 输出 INFO 日志，包含节点类名（如 IntentRecognitionNode、EvidenceRecallNode 等，使用 Java 类简单名格式）和 thread_id
