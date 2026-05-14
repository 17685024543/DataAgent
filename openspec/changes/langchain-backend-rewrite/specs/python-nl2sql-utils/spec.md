## ADDED Requirements

### Requirement: SQL 清理函数 (sql_trim)
系统 SHALL 提供 `sql_trim()` 函数，清理 LLM 返回的 SQL 中的 markdown 代码块包裹。

#### Scenario: 去除 markdown 代码块
- **WHEN** LLM 返回 `` ```sql\nSELECT * FROM users\n``` ``
- **THEN** `sql_trim()` 提取纯 SQL 文本 `SELECT * FROM users`

#### Scenario: 去除语言标签
- **WHEN** 代码块包含语言标签 `` ```sql ``
- **THEN** 语言标签被去除，仅保留 SQL 内容

#### Scenario: 无包裹的纯 SQL
- **WHEN** LLM 返回的已经是纯 SQL（无 markdown 包裹）
- **THEN** `sql_trim()` 原样返回

#### Scenario: 多行 SQL 保留
- **WHEN** SQL 包含多行和缩进
- **THEN** 保留原始格式，仅去除外层包裹

### Requirement: SQL 生成修复模式 (generate_sql fix mode)
系统 SHALL 支持在 `generate_sql()` 中传入已有 SQL 和错误信息，使用 error-fixer prompt 模板修复 SQL。

#### Scenario: 修复模式调用
- **WHEN** `generate_sql(fix_sql="SELECT * FROM users", error_msg="Table 'users' doesn't exist")` 被调用
- **THEN** 使用 error-fixer prompt 模板，将原始 SQL 和错误信息传入 LLM 生成修复后的 SQL

#### Scenario: 正常生成模式
- **WHEN** `generate_sql()` 不传入 `fix_sql` 参数
- **THEN** 使用正常的 SQL 生成 prompt 模板

#### Scenario: 修复后再次清理
- **WHEN** LLM 在修复模式下返回的 SQL 仍包含 markdown 包裹
- **THEN** 自动调用 `sql_trim()` 清理

### Requirement: 两阶段表粒度筛选 (fine_select)
系统 SHALL 实现 `fine_select()` 函数，通过两阶段 LLM 调用从候选表中筛选相关表。

#### Scenario: 第一阶段粗选
- **WHEN** `fine_select(query, candidate_tables)` 被调用
- **THEN** Phase 1: LLM 从候选表列表中选择与查询相关的表

#### Scenario: 第二阶段验证
- **WHEN** Phase 1 返回选中的表
- **THEN** Phase 2: LLM 验证选中表的完整性，可能补充遗漏的表或移除不相关的表

#### Scenario: 返回筛选后的 SchemaDTO
- **WHEN** 两阶段筛选完成
- **THEN** 返回仅包含相关表和列的 SchemaDTO，过滤掉不相关的表

#### Scenario: 空候选表
- **WHEN** 候选表列表为空
- **THEN** 直接返回空 SchemaDTO，不调用 LLM

#### Scenario: 单表跳过筛选
- **WHEN** 候选表只有一个
- **THEN** 跳过 LLM 筛选，直接返回该表的 SchemaDTO

### Requirement: SQL 重试感知
系统 SHALL 区分 SQL 执行失败和语义校验失败，传递不同的错误上下文给重试。

#### Scenario: 执行失败重试
- **WHEN** SQL 执行报错（如语法错误、表不存在）
- **THEN** 错误信息和原始 SQL 传入 `generate_sql(fix_sql=..., error_msg=...)`

#### Scenario: 语义校验失败重试
- **WHEN** 语义一致性校验不通过
- **THEN** 校验结果（如"查询了不相关的列"）传入 `generate_sql()` 作为上下文

### Requirement: SQL 结果累积记忆
系统 SHALL 将多步 SQL 执行结果累积到 `sql_result_list_memory` 状态键中。

#### Scenario: 结果累积
- **WHEN** 每步 SQL 执行成功
- **THEN** 结果以 `step_N: result` 格式追加到 `sql_result_list_memory`

#### Scenario: 结果传递给报告生成
- **WHEN** 所有 SQL 步骤执行完成
- **THEN** `sql_result_list_memory` 传递给 `report_generator` 节点用于生成报告

### Requirement: 语义一致性校验 (perform_semantic_consistency)
系统 SHALL 通过 LLM 审计验证生成的 SQL 是否准确执行了当前步骤指令，与现有 Java Nl2SqlService.performSemanticConsistency 行为完全一致。

#### Scenario: 校验输入组装
- **WHEN** semantic_consistency 节点调用 `perform_semantic_consistency()`
- **THEN** 组装 SemanticConsistencyDTO 包含：dialect（数据库方言）、sql（待验证 SQL）、execution_description（当前步骤指令）、schema_info（SchemaDTO 格式化文本）、user_query（用户原始查询）、evidence（业务背景信息）

#### Scenario: LLM 审计 prompt 构建
- **WHEN** 执行语义一致性校验
- **THEN** 使用 `semantic-consistency` prompt 模板，注入以下审计维度：
  - **维度 1 — 语义一致性**：SQL 是否查询了当前执行指令要求的表和字段？是否遗漏了要求的 WHERE 条件？GROUP BY 和聚合函数是否符合指令意图？
  - **维度 2 — 结构正确性**：SQL 中的表名和列名是否都能在数据库 Schema 中找到（幻觉检测）？是否使用了符合 dialect 的语法？

#### Scenario: 判定标准 — 不通过
- **WHEN** LLM 审计发现以下任一问题
- **THEN** 返回 "不通过。[具体原因]" 前缀的结果：
  - 查询了 Schema 中不存在的幻觉字段
  - 逻辑与指令或业务参考信息冲突
  - 遗漏了指令中的核心过滤条件（导致数据量暴增）
  - 聚合维度与指令要求不符
  - 存在明显的 SQL 语法错误

#### Scenario: 判定标准 — 通过
- **WHEN** LLM 审计确认以下条件
- **THEN** 返回 "通过"：
  - 逻辑正确，字段存在
  - 包含非核心的排序差异（允许）
  - 包含多余的 ID 列（允许，通常为了后续 Join）
  - 包含符合业务定义的特定过滤条件（即使指令中未详述，但在 Evidence 中有定义）

#### Scenario: 关键约束 — 仅审计当前步骤
- **WHEN** 全局任务复杂但当前步骤指令简单
- **THEN** SQL 只需完成当前执行指令的任务；不因 SQL 没有解决"全局用户问题"而判定不通过

#### Scenario: 通过/不通过判定逻辑
- **WHEN** LLM 返回校验结果
- **THEN** 以 "不通过" 前缀判定为失败（`!result.startsWith("不通过")`）；失败时将校验结果封装为 `SqlRetryDto.semantic(reason)` 传递给 sql_generate 重试
