本文档详细介绍如何将 DataAgent 作为 MCP（Model Context Protocol）服务器集成到支持 MCP 协议的客户端工具中，如 Claude Desktop、Cursor 等 AI 应用。DataAgent 的 MCP 服务器基于 Spring AI 的 MCP Server Boot Starter 实现，遵循标准 MCP 协议，通过 SSE（Server-Sent Events）传输机制对外暴露智能体管理和 NL2SQL 能力。

## 架构概览

在 DataAgent 的整体架构中，MCP 服务器是一个独立的集成入口，与 REST API 和 SSE 流并列的第三种访问方式。MCP 客户端通过 SSE 连接直接调用 `McpServerService` 暴露的工具，无需经过前端界面即可完成自然语言查询和智能体管理。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
  subgraph Clients["MCP 客户端"]
    Claude["Claude Desktop"]
    Cursor["Cursor IDE"]
    Other["其他 MCP Client"]
  end

  subgraph McpLayer["MCP 传输层"]
    SSE["SSE Endpoint<br/>默认: /sse"]
  end

  subgraph DataAgent["DataAgent 后端"]
    McpCfg["McpServerConfig<br/>(ToolCallbackProvider)"]
    McpSvc["McpServerService"]
    AgentMapper["AgentMapper"]
    GraphSvc["GraphServiceImpl"]
    StateGraph["StateGraph 工作流"]
  end

  subgraph Storage["数据存储"]
    AgentDB[("agent 表")]
    BizDB[("业务数据库")]
  end

  Claude --> SSE
  Cursor --> SSE
  Other --> SSE
  SSE --> McpCfg
  McpCfg --> McpSvc
  McpSvc --> AgentMapper
  McpSvc --> GraphSvc
  AgentMapper --> AgentDB
  GraphSvc --> StateGraph
  StateGraph --> BizDB

  classDef client fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef transport fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef service fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;

  class Claude,Cursor,Other client
  class SSE transport
  class McpCfg,McpSvc,AgentMapper,GraphSvc,StateGraph service
  class AgentDB,BizDB data
```

Sources: [ARCHITECTURE.md](docs/ARCHITECTURE.md#L1-L100)

## 核心组件

### 依赖配置

DataAgent 通过在 `pom.xml` 中引入 Spring AI 的 MCP Server WebFlux 启动器来启用 MCP 服务器功能。该依赖自动配置 SSE 传输端点和 MCP 协议处理逻辑。

```xml
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-mcp-server-webflux</artifactId>
</dependency>
```

此依赖由 Spring AI BOM 统一管理版本（当前为 `spring-ai.version: 1.1.0`），无需手动指定版本号。WebFlux 变体意味着 MCP 端点运行在响应式非阻塞架构之上，与 DataAgent 基于 WebFlux 的流式处理架构保持一致。

Sources: [pom.xml](data-agent-management/pom.xml#L37-L39), [pom.xml](pom.xml#L83-L88)

### McpServerConfig 配置类

`McpServerConfig` 是 MCP 服务器的 Spring 配置类，负责将 `McpServerService` 中的工具方法注册为 MCP 工具。配置中使用了自定义的 `@McpServerTool` 注解，这是一个关键的架构设计决策。

```java
@Configuration
public class McpServerConfig {

