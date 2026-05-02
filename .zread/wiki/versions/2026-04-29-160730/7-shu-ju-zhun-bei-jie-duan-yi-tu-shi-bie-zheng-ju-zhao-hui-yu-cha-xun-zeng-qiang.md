数据准备阶段是 DataAgent 工作流的起始环节，负责对用户输入进行初步处理和优化，为后续的 Schema 召回、SQL 生成等分析任务奠定基础。该阶段包含三个紧密协作的节点：**意图识别**、**证据召回**和**查询增强**，形成了一条从输入过滤到知识增强的完整处理链路。

## 架构概览与工作流位置

数据准备阶段位于整个工作流的最前端，是用户请求进入系统后的第一个处理环节。其核心任务是将原始、模糊的用户输入转换为结构化、明确的查询表述。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 40, "rankSpacing": 50}}%%

flowchart TD
    START([用户输入]) --> IntentRecognition
    
    subgraph DataPrep["数据准备阶段"]
        IntentRecognition["意图识别节点<br/>IntentRecognitionNode"] -->|"《可能的数据分析请求》"| EvidenceRecall
        IntentRecognition -->|"《闲聊或无关指令》"| END1([结束])
        EvidenceRecall["证据召回节点<br/>EvidenceRecallNode"] --> QueryEnhance
        QueryEnhance["查询增强节点<br/>QueryEnhanceNode"] -->|"有效输出"| SchemaRecall
        QueryEnhance -->|"输出为空"| END2([结束])
    end
    
    SchemaRecall["Schema召回节点"] --> NextStages["后续分析阶段..."]

    style DataPrep fill:#E8F4FD,stroke:#0369A1,stroke-width:2px
    style IntentRecognition fill:#FEF3C7,stroke:#D97706
    style EvidenceRecall fill:#ECFDF3,stroke:#059669
    style QueryEnhance fill:#F3E8FF,stroke:#7C3AED
```

数据准备阶段在整体架构中的位置可参考 [系统架构总览](4-xi-tong-jia-gou-zong-lan) 中的 StateGraph 工作流设计，该阶段是整个 NL2SQL 流水线的入口。

## 意图识别节点：智能过滤与分类

意图识别节点是工作流的第一道关卡，其核心职责是快速判断用户输入是**闲聊/无关指令**还是**可能的数据分析请求**，从而过滤掉明显无效的请求，节约后续昂贵的计算资源。

### 设计原则与分类标准

意图识别遵循"**宁放过，不杀错**"的保守策略。只要用户的输入有**一丝一毫**的可能性是想查询或分析数据，就必须将其划分为《可能的数据分析请求》。只有当输入**明确、毫无疑问**是闲聊或与数据分析完全无关时，才判定为《闲聊或无关指令》。

**闲聊或无关指令**的典型特征包括：
- **纯情感或礼貌性用语**：如"哈哈哈"、"谢谢你！"、"你好呀"
- **关于AI自身的元问题**：如"你是谁？"、"你叫什么名字？"
- **与业务数据完全无关的指令**：如"帮我写一首诗"、"今天天气怎么样？"
- **无意义的乱码**：如"asdfasdf"、"123123"

**可能的数据分析请求**的识别标准相对宽泛：
- **包含明确的数据分析关键词**：如"查询"、"分析"、"统计"、"列表"、"排名"
- **包含业务名词**：即使用户没有使用分析关键词，但提到了数据库里可能存在的实体或指标
- **模糊的询问**：在多轮对话中，出现"那个呢？"、"他们的情况怎么样？"这类指代性问题
- **看似闲聊但可能涉及业务**：例如"我们公司哪个产品卖得最好？"

### 实现机制

意图识别节点通过 LLM 进行智能分类，其工作流程如下：

```mermaid
sequenceDiagram
    participant User as 用户
    participant IntentNode as 意图识别节点
    participant LLM as 大语言模型
    participant Dispatcher as 调度器
    
    User->>IntentNode: 发送原始查询
    IntentNode->>IntentNode: 构建提示词模板
    IntentNode->>LLM: 调用意图识别提示词
    LLM-->>IntentNode: 返回JSON分类结果
    IntentNode->>IntentNode: 解析IntentRecognitionOutputDTO
    IntentNode->>Dispatcher: 传递分类结果
    Dispatcher->>Dispatcher: 决定下一节点
