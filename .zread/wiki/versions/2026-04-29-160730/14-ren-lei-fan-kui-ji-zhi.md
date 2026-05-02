人类反馈机制是 DataAgent 的一项关键功能，允许用户在智能体执行复杂任务前对生成的计划进行审核和反馈。这一机制实现了**人在环路 (Human-in-the-Loop)** 的协作模式，确保智能体的行为符合用户预期，提高了系统的可靠性和用户信任度。

## 核心价值与应用场景

人类反馈机制主要解决以下问题：

1. **计划审核**：在执行复杂数据分析任务前，让用户确认智能体生成的计划是否合理
2. **方向修正**：当智能体理解偏差时，用户可以通过反馈引导其重新规划
3. **质量控制**：对于高风险或关键业务场景，增加人工审核环节确保结果准确性

典型应用场景包括：
- 复杂的数据分析任务，需要多步 SQL 查询和 Python 分析
- 涉及敏感数据的操作，需要人工确认
- 业务逻辑复杂，智能体可能误解用户意图的情况

## 架构概览

人类反馈机制采用前后端分离架构，通过 Server-Sent Events (SSE) 实现实时流式通信。整体架构如下：

```mermaid
flowchart TB
    subgraph Frontend[前端层]
        UI[AgentRun.vue]
        HF[HumanFeedback.vue]
        GS[GraphService]
    end
    
    subgraph Backend[后端层]
        GC[GraphController]
        GSvc[GraphServiceImpl]
        HFNode[HumanFeedbackNode]
        HFDispatcher[HumanFeedbackDispatcher]
        PE[PlanExecutorNode]
    end
    
    subgraph Workflow[工作流层]
        SG[StateGraph]
        StreamCtx[StreamContext]
        MTC[MultiTurnContextManager]
    end
    
    UI --> HF
    UI --> GS
    GS -->|SSE| GC
    GC --> GSvc
    GSvc --> SG
    SG --> PE
    PE -->|路由到| HFNode
    HFNode --> HFDispatcher
    GSvc --> StreamCtx
    GSvc --> MTC
    
    classDef frontend fill:#E0F2FE,stroke:#0284C7,stroke-width:1px
    classDef backend fill:#ECFDF3,stroke:#16A34A,stroke-width:1px
    classDef workflow fill:#FFF8E1,stroke:#F59E0B,stroke-width:1px
    
    class UI,HF,GS frontend
    class GC,GSvc,HFNode,HFDispatcher,PE backend
    class SG,StreamCtx,MTC workflow
```

## 工作流程详解

人类反馈机制的工作流程可以分为两个主要阶段：**初始请求阶段**和**反馈处理阶段**。

### 阶段一：初始请求与计划生成

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户界面
    participant API as GraphController
    participant GS as GraphServiceImpl
    participant G as StateGraph
    participant PE as PlanExecutorNode
    participant HF as HumanFeedbackNode
    
    U->>API: 发送请求 (humanFeedback=true)
    API->>GS: graphStreamProcess()
    GS->>G: 启动流式执行
    G->>PE: 执行计划验证
    PE->>PE: 检查 HUMAN_REVIEW_ENABLED
    PE-->>G: 路由到 HUMAN_FEEDBACK_NODE
    G->>HF: 执行 HumanFeedbackNode
    HF->>HF: 检查反馈数据
    Note over HF: 无反馈数据，设置等待状态
    HF-->>G: 返回 "WAIT_FOR_FEEDBACK"
    G-->>API: 流式输出计划内容
    API-->>U: 接收并显示计划
```

### 阶段二：用户反馈与执行恢复

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户界面
    participant API as GraphController
    participant GS as GraphServiceImpl
    participant G as StateGraph
    participant HF as HumanFeedbackNode
    participant CTX as MultiTurnContextManager
    
    U->>U: 用户查看计划并决定
    U->>API: 发送反馈 (rejectedPlan, humanFeedbackContent)
    API->>GS: handleHumanFeedback()
    GS->>CTX: 更新多轮上下文
    GS->>G: updateState() 更新状态
    GS->>G: stream() 恢复执行
    G->>HF: 处理反馈数据
    alt 用户通过计划
        HF-->>G: 返回 "PLAN_EXECUTOR_NODE"
        G->>G: 继续执行计划
    else 用户拒绝计划
        HF-->>G: 返回 "PLANNER_NODE"
        G->>G: 重新生成计划
    end
    G-->>API: 流式输出结果
    API-->>U: 接收并显示结果
```