    @Bean
    @McpServerTool
    public ToolCallbackProvider mcpServerTools(McpServerService mcpServerService) {
        return MethodToolCallbackProvider.builder().toolObjects(mcpServerService).build();
    }
}
```

`@McpServerTool` 注解的引入是为了解决**循环依赖**问题：`ChatClient` 初始化依赖 `ChatModel`，而通过 Spring Boot Starter 装配的 `ChatModel`（如 DashScope）在初始化时会立即扫描所有 `@Tool` 注解的方法，但 DataAgent 的部分工具功能（如 NL2SQL）又间接依赖 `ChatClient`。自定义注解通过延迟加载的方式打破了这一循环。

Sources: [McpServerConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/McpServerConfig.java#L28-L38), [McpServerTool.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/annotation/McpServerTool.java#L22-L27)

### McpServerService 服务类

`McpServerService` 封装了所有对外暴露的 MCP 工具方法，是 MCP 客户端与 DataAgent 后端能力之间的桥梁。该服务通过 Spring 的 `@Tool` 注解标记方法，Spring AI 的 `MethodToolCallbackProvider` 会自动将这些方法转换为符合 MCP 协议的工具定义。

Sources: [McpServerService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/mcp/McpServerService.java#L32-L63)

## 可用工具

DataAgent 目前通过 MCP 协议暴露两个核心工具，分别用于智能体管理和自然语言查询转换。

### 工具一：listAgentsToolCallback — 智能体列表查询

该工具用于查询系统中已创建的智能体列表，支持按状态和关键词进行过滤。MCP 客户端可利用此工具在发起查询前了解可用的智能体及其状态。

**输入参数**：

| 参数 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `agentListRequest.status` | String | 否 | 按智能体状态过滤：`draft`（待发布）、`published`（已发布）、`offline`（已下线） |
| `agentListRequest.keyword` | String | 否 | 按关键词搜索智能体名称、描述或标签 |

**返回结果**：按创建时间降序排列的 `Agent` 对象列表，包含 `id`、`name`、`description`、`status`、`tags` 等字段。

**内部实现**：该工具通过 `AgentMapper.findByConditions()` 方法查询数据库，使用 MyBatis 的动态 SQL 条件拼接，仅在参数非空时添加过滤条件。

**MCP 工具定义**：

```json
{
  "name": "listAgentsToolCallback",
  "description": "查询智能体列表，支持按状态和关键词过滤。可以根据智能体的状态（如已发布PUBLISHED、草稿DRAFT等）进行过滤，也可以通过关键词搜索智能体的名称、描述或标签。返回按创建时间降序排列的智能体列表。",
  "inputSchema": {
    "type": "object",
    "properties": {
      "agentListRequest": {
        "type": "object",
        "properties": {
          "keyword": {
            "type": "string",
            "description": "按关键词搜索智能体名称或描述"
          },
          "status": {
            "type": "string",
            "description": "按状态过滤，例如 '状态：draft-待发布，published-已发布，offline-已下线"
          }
        },
        "required": ["keyword", "status"]
      }
    },
    "required": ["agentListRequest"],
    "additionalProperties": false
  }
}
```

Sources: [McpServerService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/mcp/McpServerService.java#L42-L50), [AgentMapper.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/mapper/AgentMapper.java#L68-L83)

### 工具二：nl2SqlToolCallback — 自然语言转 SQL

该工具是 MCP 集成的核心能力，将用户的自然语言查询描述转换为可执行的 SQL 语句。它内部调用 DataAgent 的 StateGraph 工作流引擎，执行完整的意图识别 → Schema 召回 → SQL 生成流程。

**输入参数**：

| 参数 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `nl2SqlRequest.naturalQuery` | String | 是 | 自然语言查询描述，例如："查询销售额最高的10个产品" |
| `nl2SqlRequest.agentId` | String | 是 | 智能体 ID，指定使用哪个智能体的 Schema 配置进行转换 |

**返回结果**：转换后的 SQL 语句字符串。

**MCP 工具定义**：

```json
{
  "name": "nl2SqlToolCallback",
  "description": "将自然语言查询转换为SQL语句。使用指定的智能体将用户的自然语言查询描述转换为可执行的SQL语句，支持复杂的数据查询需求。",
  "inputSchema": {
    "type": "object",
    "properties": {
      "nl2SqlRequest": {
        "type": "object",
        "properties": {
          "agentId": {
            "type": "string",
            "description": "智能体ID，用于指定使用哪个智能体进行NL2SQL转换"
          },
          "naturalQuery": {
            "type": "string",
            "description": "自然语言查询描述，例如：'查询销售额最高的10个产品'"
          }
        },
        "required": ["agentId", "naturalQuery"]
      }
    },
    "required": ["nl2SqlRequest"],
    "additionalProperties": false
  }
}
```

Sources: [McpServerService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/mcp/McpServerService.java#L52-L62)

## NL2SQL 内部调用流程

当 MCP 客户端调用 `nl2SqlToolCallback` 时，请求会经过以下处理链路：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
  Client["MCP 客户端<br/>调用 nl2SqlToolCallback"] --> McpSvc["McpServerService<br/>nl2SqlToolCallback()"]
  McpSvc --> Assert["参数校验<br/>Assert.hasText()"]
  Assert --> GraphSvc["GraphServiceImpl<br/>nl2sql()"]
  GraphSvc --> CompiledGraph["CompiledGraph.invoke()<br/>IS_ONLY_NL2SQL=true"]
  CompiledGraph --> Intent["IntentRecognitionNode<br/>意图识别"]
  Intent --> Evidence["EvidenceRecallNode<br/>证据召回"]
  Evidence --> Schema["SchemaRecallNode<br/>Schema 召回"]
  Schema --> SQLGen["SqlGenerateNode<br/>SQL 生成"]
  SQLGen --> Result["返回 SQL 字符串"]

  classDef client fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef service fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef workflow fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef result fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;

  class Client client
  class McpSvc,Assert,GraphSvc service
  class CompiledGraph,Intent,Evidence,Schema,SQLGen workflow
  class Result result
```