```

**关键实现细节**：

1. **提示词构建**：使用 `PromptHelper.buildIntentRecognitionPrompt()` 方法，将多轮对话历史和最新用户输入嵌入到模板中
2. **输出格式**：强制要求 JSON 格式输出，便于结构化解析
3. **流式处理**：支持流式输出，实时向用户展示处理进度

**核心代码结构**：

```java
// 意图识别节点核心逻辑
public class IntentRecognitionNode implements NodeAction {
    private final LlmService llmService;
    private final JsonParseUtil jsonParseUtil;
    
    @Override
    public Map<String, Object> apply(OverAllState state) {
        // 1. 获取用户输入和多轮上下文
        String userInput = StateUtil.getStringValue(state, INPUT_KEY);
        String multiTurn = StateUtil.getStringValue(state, MULTI_TURN_CONTEXT, "(无)");
        
        // 2. 构建意图识别提示词
        String prompt = PromptHelper.buildIntentRecognitionPrompt(multiTurn, userInput);
        
        // 3. 调用LLM进行意图识别
        Flux<ChatResponse> responseFlux = llmService.callUser(prompt);
        
        // 4. 处理响应并解析结果
        return Map.of(INTENT_RECOGNITION_NODE_OUTPUT, generator);
    }
}
```

### 调度与路由

意图识别结果通过 `IntentRecognitionDispatcher` 进行路由决策：

| 分类结果 | 路由决策 | 后续节点 |
|---------|---------|---------|
| 《可能的数据分析请求》 | 继续执行 | 证据召回节点 |
| 《闲聊或无关指令》 | 终止流程 | 结束 |
| 解析失败或为空 | 安全终止 | 结束 |

**调度器实现**：

```java
public class IntentRecognitionDispatcher implements EdgeAction {
    @Override
    public String apply(OverAllState state) {
        IntentRecognitionOutputDTO intentResult = StateUtil.getObjectValue(
            state, INTENT_RECOGNITION_NODE_OUTPUT, IntentRecognitionOutputDTO.class);
        
        if ("《闲聊或无关指令》".equals(intentResult.getClassification())) {
            return END;  // 终止流程
        } else {
            return EVIDENCE_RECALL_NODE;  // 进入证据召回
        }
    }
}
```

## 证据召回节点：知识检索与上下文增强

证据召回节点是数据准备阶段的核心环节，负责将用户查询与知识库中的业务知识、智能体知识进行关联，为后续的查询增强提供上下文信息。

### 查询重写策略

在进行证据召回之前，系统会先对用户查询进行**查询重写**，这是为了：

1. **指代消解**：将"它"、"这个"、"那边的"等代词还原为具体的名词
2. **上下文补全**：对省略主语或谓语的简短追问进行补全
3. **去噪与精简**：去除礼貌用语、情绪助词等无关信息

查询重写遵循严格的规则，确保重写后的查询**独立、完整、无歧义**，便于后续的向量检索。

### 知识检索架构

证据召回节点通过向量检索获取相关知识，其架构如下：

```mermaid
flowchart TB
    subgraph Input["输入处理"]
        Query[用户查询]
        MultiTurn[多轮对话历史]
        AgentId[智能体ID]
    end
    
    subgraph QueryRewrite["查询重写"]
        LLM[大语言模型]
        RewriteDTO[EvidenceQueryRewriteDTO]
    end
    
    subgraph VectorSearch["向量检索"]
        BusinessTerm[业务知识检索]
        AgentKnowledge[智能体知识检索]
        HybridSearch[混合检索策略]
    end
    
    subgraph Output["输出处理"]
        EvidenceContent[证据内容构建]
        FormattedEvidence[格式化证据]
    end
    
    Query --> LLM
    MultiTurn --> LLM
    LLM --> RewriteDTO
    RewriteDTO --> BusinessTerm
    RewriteDTO --> AgentKnowledge
    BusinessTerm --> EvidenceContent
    AgentKnowledge --> EvidenceContent
    EvidenceContent --> FormattedEvidence
