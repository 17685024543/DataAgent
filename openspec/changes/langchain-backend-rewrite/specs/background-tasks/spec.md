## ADDED Requirements

### Requirement: Agent 知识资源清理
系统 SHALL 运行每小时定时任务，清理软删除的知识资源（向量和文件）。

#### Scenario: 僵尸数据清理
- **WHEN** 每小时 cron 任务运行
- **THEN** 处理 deleted_at > 30 分钟前且 is_resource_cleaned=0 的 agent_knowledge 记录：删除向量、删除文件、更新状态

#### Scenario: 批量处理
- **WHEN** 清理运行
- **THEN** 每次最多处理 100 条记录；单条记录失败不阻塞其他记录

### Requirement: Agent 启动初始化
系统 SHALL 在服务启动时为已发布的 agent 初始化 schema 到向量存储。

#### Scenario: Schema 初始化
- **WHEN** Python Agent 服务启动
- **THEN** 对每个已发布的 agent，检查 schema 文档是否存在；若不存在，从活跃数据源初始化

#### Scenario: 节流初始化
- **WHEN** 多个 agent 需要初始化
- **THEN** agent 之间休眠 1 秒以减少数据库压力

#### Scenario: Schema 初始化内容
- **WHEN** agent 的 schema 文档需要初始化
- **THEN** 从活跃数据源获取表列表和列信息，创建 TABLE 和 COLUMN 类型的向量文档并写入向量存储

### Requirement: 知识 embedding 事件处理
系统 SHALL 在事务提交后异步处理知识 embedding 事件。

#### Scenario: Embedding 事件
- **WHEN** 新知识文档被创建
- **THEN** 异步事件触发 embedding：状态设为 PROCESSING，向量化，然后设为 COMPLETED 或 FAILED

#### Scenario: 删除事件
- **WHEN** 知识文档被删除
- **THEN** 异步事件触发向量删除、文件删除和清理状态更新