与前端通过 SSE 流式调用不同，MCP 工具调用采用**同步阻塞模式**（`CompiledGraph.invoke()`），仅返回最终的 SQL 结果字符串，不包含中间节点的流式输出。这简化了 MCP 协议的实现，同时保证了工具调用的原子性。

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L70-L77)

## 端点配置

### 默认端点

MCP 服务器默认使用 SSE 传输协议，端点路径为 `/sse`。以 DataAgent 默认端口 `8065` 计算：

| 协议 | 端点地址 | 说明 |
| :--- | :--- | :--- |
| SSE 传输 | `http://localhost:8065/sse` | MCP 客户端连接地址 |
| MCP 连接 | `http://localhost:8065/mcp/connection` | 用于 MCP Inspector 调试 |

### 自定义端点

可通过 `application.yml` 配置修改 SSE 端点路径：

```yaml
spring:
  ai:
    mcp:
      server:
        sse-endpoint: /custom-mcp-endpoint
```

更多 MCP 服务器配置属性请参考 [Spring AI MCP Server Boot Starter 官方文档](https://springdoc.cn/spring-ai/api/mcp/mcp-server-boot-starter-docs.html#_配置属性)。

Sources: [ADVANCED_FEATURES.md](docs/ADVANCED_FEATURES.md#L74-L101)

## 客户端集成示例

### Claude Desktop 集成

在 Claude Desktop 的配置文件中添加 DataAgent MCP 服务器：

```json
{
  "mcpServers": {
    "dataagent": {
      "url": "http://localhost:8065/sse",
      "transport": "sse"
    }
  }
}
```

### 使用示例

**查询可用智能体**：

```json
{
  "agentListRequest": {
    "keyword": "销售",
    "status": "published"
  }
}
```

**执行 NL2SQL 查询**：

```json
{
  "nl2SqlRequest": {
    "agentId": "agent-123",
    "naturalQuery": "查询过去30天销售额最高的10个产品"
  }
}
```

Sources: [ADVANCED_FEATURES.md](docs/ADVANCED_FEATURES.md#L103-L198)

## 本地调试

使用 MCP Inspector 工具可以方便地测试 MCP 服务器的各项功能：

```bash
npx @modelcontextprotocol/inspector http://localhost:8065/mcp/connection
```

执行该命令后会打开一个基于 Web 的调试界面，可以：

- 查看所有已注册的 MCP 工具及其输入 Schema
- 手动调用工具并查看返回结果
- 检查 MCP 协议的握手过程和消息流
- 验证工具参数校验逻辑

Sources: [ADVANCED_FEATURES.md](docs/ADVANCED_FEATURES.md#L192-L198)

## 扩展 MCP 工具

如需添加新的 MCP 工具，只需在 `McpServerService` 中定义新的方法并使用 `@Tool` 注解标记。Spring AI 的 `MethodToolCallbackProvider` 会自动扫描并注册。

**扩展步骤**：

1. 在 `McpServerService` 中添加新的工具方法
2. 使用 `@Tool` 注解标记方法并提供描述
3. 定义请求参数的 Record 类，使用 `@JsonPropertyDescription` 描述字段
4. 重启应用后新工具自动注册到 MCP 端点

```java
@Tool(description = "工具功能描述")
public String newToolCallback(NewToolRequest request) {
    // 实现逻辑
    return result;
}
```

**注意事项**：

- 工具方法的参数会自动转换为 MCP 的 `inputSchema`，Record 类中的 `@JsonPropertyDescription` 注解会作为参数描述
- 工具方法返回值会被序列化为 JSON 格式返回给 MCP 客户端
- 如果工具内部依赖 LLM（如 NL2SQL），需注意避免循环依赖，必要时使用 `@McpServerTool` 注解延迟加载

Sources: [McpServerService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/mcp/McpServerService.java#L32-L63)

## 下一步

了解 MCP 服务器集成后，建议继续阅读：

- [API 调用指南](20-api-diao-yong-zhi-nan) — 通过 REST API 和 SSE 流式接口直接调用 DataAgent
- [多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan) — 了解 MCP 工具中使用的模型配置机制
- [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji) — 深入理解 NL2SQL 背后的工作流引擎
- [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) — MCP 服务器相关的完整配置选项