```

### 双源知识检索

证据召回节点同时检索两类知识：

1. **业务知识（Business Term）**：存储在 `BUSINESS_TERM` 向量类型中的业务术语定义、指标解释等
2. **智能体知识（Agent Knowledge）**：存储在 `AGENT_KNOWLEDGE` 向量类型中的智能体专属知识，包括 FAQ、QA、文档等

**检索策略**：

```java
// 获取业务知识文档
List<Document> businessTermDocuments = vectorStoreService
    .getDocumentsForAgent(agentId, standaloneQuery, DocumentMetadataConstant.BUSINESS_TERM)
    .stream().toList();

// 获取智能体知识文档
List<Document> agentKnowledgeDocuments = vectorStoreService
    .getDocumentsForAgent(agentId, standaloneQuery, DocumentMetadataConstant.AGENT_KNOWLEDGE)
    .stream().toList();

// 合并所有证据文档
List<Document> allDocuments = new ArrayList<>();
allDocuments.addAll(businessTermDocuments);
allDocuments.addAll(agentKnowledgeDocuments);
```

### 证据内容格式化

检索到的知识文档会被格式化为结构化的证据内容，便于后续的查询增强节点使用：

**格式示例**：
```
1. [来源: 2025Q3报告-销售数据.md] 华东地区的增长主要来自于核心用户...
2. [来源: 客服FAQ] Q: 退款怎么算? A: 只统计已入库退货...
```

**智能体知识处理**：

| 知识类型 | 处理方式 | 输出格式 |
|---------|---------|---------|
| FAQ/QA | 从数据库获取完整问答对 | `[来源: 标题] Q: 问题 A: 答案` |
| 文档类型 | 提取文档内容 | `[来源: 标题-文件名] 内容` |

### 异常处理与降级策略

证据召回节点实现了完善的异常处理机制：

1. **查询重写失败**：返回"无"作为证据，流程继续
2. **向量检索无结果**：返回"无"作为证据，流程继续
3. **知识解析异常**：记录错误日志，返回空证据
4. **流式输出错误**：通过 `Sinks.Many` 进行错误传播

## 查询增强节点：业务语义转换与扩展

查询增强节点是数据准备阶段的最后一步，负责将用户查询与检索到的证据进行融合，生成规范化的查询表述和扩展查询。

### 三阶段处理流程

查询增强节点执行三个核心步骤：

1. **查询澄清与规范化**：
   - 结合多轮对话历史理解用户完整意图
   - 识别相对时间，转换为绝对日期或范围
   - 查阅证据中的业务术语定义，替换或补充查询中的业务术语
   - 生成独立的、无歧义的、时间明确且业务术语已解析的"规范化查询"

2. **查询扩展**：
   - 基于规范化查询，生成2-3个语义相同但表达不同的"扩展问题"
   - 扩展查询有助于提高后续 Schema 召回的召回率

3. **结构化输出**：
   - 生成 `QueryEnhanceOutputDTO` 对象，包含 `canonicalQuery` 和 `expandedQueries`

### 处理示例

**输入**：
- 用户查询："帮我看看上个月的核心用户有多少"
- 证据："'核心用户'被定义为最近30天内消费总额超过5000元的用户"
- 当前时间：2025-11-08 11:11:12

**输出**：
```json
{
  "canonical_query": "查询上个月（2025-10-01至2025-10-31）期间，消费总额超过5000元的用户数量",
  "expanded_queries": [
    "统计在2025年10月份，累计消费金额大于5000的客户总数是多少？",
    "找出上个月消费超过5000元的核心用户有多少人"
  ]
}
```

### 实现细节

查询增强节点的实现相对简洁，主要依赖 LLM 的强大语义理解能力：

```java
public class QueryEnhanceNode implements NodeAction {
    private final LlmService llmService;
    private final JsonParseUtil jsonParseUtil;
    
