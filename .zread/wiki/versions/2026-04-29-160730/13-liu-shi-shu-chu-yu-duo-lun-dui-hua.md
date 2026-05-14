本文档深入解析 DataAgent 的流式输出机制与多轮对话架构，涵盖 Server-Sent Events (SSE) 通信协议、会话状态管理、多轮上下文构建以及人类反馈交互流程。

## 整体架构概览

DataAgent 的流式输出与多轮对话系统由前端和后端协同工作，形成完整的实时通信闭环。系统采用 **SSE (Server-Sent Events)** 作为核心通信协议，实现服务端向客户端的单向流式数据推送。

```mermaid
graph TB
    subgraph 前端
        A[AgentRun.vue] -->|发送请求| B[GraphService]
        B -->|EventSource| C["/api/stream/search"]
        D[ChatSessionSidebar] -->|EventSource| E["/api/agent/{id}/sessions/stream"]
        F[sessionStateManager] -->|管理运行状态| A
        G[ChatService] -->|REST API| H["/api/sessions/..."]
    end
    
    subgraph 后端
        C --> I[GraphController]
        I -->|Sinks.Many| J[GraphServiceImpl]
        J -->|compiledGraph.stream| K[StateGraph 工作流]
        K -->|StreamingOutput| J
        J -->|ServerSentEvent| I
        E --> L[SessionEventController]
        L --> M[SessionEventPublisher]
        H --> N[ChatController]
        N --> O[ChatSessionService]
        N --> P[ChatMessageService]
        J --> Q[MultiTurnContextManager]
    end
    
    style A fill:#e1f5fe
    style J fill:#fff3e0
    style Q fill:#e8f5e9
```