## 前端实现细节

### HumanFeedback 组件

`HumanFeedback.vue` 是人类反馈机制的核心前端组件，提供直观的用户界面。

**主要功能**：
- 显示计划评价提示
- 提供文本输入框供用户输入反馈意见
- 包含"通过计划"和"不通过计划"两个操作按钮

**组件接口**：

```typescript
// 组件属性定义
interface HumanFeedbackProps {
  request: GraphRequest;  // 当前的图请求对象
  handleFeedback: (request: GraphRequest, rejectedPlan: boolean, content: string) => Promise<void>;
}
```

**使用示例**：

```vue
<template>
  <HumanFeedback
    v-if="showHumanFeedback"
    :request="lastRequest"
    :handleFeedback="handleHumanFeedback"
  />
</template>
```

Sources: [HumanFeedback.vue](data-agent-frontend/src/components/run/HumanFeedback.vue#L1-L134)

### AgentRun 页面集成

在 `AgentRun.vue` 中，人类反馈机制通过以下方式集成：

**1. 状态管理**：

```typescript
// 人工反馈相关数据
const showHumanFeedback = ref(false);
const lastRequest = ref<GraphRequest | null>(null);

// 请求选项
const requestOptions = ref({
  humanFeedback: false,  // 是否启用人工反馈
  nl2sqlOnly: false,
  reportFormat: 'markdown' as 'markdown' | 'html',
});
```

**2. 反馈处理函数**：

```typescript
const handleHumanFeedback = async (
  request: GraphRequest,
  rejectedPlan: boolean,
  content: string,
) => {
  content = content.trim() || 'Accept';
  showHumanFeedback.value = false;
  const newRequest: GraphRequest = { ...request };
  newRequest.rejectedPlan = rejectedPlan;
  newRequest.humanFeedbackContent = content;
  await sendGraphRequest(newRequest, rejectedPlan);
};
```

**3. 流式响应处理**：

在 `sendGraphRequest` 函数中，当流式响应完成时，系统会检查是否需要显示人类反馈界面：

```typescript
// 如果是人工反馈模式，显示反馈组件
if (requestOptions.value.humanFeedback && rejectedPlan) {
  showHumanFeedback.value = true;
} else {
  // 所有节点处理完成
  sessionState.isStreaming = false;
}
```

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L1131-L1142)

### GraphService 前端服务

前端通过 `GraphService` 与后端进行 SSE 通信：

```typescript
export interface GraphRequest {
  agentId: string;
  threadId?: string;
  query: string;
  humanFeedback: boolean;
  humanFeedbackContent?: string;
  rejectedPlan: boolean;
  nl2sqlOnly: boolean;
}
```

**关键字段说明**：
- `humanFeedback`: 是否启用人工反馈
- `humanFeedbackContent`: 用户反馈内容
- `rejectedPlan`: 是否拒绝计划
- `threadId`: 线程ID，用于会话状态管理