    @Override
    public Map<String, Object> apply(OverAllState state) {
        // 获取用户输入、证据和多轮上下文
        String userInput = StateUtil.getStringValue(state, INPUT_KEY);
        String evidence = StateUtil.getStringValue(state, EVIDENCE);
        String multiTurn = StateUtil.getStringValue(state, MULTI_TURN_CONTEXT, "(无)");
        
        // 构建查询增强提示词
        String prompt = PromptHelper.buildQueryEnhancePrompt(multiTurn, userInput, evidence);
        
        // 调用LLM进行查询增强
        Flux<ChatResponse> responseFlux = llmService.callUser(prompt);
        
        // 处理响应并返回结果
        return Map.of(QUERY_ENHANCE_NODE_OUTPUT, generator);
    }
}
```

### 调度与质量检查

查询增强结果通过 `QueryEnhanceDispatcher` 进行质量检查和路由：

| 检查项 | 异常情况 | 路由决策 |
|-------|---------|---------|
| 输出为空 | 解析失败 | 终止流程 |
| canonicalQuery 为空 | 无法规范化查询 | 终止流程 |
| expandedQueries 为空 | 无法扩展查询 | 终止流程 |
| 所有字段有效 | 正常输出 | 进入 Schema 召回节点 |

**调度器实现**：

```java
public class QueryEnhanceDispatcher implements EdgeAction {
    @Override
    public String apply(OverAllState state) {
        QueryEnhanceOutputDTO output = StateUtil.getObjectValue(
            state, QUERY_ENHANCE_NODE_OUTPUT, QueryEnhanceOutputDTO.class);
        
        boolean isCanonicalQueryEmpty = output.getCanonicalQuery() == null 
            || output.getCanonicalQuery().trim().isEmpty();
        boolean isExpandedQueriesEmpty = output.getExpandedQueries() == null 
            || output.getExpandedQueries().isEmpty();
        
        if (isCanonicalQueryEmpty || isExpandedQueriesEmpty) {
            return END;  // 终止流程
        } else {
            return SCHEMA_RECALL_NODE;  // 进入 Schema 召回
        }
    }
}
```

## 状态管理与数据流

数据准备阶段通过 `OverAllState` 对象进行状态管理，确保各节点之间的数据传递。关键状态键包括：

| 状态键 | 类型 | 说明 | 使用节点 |
|-------|------|------|---------|
| `INPUT_KEY` | String | 用户原始输入 | 所有节点 |
| `AGENT_ID` | String | 智能体ID | 证据召回节点 |
| `MULTI_TURN_CONTEXT` | String | 多轮对话上下文 | 所有节点 |
| `INTENT_RECOGNITION_NODE_OUTPUT` | IntentRecognitionOutputDTO | 意图识别结果 | 意图识别节点 |
| `EVIDENCE` | String | 证据内容 | 证据召回节点 |
| `QUERY_ENHANCE_NODE_OUTPUT` | QueryEnhanceOutputDTO | 查询增强结果 | 查询增强节点 |

### 数据流图

```mermaid
flowchart LR
    subgraph State["OverAllState"]
        INPUT["INPUT_KEY<br/>(用户输入)"]
        AGENT["AGENT_ID<br/>(智能体ID)"]
        MULTI["MULTI_TURN_CONTEXT<br/>(多轮上下文)"]
        INTENT_OUT["INTENT_RECOGNITION_NODE_OUTPUT"]
        EVIDENCE["EVIDENCE<br/>(证据内容)"]
        QUERY_OUT["QUERY_ENHANCE_NODE_OUTPUT"]
    end
    
    START([开始]) --> INPUT
    INPUT --> IntentNode
    IntentNode --> INTENT_OUT
    INTENT_OUT --> EvidenceNode
    EvidenceNode --> EVIDENCE
    EVIDENCE --> QueryNode
    QueryNode --> QUERY_OUT
    QUERY_OUT --> END([结束])