Sources: [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L45-L95), [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L1-L346), [graph.ts](data-agent-frontend/src/services/graph.ts#L1-L128)

## 流式输出机制

### SSE 通信协议

流式输出的核心是 **Server-Sent Events (SSE)**，这是一种基于 HTTP 的单向推送技术，允许服务端持续向客户端发送事件流。与 WebSocket 不同，SSE 是单向的（仅服务端到客户端），天然支持自动重连，且实现更为简洁。

**后端 SSE 端点**：`GET /api/stream/search`

该端点接收以下参数：

| 参数名 | 类型 | 必填 | 说明 |
|--------|------|------|------|
| `agentId` | String | 是 | 智能体 ID |
| `threadId` | String | 否 | 会话线程 ID，首次请求由服务端生成 |
| `query` | String | 是 | 用户输入的自然语言查询 |
| `humanFeedback` | boolean | 否 | 是否启用人类反馈模式 |
| `humanFeedbackContent` | String | 否 | 人类反馈内容 |
| `rejectedPlan` | boolean | 否 | 是否拒绝计划 |
| `nl2sqlOnly` | boolean | 否 | 是否仅执行 NL2SQL |

Sources: [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L50-L75)

### 前端 EventSource 客户端

前端通过 `GraphService.streamSearch()` 方法建立 SSE 连接，该方法返回一个关闭函数，允许外部主动断开连接：

```typescript
// 建立流式连接
const closeStream = await GraphService.streamSearch(
  request,
  (response: GraphNodeResponse) => { /* 处理消息 */ },
  (error: Error) => { /* 处理错误 */ },
  () => { /* 处理完成 */ }
);
```

`GraphService` 内部创建 `EventSource` 实例，并监听三种事件类型：

1. **默认消息事件** (`onmessage`)：接收 `GraphNodeResponse` 数据
2. **完成事件** (`complete`)：标记流式处理结束
3. **错误事件** (`onerror`)：处理连接异常

Sources: [graph.ts](data-agent-frontend/src/services/graph.ts#L60-L128)

### 后端响应流构建

后端使用 Reactor 的 `Sinks.Many` 构建响应流。每个请求创建独立的 `Sink`，通过 `compiledGraph.stream()` 获取工作流节点的输出流，然后将输出转换为 `ServerSentEvent` 推送给客户端：

```mermaid
sequenceDiagram
    participant Client as 前端客户端
    participant Controller as GraphController
    participant Service as GraphServiceImpl
    participant Graph as StateGraph
    participant Context as StreamContext

    Client->>Controller: GET /api/stream/search
    Controller->>Service: graphStreamProcess(sink, request)
    Service->>Context: 创建 StreamContext
    Service->>Graph: compiledGraph.stream(state)
    
    loop 每个工作流节点输出
        Graph-->>Service: StreamingOutput (chunk)
        Service->>Context: appendOutput(chunk)
        Service->>Controller: sink.tryEmitNext(ServerSentEvent)
        Controller-->>Client: SSE data: GraphNodeResponse
    end
    
    Graph-->>Service: 流完成
    Service->>Context: cleanup()
    Controller-->>Client: SSE event: complete
```

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L100-L150), [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L75-L95)

### 流式数据类型 (TextType)

流式传输的数据携带 `TextType` 标识，前端根据类型进行差异化渲染：

| TextType | 起始标记 | 结束标记 | 说明 |
|----------|----------|----------|------|
| `TEXT` | 无 | 无 | 纯文本，直接显示 |
| `JSON` | `$$$json` | `$$$` | JSON 数据块 |
| `PYTHON` | `$$$python` | `$$$` | Python 代码块 |
| `SQL` | `$$$sql` | `$$$` | SQL 代码块 |
| `HTML` | 无特殊标记 | 无特殊标记 | HTML 片段，累积报告 |
| `MARK_DOWN` | `$$$markdown-report` | `$$$/markdown-report` | Markdown 报告 |
| `RESULT_SET` | `$$$result_set` | `$$$` | SQL 查询结果集 |

类型标记由 LLM 输出时注入，后端通过 `TextType.getTypeByStratSign()` 和 `TextType.getType()` 方法进行识别和切换。标记符号本身不会传递给前端。

Sources: [TextType.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/TextType.java#L1-L68), [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L270-L320)

### 前端流式渲染逻辑

`AgentRun.vue` 中的 `sendGraphRequest` 函数负责处理流式响应。核心逻辑如下：

1. **节点分组**：相同 `nodeName` 的响应聚合为一个 `GraphNodeResponse[]` 数组
2. **报告累积**：`HTML` 和 `MARK_DOWN` 类型的内容会累积存储，在流结束时统一保存
3. **结果集处理**：`RESULT_SET` 类型使用独立的 `ResultSetDisplay` 组件渲染
4. **代码高亮**：`JSON`、`PYTHON`、`SQL` 类型使用 `highlight.js` 进行语法高亮

```typescript
// 节点分组逻辑
const isNewNode = currentNodeName === null || response.nodeName !== currentNodeName;
if (isNewNode) {
  // 保存上一个节点的消息
  saveNodeMessage(sessionState.nodeBlocks[currentBlockIndex]);
  // 创建新的节点块
  sessionState.nodeBlocks.push([newBlock]);
  currentBlockIndex = sessionState.nodeBlocks.length - 1;
  currentNodeName = response.nodeName;
} else {
  // 继续当前节点的内容
  sessionState.nodeBlocks[currentBlockIndex].push(newBlock);
}
```

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L600-L800)

### 心跳保活机制

SSE 连接容易因网络问题中断。系统在会话事件流中实现了心跳机制，每 2 秒发送一次空注释作为心跳包，保持连接活跃：

```java
Flux<ServerSentEvent<SessionUpdateEvent>> heartbeat = Flux.interval(Duration.ofSeconds(2))
    .map(i -> ServerSentEvent.<SessionUpdateEvent>builder().comment("heartbeat").build());
```

前端在连接异常时自动重连，间隔 3 秒：

```typescript
source.onerror = error => {
    source.close();
    if (isComponentActive) {
        reconnectTimer = window.setTimeout(() => connectSessionStream(), 3000);
    }
};
```

Sources: [SessionEventPublisher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/chat/SessionEventPublisher.java#L40-L45), [ChatSessionSidebar.vue](data-agent-frontend/src/components/run/ChatSessionSidebar.vue#L225-L240)

## 多轮对话架构

### 会话生命周期管理

DataAgent 的会话管理遵循完整的 CRUD 模型，每个会话由 UUID 标识，归属特定 Agent。

```mermaid
stateDiagram-v2
    [*] --> Active: 创建会话
    Active --> Active: 发送消息/接收响应
    Active --> Active: 置顶/重命名
    Active --> Deleted: 删除会话
    
    state Active {
        [*] --> Idle: 空闲
        Idle --> Streaming: 发送请求
        Streaming --> Idle: 流完成
        Streaming --> Feedback: 需要人类反馈
        Feedback --> Streaming: 提交反馈
        Streaming --> Stopped: 用户中断
        Stopped --> Idle: 保存已接收内容
    }
```

**会话状态数据结构**：

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | String (UUID) | 会话唯一标识 |
| `agentId` | Integer | 所属智能体 ID |
| `title` | String | 会话标题（可自动生成） |
| `status` | String | 状态：active/archived/deleted |
| `isPinned` | Boolean | 是否置顶 |
| `userId` | Long | 用户 ID |
| `createTime` | LocalDateTime | 创建时间 |
| `updateTime` | LocalDateTime | 最后更新时间 |

Sources: [ChatSession.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/ChatSession.java#L1-L60), [ChatController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ChatController.java#L50-L90)

### 会话运行时状态管理

前端通过 `sessionStateManager` 管理每个会话的运行时状态，实现会话隔离：

```typescript
interface SessionRuntimeState {
  isStreaming: boolean;           // 是否正在流式传输
  nodeBlocks: GraphNodeResponse[][]; // 节点输出块
  closeStream: (() => void) | null;  // 关闭流的函数
  lastRequest: GraphRequest | null;  // 最后一次请求
  htmlReportContent: string;     // HTML 报告内容
  htmlReportSize: number;        // HTML 报告大小
  markdownReportContent: string; // Markdown 报告内容
}
```

关键设计：当用户切换会话时，当前会话的运行状态会被保存到 `sessionStates` Map 中，切换回来时恢复状态。这确保了多个会话可以同时运行，互不干扰。

Sources: [sessionStateManager.ts](data-agent-frontend/src/services/sessionStateManager.ts#L1-L118)

### 多轮上下文构建 (MultiTurnContextManager)

`MultiTurnContextManager` 是多轮对话的核心组件，负责维护每个线程的对话历史，为后续轮次的 LLM 推理提供上下文信息。

**上下文数据结构**：

```java
// 每轮对话记录
record ConversationTurn(String userQuestion, String plan) {}

// 每个线程维护一个双端队列
Map<String, Deque<ConversationTurn>> history;
```

**生命周期管理**：

1. **`beginTurn(threadId, question)`**：开始新轮次，记录用户问题
2. **`appendPlannerChunk(threadId, chunk)`**：累积 Planner 节点的输出
3. **`finishTurn(threadId)`**：完成轮次，将问题和计划存入历史
4. **`restartLastTurn(threadId)`**：人类反馈拒绝计划时，回退上一轮

**上下文注入**：`buildContext(threadId)` 将历史对话格式化为字符串，注入到 Prompt 中：

```
用户: 查询本月销售额
AI计划: 1. 从订单表查询本月数据 2. 按类别汇总...
用户: 按区域细分
AI计划: 1. 在上一步基础上增加区域维度...
```

**配置参数**：

| 参数 | 配置键 | 默认值 | 说明 |
|------|--------|--------|------|
| 最大历史轮数 | `spring.ai.alibaba.data-agent.maxturnhistory` | 5 | 保留的对话轮数上限 |
| 计划最大长度 | `spring.ai.alibaba.data-agent.maxplanlength` | 2000 | 单次计划的字符数上限 |

Sources: [MultiTurnContextManager.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/Context/MultiTurnContextManager.java#L1-L158), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L50-L55)

### 会话标题自动生成

首次发送消息时，系统通过 LLM 自动生成会话标题，并通过 SSE 推送到前端实时更新：

```mermaid
sequenceDiagram
    participant User as 用户
    participant Frontend as 前端
    participant Backend as 后端
    participant LLM as LLM服务
    participant SSE as SSE事件流

    User->>Frontend: 发送第一条消息
    Frontend->>Backend: POST /sessions/{id}/messages
    Backend->>Backend: 保存消息
    Backend->>LLM: 异步生成标题
    LLM-->>Backend: 返回标题（≤20字）
    Backend->>Backend: 更新会话标题
    Backend->>SSE: publishTitleUpdated(event)
    SSE-->>Frontend: title-updated 事件
    Frontend->>Frontend: 更新侧边栏标题
```

标题生成使用独立的系统提示词：

```
你是一名对话助手，请根据用户的第一条输入生成不超过20个字的会话标题。
使用中文输出，避免使用标点或引号，仅保留核心主题。
```

Sources: [SessionTitleService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/chat/SessionTitleService.java#L1-L138), [ChatSessionSidebar.vue](data-agent-frontend/src/components/run/ChatSessionSidebar.vue#L215-L240)

## 人类反馈机制

当启用人类反馈模式时，工作流会在 `HUMAN_FEEDBACK_NODE` 处暂停，等待用户审核计划。

**反馈流程**：

1. 用户发送查询，`humanFeedback=true`
2. 工作流执行到 Planner 节点后，编译图在 `HUMAN_FEEDBACK_NODE` 前中断
3. 前端显示 `HumanFeedback` 组件，用户可以选择"通过"或"不通过"
4. 用户提交反馈后，前端发送新的请求，携带 `humanFeedbackContent` 和 `rejectedPlan`
5. 后端通过 `compiledGraph.updateState()` 更新图状态，然后恢复执行

**反馈数据结构**：

```typescript
interface GraphRequest {
  agentId: string;
  threadId?: string;
  query: string;
  humanFeedback: boolean;       // 是否启用反馈模式
  humanFeedbackContent?: string; // 反馈内容
  rejectedPlan: boolean;        // 是否拒绝计划
  nl2sqlOnly: boolean;          // 是否仅NL2SQL
}
```

**计划拒绝处理**：当用户拒绝计划时，`MultiTurnContextManager.restartLastTurn()` 会将上一轮的对话历史回退，让用户重新输入或补充反馈，实现计划修正的迭代循环。

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L150-L200), [HumanFeedback.vue](data-agent-frontend/src/components/run/HumanFeedback.vue#L1-L134)

## 资源清理与错误处理

### StreamContext 生命周期

`StreamContext` 封装了每个线程的所有流式处理状态，使用 `AtomicBoolean` 确保清理操作只执行一次：

```java
public void cleanup() {
    if (!cleaned.compareAndSet(false, true)) {
        return; // 已经清理过
    }
    // 1. 释放 Disposable（取消订阅）
    // 2. 完成 Sink（关闭 SSE 连接）
}
```

**清理触发场景**：

| 场景 | 触发方 | 处理方式 |
|------|--------|----------|
| 流正常完成 | `handleStreamComplete` | 从 map 移除并清理 |
| 流异常错误 | `handleStreamError` | 从 map 移除并清理，发送错误事件 |
| 客户端断开 | `GraphController.doOnCancel` | 调用 `stopStreamProcessing` |
| 用户主动停止 | 前端 `stopStreaming` | 关闭 EventSource |

Sources: [StreamContext.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/Context/StreamContext.java#L1-L103), [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L200-L260)

### 前端主动停止流式响应

用户可以随时中断正在进行的流式处理。前端调用 `sessionState.closeStream()` 关闭 EventSource 连接，同时保存已接收的节点内容：

```typescript
const stopStreaming = async () => {
    // 1. 关闭 EventSource 连接
    sessionState.closeStream();
    // 2. 保存已接收的节点消息
    for (const node of sessionState.nodeBlocks) {
        await saveNodeMessage(node);
    }
    // 3. 更新状态
    sessionState.isStreaming = false;
};
```

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L1150-L1200)

## 关键配置项

| 配置项 | 配置键 | 默认值 | 说明 |
|--------|--------|--------|------|
| 最大历史轮数 | `spring.ai.alibaba.data-agent.maxturnhistory` | 5 | 多轮对话保留的历史轮数 |
| 计划最大长度 | `spring.ai.alibaba.data-agent.maxplanlength` | 2000 | 单次计划输出的最大字符数 |
| LLM 服务类型 | `spring.ai.alibaba.data-agent.llm-service-type` | STREAM | LLM 调用模式 |
| SQL 重试次数 | `spring.ai.alibaba.data-agent.max-sql-retry-count` | 10 | SQL 执行失败最大重试次数 |
| SQL 优化次数 | `spring.ai.alibaba.data-agent.max-sql-optimize-count` | 10 | SQL 优化最大迭代次数 |
| SQL 分数阈值 | `spring.ai.alibaba.data-agent.sql-score-threshold` | 0.95 | 语义一致性检查阈值 |

Sources: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L1-L200)

## API 端点汇总

### 流式输出端点

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/stream/search` | GET (SSE) | 工作流流式输出，返回 `GraphNodeResponse` 事件流 |
| `/api/agent/{agentId}/sessions/stream` | GET (SSE) | 会话更新事件流，返回标题更新等事件 |

### 会话管理端点

| 端点 | 方法 | 说明 |
|------|------|------|
| `/api/agent/{id}/sessions` | GET | 获取 Agent 的会话列表 |
| `/api/agent/{id}/sessions` | POST | 创建新会话 |
| `/api/agent/{id}/sessions` | DELETE | 清空 Agent 的所有会话 |
| `/api/sessions/{sessionId}/messages` | GET | 获取会话的消息列表 |
| `/api/sessions/{sessionId}/messages` | POST | 保存消息到会话 |
| `/api/sessions/{sessionId}/pin` | PUT | 置顶/取消置顶会话 |
| `/api/sessions/{sessionId}/rename` | PUT | 重命名会话 |
| `/api/sessions/{sessionId}` | DELETE | 删除单个会话 |
| `/api/sessions/{sessionId}/reports/html` | POST | 下载 HTML 报告 |

Sources: [ChatController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ChatController.java#L1-L214), [SessionEventController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/SessionEventController.java#L1-L51)

## 相关页面

- 了解工作流节点的详细执行逻辑，请参阅 [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)
- 了解人类反馈的详细配置和使用，请参阅 [人类反馈机制](14-ren-lei-fan-kui-ji-zhi)
- 了解多模型调度策略，请参阅 [多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)
- 了解前端组件架构，请参阅 [前端架构与组件](5-qian-duan-jia-gou-yu-zu-jian)
- 了解系统整体架构，请参阅 [系统架构总览](4-xi-tong-jia-gou-zong-lan)