Sources: [graph.ts](data-agent-frontend/src/services/graph.ts#L17-L25)

## 后端实现细节

### GraphRequest DTO

后端定义了相应的数据传输对象：

```java
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class GraphRequest {
    private String agentId;
    private String threadId;
    private String query;
    private boolean humanFeedback;
    private String humanFeedbackContent;
    private boolean rejectedPlan;
    private boolean nl2sqlOnly;
}
```

Sources: [GraphRequest.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/GraphRequest.java#L1-L44)

### GraphServiceImpl 处理逻辑

`GraphServiceImpl` 是人类反馈机制的核心处理类，主要包含两个关键方法：

**1. 新请求处理**：

```java
private void handleNewProcess(GraphRequest graphRequest) {
    // 计算是否启用人工审核
    boolean humanReviewEnabled = graphRequest.isHumanFeedback() & !(nl2sqlOnly);
    
    // 启动流式执行
    Flux<NodeOutput> nodeOutputFlux = compiledGraph.stream(
        Map.of(
            IS_ONLY_NL2SQL, nl2sqlOnly,
            INPUT_KEY, query,
            AGENT_ID, agentId,
            HUMAN_REVIEW_ENABLED, humanReviewEnabled,
            MULTI_TURN_CONTEXT, multiTurnContext,
            TRACE_THREAD_ID, threadId
        ),
        RunnableConfig.builder().threadId(threadId).build()
    );
}
```

**2. 反馈处理**：

```java
private void handleHumanFeedback(GraphRequest graphRequest) {
    // 构建反馈数据
    Map<String, Object> feedbackData = Map.of(
        "feedback", !graphRequest.isRejectedPlan(),
        "feedback_content", feedbackContent
    );
    
    // 如果拒绝计划，重启最后一轮对话
    if (graphRequest.isRejectedPlan()) {
        multiTurnContextManager.restartLastTurn(threadId);
    }
    
    // 更新图状态
    Map<String, Object> stateUpdate = new HashMap<>();
    stateUpdate.put(HUMAN_FEEDBACK_DATA, feedbackData);
    stateUpdate.put(MULTI_TURN_CONTEXT, multiTurnContextManager.buildContext(threadId));
    
    // 恢复执行
    RunnableConfig updatedConfig = compiledGraph.updateState(baseConfig, stateUpdate);
    Flux<NodeOutput> nodeOutputFlux = compiledGraph.stream(null, resumeConfig);
}
```

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L149-L191)

### HumanFeedbackNode 工作流节点

`HumanFeedbackNode` 是状态图中的关键节点，负责处理反馈逻辑：

```java
@Component
public class HumanFeedbackNode implements NodeAction {
    
    @Override
    public Map<String, Object> apply(OverAllState state) throws Exception {
        Map<String, Object> updated = new HashMap<>();
        
        // 检查最大修复次数
        int repairCount = StateUtil.getObjectValue(state, PLAN_REPAIR_COUNT, Integer.class, 0);
        if (repairCount >= 3) {
            log.warn("Max repair attempts (3) exceeded, ending process");
            updated.put("human_next_node", "END");
            return updated;
        }
        
        // 获取反馈数据
        Map<String, Object> feedbackData = StateUtil.getObjectValue(state, HUMAN_FEEDBACK_DATA, Map.class, Map.of());
        if (feedbackData.isEmpty()) {
            updated.put("human_next_node", "WAIT_FOR_FEEDBACK");
            return updated;
        }
        
        // 处理反馈结果
        boolean approved = (Boolean) feedbackData.getOrDefault("feedback", true);
        
        if (approved) {
            // 计划通过，继续执行
            updated.put("human_next_node", PLAN_EXECUTOR_NODE);
            updated.put(HUMAN_REVIEW_ENABLED, false);
        } else {
            // 计划拒绝，重新规划
            updated.put("human_next_node", PLANNER_NODE);
            updated.put(PLAN_REPAIR_COUNT, repairCount + 1);
            updated.put(PLAN_VALIDATION_ERROR, feedbackContent);
        }
        
        return updated;
    }
}
```

**关键逻辑**：
1. **修复次数限制**：最多允许3次修复尝试，防止无限循环
2. **等待反馈**：如果没有反馈数据，返回等待状态
3. **反馈处理**：根据用户反馈决定下一步操作

Sources: [HumanFeedbackNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/HumanFeedbackNode.java#L1-L86)

### HumanFeedbackDispatcher 路由分发

`HumanFeedbackDispatcher` 负责根据节点输出决定工作流路由：

```java
public class HumanFeedbackDispatcher implements EdgeAction {
    
    @Override
    public String apply(OverAllState state) throws Exception {
        String nextNode = (String) state.value("human_next_node", END);
        
        // 如果是等待反馈状态，返回END让图暂停
        if ("WAIT_FOR_FEEDBACK".equals(nextNode)) {
            return END;
        }
        
        return nextNode;
    }
}
```

**路由逻辑**：
- `PLAN_EXECUTOR_NODE`: 继续执行计划
- `PLANNER_NODE`: 重新生成计划
- `END`: 结束流程（达到最大修复次数或等待反馈）

Sources: [HumanFeedbackDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/HumanFeedbackDispatcher.java#L1-L43)

### 状态图配置

在 `DataAgentConfiguration` 中，人类反馈节点被集成到状态图中：

```java
// 编译图时设置中断点
this.compiledGraph = stateGraph.compile(
    CompileConfig.builder()
        .interruptBefore(HUMAN_FEEDBACK_NODE)
        .build()
);

// 添加节点和边
stateGraph.addNode(HUMAN_FEEDBACK_NODE, nodeBeanUtil.getNodeBeanAsync(HumanFeedbackNode.class));

// 条件边：从 HumanFeedbackNode 到其他节点
.addConditionalEdges(HUMAN_FEEDBACK_NODE, edge_async(new HumanFeedbackDispatcher()), Map.of(
    PLANNER_NODE, PLANNER_NODE,
    PLAN_EXECUTOR_NODE, PLAN_EXECUTOR_NODE,
    END, END
))
```

**关键配置**：
- `interruptBefore(HUMAN_FEEDBACK_NODE)`: 在执行 HumanFeedbackNode 前暂停图执行
- 条件边配置：定义从 HumanFeedbackNode 到其他节点的路由规则

Sources: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L64-L244)

## 配置与使用指南

### 启用人类反馈

在运行页面中，用户可以通过开关启用人类反馈功能：

1. 在"更多选项"区域找到"人工反馈"开关
2. 启用开关后，系统会在计划生成后暂停，等待用户审核
3. 注意：当"仅NL2SQL"模式启用时，人工反馈功能会被禁用

```vue
<el-switch
  v-model="requestOptions.humanFeedback"
  :disabled="requestOptions.nl2sqlOnly || isStreaming || showHumanFeedback"
/>
```

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L229-L234)

### 反馈操作流程

**步骤1：查看计划**
- 智能体生成计划后，界面会显示计划内容
- 用户可以仔细审阅计划的执行步骤

**步骤2：提供反馈**
- 在反馈输入框中输入具体意见（可选）
- 点击"通过计划"或"不通过计划"按钮

**步骤3：等待结果**
- 如果通过，系统继续执行计划
- 如果拒绝，系统会根据反馈重新生成计划

### 反馈内容处理

系统对反馈内容的处理规则：
- 如果用户未输入内容，默认使用 "Accept" 作为反馈
- 反馈内容会被传递到后端，用于指导计划重新生成
- 最大修复尝试次数为3次，超过后自动结束

## 最佳实践与注意事项

### 使用建议

1. **合理启用**：对于简单查询，可以禁用人工反馈以提高效率
2. **明确反馈**：提供具体的反馈意见，帮助智能体更好地理解用户意图
3. **及时响应**：系统等待反馈时会暂停执行，建议及时处理

### 限制与约束

1. **NL2SQL模式限制**：当启用"仅NL2SQL"模式时，人工反馈功能不可用
2. **修复次数限制**：最多允许3次修复尝试，防止无限循环
3. **会话状态**：反馈过程中的会话状态会被保存，支持会话切换

### 错误处理

系统对异常情况的处理：
- **连接中断**：SSE连接中断时会自动清理资源
- **超时处理**：无反馈时系统会保持等待状态
- **状态同步**：多个会话的状态相互隔离，互不影响

## 技术实现亮点

### 1. 状态图中断与恢复

通过 `interruptBefore` 机制实现工作流的暂停和恢复：

```java
// 编译图时设置中断点
this.compiledGraph = stateGraph.compile(
    CompileConfig.builder()
        .interruptBefore(HUMAN_FEEDBACK_NODE)
        .build()
);
```

### 2. 会话状态管理

使用 `StreamContext` 管理每个会话的流式处理状态：

```java
@Data
public class StreamContext {
    private Disposable disposable;
    private Sinks.Many<ServerSentEvent<GraphNodeResponse>> sink;
    private Span span;
    private TextType textType;
    private final StringBuilder outputCollector = new StringBuilder();
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
}
```

### 3. 多轮上下文支持

通过 `MultiTurnContextManager` 维护多轮对话上下文：

```java
// 拒绝计划时重启最后一轮对话
if (graphRequest.isRejectedPlan()) {
    multiTurnContextManager.restartLastTurn(threadId);
}
```

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L170-L172)

## 总结

人类反馈机制是 DataAgent 实现人机协作的重要功能，通过前后端协同工作，实现了：

1. **灵活的反馈控制**：用户可以根据需要启用或禁用反馈功能
2. **直观的操作界面**：清晰的反馈组件提供良好的用户体验
3. **可靠的状态管理**：完善的会话状态管理确保反馈过程的可靠性
4. **智能的路由决策**：基于反馈结果自动选择最优执行路径

这一机制不仅提高了系统的可靠性和准确性，也为用户提供了更好的控制感和信任度，是 DataAgent 区别于传统自动化工具的重要特性。

## 相关文档

- [系统架构总览](4-xi-tong-jia-gou-zong-lan) - 了解整体系统架构
- [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji) - 深入了解工作流引擎
- [流式输出与多轮对话](13-liu-shi-shu-chu-yu-duo-lun-dui-hua) - 了解流式通信机制
- [SQL分析阶段：计划生成、SQL生成与执行](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing) - 了解计划生成过程