```

## 配置与扩展

### 提示词配置

数据准备阶段的提示词模板存储在 `prompts/` 目录下，支持自定义配置：

| 文件名 | 用途 | 关键参数 |
|-------|------|---------|
| `intent-recognition.txt` | 意图识别提示词 | `{multi_turn}`, `{latest_query}`, `{format}` |
| `evidence-query-rewrite.txt` | 查询重写提示词 | `{multi_turn}`, `{latest_query}`, `{format}` |
| `query-enhancement.txt` | 查询增强提示词 | `{multi_turn}`, `{latest_query}`, `{evidence}`, `{current_time_info}`, `{format}` |

**自定义提示词示例**：

```txt
# 意图识别自定义提示词
# 可以在此基础上添加业务特定的分类标准
## 《可能的数据分析请求》
- 包含行业特定术语：如"ROI"、"转化率"、"留存率"
- 包含部门名称：如"市场部"、"销售部"
- 包含产品名称：如"产品A"、"产品B"
```

### 向量检索配置

证据召回节点的向量检索支持多种配置：

| 配置项 | 说明 | 默认值 |
|-------|------|-------|
| `topK` | 检索文档数量 | 5 |
| `similarityThreshold` | 相似度阈值 | 0.7 |
| `enableHybridSearch` | 是否启用混合检索 | false |
| `vectorType` | 向量类型过滤 | 根据查询自动选择 |

### 模型配置

数据准备阶段使用独立的 LLM 模型配置，可以通过 `AiModelRegistry` 进行动态切换：

```java
// 意图识别可以使用较小的模型以降低成本
Flux<ChatResponse> responseFlux = llmService.callUser(prompt);
```

## 性能优化与最佳实践

### 性能优化策略

1. **并行处理**：证据召回中的业务知识和智能体知识检索可以并行执行
2. **缓存机制**：常用查询的意图识别结果可以缓存，避免重复计算
3. **流式处理**：通过 `FluxUtil` 实现流式输出，提升用户体验
4. **异步执行**：节点通过 `NodeBeanUtil.getNodeBeanAsync()` 实现异步执行

### 最佳实践

1. **意图识别优化**：
   - 保持保守的分类策略，避免误判数据分析请求
   - 定期审查分类结果，优化提示词模板
   - 考虑业务特定的关键词和术语

2. **证据召回优化**：
   - 合理设置 `topK` 和 `similarityThreshold` 参数
   - 定期清理和更新知识库内容
   - 监控检索质量，调整检索策略

3. **查询增强优化**：
   - 确保业务知识库的完整性和准确性
   - 监控规范化查询的质量
   - 合理设置扩展查询的数量

### 监控与调试

1. **日志记录**：每个节点都记录详细的处理日志，便于问题排查
2. **流式输出**：实时向用户展示处理进度和中间结果
3. **状态追踪**：通过 `OverAllState` 追踪完整的处理链路
4. **错误传播**：通过 `Sinks.Many` 进行错误传播，确保异常情况得到处理

## 与其他阶段的集成

数据准备阶段为后续阶段提供关键输入：

1. **Schema 召回阶段**：使用规范化查询和扩展查询进行表结构检索
2. **SQL 生成阶段**：使用证据内容辅助 SQL 生成
3. **Python 分析阶段**：使用增强后的查询进行数据分析
4. **报告生成阶段**：使用完整的上下文信息生成分析报告

**输出格式**：

| 输出字段 | 类型 | 说明 | 使用场景 |
|---------|------|------|---------|
| `canonicalQuery` | String | 规范化查询 | Schema 召回、SQL 生成 |
| `expandedQueries` | List<String> | 扩展查询 | Schema 召回、提高召回率 |
| `evidence` | String | 证据内容 | SQL 生成、报告生成 |

## 故障排除与常见问题

### 常见问题

1. **意图识别误判**：
   - 现象：数据分析请求被误判为闲聊
   - 解决：优化提示词模板，添加更多业务关键词

2. **证据召回为空**：
   - 现象：知识库中存在相关知识但未召回
   - 解决：检查向量检索参数，调整相似度阈值

3. **查询增强失败**：
   - 现象：无法生成规范化查询
   - 解决：检查证据内容质量，优化提示词模板

4. **流式输出中断**：
   - 现象：处理过程中断，无输出
   - 解决：检查网络连接，查看错误日志

### 调试技巧

1. **启用详细日志**：设置日志级别为 DEBUG，查看详细的处理过程
2. **检查状态数据**：通过 `OverAllState` 查看各节点的输入输出
3. **验证提示词**：手动测试提示词模板，确保输出格式正确
4. **监控向量检索**：检查检索结果的相关性和数量

## 总结

数据准备阶段通过三个精心设计的节点，将原始的用户输入转换为结构化、明确、增强的查询表述。这一阶段的设计体现了以下核心思想：

1. **智能过滤**：通过意图识别避免无效计算
2. **知识增强**：通过证据召回引入业务上下文
3. **语义转换**：通过查询增强提升查询质量
4. **容错设计**：通过完善的异常处理确保系统稳定性
5. **可扩展性**：通过模块化设计支持功能扩展

数据准备阶段的质量直接影响后续所有分析任务的准确性，是整个 DataAgent 系统的关键基础。