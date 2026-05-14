## ADDED Requirements

### Requirement: 会话标题自动生成
系统 SHALL 使用 LLM 异步从第一条用户消息生成会话标题，支持超时和降级。

#### Scenario: 标题生成
- **WHEN** 第一条消息保存到新会话
- **THEN** 异步 LLM 调用生成标题（最多 20 字符），15 秒超时

#### Scenario: 标题降级
- **WHEN** LLM 标题生成失败或超时
- **THEN** 使用用户消息的前 20 个字符作为标题

#### Scenario: 防止重复生成
- **WHEN** 某会话的标题生成已在运行中
- **THEN** 跳过重复生成

### Requirement: 会话 SSE 事件广播
系统 SHALL 通过 per-agent SSE 流广播会话更新事件（标题变更）。

#### Scenario: 标题更新广播
- **WHEN** 会话标题被更新
- **THEN** agent SSE 流的所有订阅者收到更新

### Requirement: SSE 心跳
系统 SHALL 定期发送心跳以防止 SSE 连接超时。

#### Scenario: 心跳间隔
- **WHEN** SSE 客户端已连接
- **THEN** 每 2 秒发送心跳事件以保持连接

### Requirement: 订阅者管理
系统 SHALL 跟踪 per-agent SSE 订阅者计数，断连时自动清理。

#### Scenario: 最后订阅者断连
- **WHEN** agent SSE 流的最后一个订阅者断连
- **THEN** 清理该 agent 的 SSE sink
