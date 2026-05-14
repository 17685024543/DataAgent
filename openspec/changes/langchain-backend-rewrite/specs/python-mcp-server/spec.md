## ADDED Requirements

### Requirement: MCP 服务器与两个工具
系统 SHALL 暴露 MCP 服务器，包含两个工具：`listAgents` 和 `nl2sql`，与现有 Java MCP 服务器能力一致。

#### Scenario: listAgents 工具
- **WHEN** MCP 客户端调用 `listAgents` 工具（可选 status/keyword 参数）
- **THEN** 从数据库返回 agent 列表

#### Scenario: nl2sql 工具
- **WHEN** MCP 客户端调用 `nl2sql` 工具（参数 `query` 和 `agent_id`）
- **THEN** 执行完整的 LangGraph 工作流并返回生成的 SQL

### Requirement: MCP 协议合规
系统 SHALL 通过 Python MCP SDK（`mcp` 包）实现 MCP 协议。

#### Scenario: 工具发现
- **WHEN** MCP 客户端连接到服务器
- **THEN** 列出可用工具及其 JSON schema 描述

#### Scenario: 工具执行
- **WHEN** MCP 客户端调用工具
- **THEN** 工具执行并返回结构化结果

### Requirement: MCP 传输层
系统 SHALL 使用 Python MCP SDK 内置的 stdio 传输机制，与 Java 端 `spring-ai-starter-mcp-server-webflux` 的 WebFlux SSE 传输等价。

#### Scenario: stdio 传输模式
- **WHEN** MCP 客户端（如 Claude Desktop）连接到 Python MCP 服务器
- **THEN** 使用 stdio（标准输入/输出）作为传输通道，通过 Python MCP SDK 的 `mcp.run()` 或 `StdioServerTransport` 启动

#### Scenario: 工具注册
- **WHEN** MCP 服务器启动
- **THEN** 使用 `@mcp.tool()` 装饰器注册 `listAgents` 和 `nl2sql` 两个工具，自动生成 JSON schema 描述

#### Scenario: nl2sql 工具执行完整工作流
- **WHEN** MCP 客户端调用 `nl2sql` 工具
- **THEN** 构建 LangGraph 图并同步执行完整工作流（invoke，非 stream），返回生成的 SQL 和执行结果
