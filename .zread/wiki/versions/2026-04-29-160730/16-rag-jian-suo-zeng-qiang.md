RAG（Retrieval-Augmented Generation，检索增强生成）是 DataAgent 系统中连接"用户自然语言问题"与"业务专业知识"的核心桥梁。本页将深入剖析 RAG 在 DataAgent 中的实现架构、工作流程和配置方法，帮助开发者理解系统如何利用检索到的业务知识来增强 LLM 的数据分析能力。

## 整体架构概览

DataAgent 的 RAG 系统采用分层知识架构，通过**向量检索**和**混合检索**两种方式从知识库中召回相关证据，然后经过**查询重写**和**查询增强**两个阶段对用户问题进行语义理解和扩展，最终将增强后的查询传递给后续的 Schema 召回和 SQL 生成节点。

```mermaid
graph TB
    subgraph "知识层"
        BK[业务知识<br/>BusinessKnowledge]
        AK[智能体知识<br/>AgentKnowledge]
        SM[语义模型<br/>SemanticModel]
    end
    
    subgraph "向量化层"
        TS[文本分割器<br/>TextSplitter]
        EM[嵌入模型<br/>EmbeddingModel]
        VS[向量存储<br/>VectorStore]
    end
    
    subgraph "检索层"
        VR[向量检索<br/>VectorSearch]
        KR[关键词检索<br/>KeywordSearch]
        FS[融合策略<br/>FusionStrategy]
    end
    
    subgraph "增强层"
        QR[查询重写<br/>QueryRewrite]
        QE[查询增强<br/>QueryEnhance]
        EV[证据召回<br/>EvidenceRecall]
    end
    
    BK --> TS
    AK --> TS
    TS --> EM
    EM --> VS
    VS --> VR
    VS --> KR
    VR --> FS
    KR --> FS
    FS --> EV
    EV --> QR
    QR --> QE
    QE --> SM
```

**Sources**: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L118-L261)

## 核心组件与数据流

RAG 系统的核心由以下几个关键组件构成，它们协同工作完成从知识向量化到证据召回的完整流程：

### 1. 知识管理组件

DataAgent 支持两种知识类型，每种类型都有独立的管理服务：

| 知识类型 | 枚举值 | 描述 | 存储位置 | 典型用途 |
|---------|--------|------|----------|----------|
| **业务知识** (BusinessKnowledge) | - | 业务术语定义、计算公式、同义词 | MySQL + 向量库 | GMV定义、复购率公式、高价值用户标准 |
| **智能体知识** (AgentKnowledge) - 文档类型 | DOCUMENT | 非结构化文档（PDF、DOCX、MD） | MySQL + 文件系统 + 向量库 | 数据库设计文档、业务流程SOP、行业报告 |
| **智能体知识** (AgentKnowledge) - 问答类型 | QA/FAQ | 问答对 | MySQL + 向量库 | SQL生成示例、常见问题解答 |

**Sources**: [KnowledgeType.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/KnowledgeType.java#L24-L63), [AgentKnowledgeService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/knowledge/AgentKnowledgeService.java#L24-L41), [BusinessKnowledgeService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/business/BusinessKnowledgeService.java#L25-L47)

### 2. 向量化流程

知识向化是将文本转换为向量表示的过程，支持多种文本分割策略：

```mermaid
flowchart LR
    subgraph "知识创建"
        A[用户上传知识] --> B[保存到MySQL]
        B --> C[发布嵌入事件]
    end
    
    subgraph "异步向量化"
        C --> D[监听器接收事件]
        D --> E[读取文档内容]
        E --> F[文本分割]
        F --> G[嵌入向量化]
        G --> H[存储到向量库]
    end
    
    subgraph "分割策略"
        F --> I[Token分割]
        F --> J[递归字符分割]
        F --> K[句子分割]
        F --> L[段落分割]
        F --> M[语义分割]
    end
```

**Sources**: [AgentKnowledgeResourceManager.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/knowledge/AgentKnowledgeResourceManager.java#L55-L110), [TextSplitterFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/knowledge/TextSplitterFactory.java#L30-L52)

### 3. 文本分割策略对比

| 分割策略 | 配置标识 | 核心特点 | 适用场景 | 关键配置参数 |
|---------|----------|----------|----------|-------------|
| **Token分割** | `token` | 基于Token数量分割，保持Token边界 | 通用文档，适合大多数场景 | `chunkSize`, `minChunkSizeChars`, `maxNumChunks` |
| **递归字符分割** | `recursive` | 按分隔符递归分割，保持语义完整性 | 结构化文档，代码片段 | `chunkSize`, `chunkOverlap`, `separators` |
| **句子分割** | `sentence` | 按句子边界分割，保持句子完整性 | 文章、报告、技术文档 | `chunkSize`, `sentenceOverlap` |
| **段落分割** | `paragraph` | 按段落边界分割，保持段落完整性 | 长文档、书籍、手册 | `chunkSize`, `paragraphOverlapChars` |
| **语义分割** | `semantic` | 基于嵌入向量相似度分割，智能识别语义边界 | 复杂文档，需要精确语义理解 | `minChunkSize`, `maxChunkSize`, `similarityThreshold` |

**Sources**: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L97-L229), [SemanticTextSplitter.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/splitter/SemanticTextSplitter.java#L36-L259)

## RAG 工作流详解

RAG 在 DataAgent 的整体工作流中处于**数据准备阶段**，位于意图识别之后、Schema 召回之前。以下是完整的 RAG 工作流：

```mermaid
sequenceDiagram
    participant U as 用户输入
    participant IR as 意图识别节点
    participant ER as 证据召回节点
    participant QE as 查询增强节点
    participant SR as Schema召回节点
    
    U->>IR: 原始问题
    IR->>ER: 通过意图识别后的问题
    Note over ER: 1. 查询重写<br/>2. 向量检索<br/>3. 证据构建
    ER->>QE: 证据 + 重写后查询
    Note over QE: 1. 查询澄清<br/>2. 时间转换<br/>3. 术语解析<br/>4. 查询扩展
    QE->>SR: 规范化查询 + 扩展查询
```

### 步骤1：查询重写 (Query Rewrite)

查询重写是 RAG 流程的第一步，主要解决多轮对话中的指代消解和上下文补全问题：

```java
// EvidenceRecallNode.java - 查询重写逻辑
String prompt = PromptHelper.buildEvidenceQueryRewritePrompt(multiTurn, question);
Flux<ChatResponse> responseFlux = llmService.callUser(prompt);
```

查询重写提示词模板的核心指令：

| 指令类型 | 描述 | 示例 |
|---------|------|------|
| **指代消解** | 将代词还原为具体名词 | "那个的销量如何" → "A产品的销量如何" |
| **上下文补全** | 补全省略的主语或谓语 | "那华北呢？" → "查询华北地区的销售额" |
| **去噪与精简** | 去除礼貌用语和无关内容 | "嗨，那个，我想知道..." → "查询核心用户的定义" |

**Sources**: [EvidenceRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/EvidenceRecallNode.java#L62-L98), [evidence-query-rewrite.txt](data-agent-management/src/main/resources/prompts/evidence-query-rewrite.txt#L1-L68)

### 步骤2：证据检索 (Evidence Retrieval)

证据检索是 RAG 的核心环节，从向量库中检索与查询相关的业务知识和智能体知识：

```java
// EvidenceRecallNode.java - 证据检索逻辑
List<Document> businessTermDocuments = vectorStoreService
    .getDocumentsForAgent(agentId, standaloneQuery, DocumentMetadataConstant.BUSINESS_TERM);

List<Document> agentKnowledgeDocuments = vectorStoreService
    .getDocumentsForAgent(agentId, standaloneQuery, DocumentMetadataConstant.AGENT_KNOWLEDGE);
```

**Sources**: [EvidenceRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/EvidenceRecallNode.java#L151-L176)

### 步骤3：查询增强 (Query Enhancement)

查询增强基于检索到的证据，对用户查询进行澄清、规范化和扩展：

```java
// QueryEnhanceNode.java - 查询增强逻辑
String prompt = PromptHelper.buildQueryEnhancePrompt(multiTurn, userInput, evidence);
Flux<ChatResponse> responseFlux = llmService.callUser(prompt);
```

查询增强的输出包含两个关键字段：

| 字段 | 描述 | 用途 |
|------|------|------|
| `canonical_query` | 规范化查询 | 包含绝对时间和解析后的业务术语，用于后续处理 |
| `expanded_queries` | 扩展查询列表 | 2-3个语义相同但表达不同的问题，用于提高召回率 |

**Sources**: [QueryEnhanceNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/QueryEnhanceNode.java#L50-L96), [query-enhancement.txt](data-agent-management/src/main/resources/prompts/query-enhancement.txt#L1-L48)

## 向量存储与检索策略

### 向量存储服务

AgentVectorStoreService 是向量存储的核心服务，支持多种向量库实现：

```java
// AgentVectorStoreServiceImpl.java - 向量检索逻辑
public List<Document> search(AgentSearchRequest searchRequest) {
    Filter.Expression filter = dynamicFilterService.buildDynamicFilter(
        searchRequest.getAgentId(), searchRequest.getDocVectorType());
    
    if (dataAgentProperties.getVectorStore().isEnableHybridSearch() 
        && hybridRetrievalStrategy.isPresent()) {
        return hybridRetrievalStrategy.get().retrieve(hybridRequest);
    }
    return vectorStore.similaritySearch(hybridRequest.toVectorSearchRequest());
}
```

**Sources**: [AgentVectorStoreServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/AgentVectorStoreServiceImpl.java#L62-L92)

### 混合检索策略

当启用混合检索时，系统会同时执行向量搜索和关键词搜索，然后通过融合策略合并结果：

```mermaid
graph TB
    subgraph "混合检索流程"
        A[查询请求] --> B[向量搜索]
        A --> C[关键词搜索]
        B --> D[结果融合]
        C --> D
        D --> E[最终结果]
    end
    
    subgraph "融合策略"
        D --> F[RRF融合]
        D --> G[加权平均融合]
    end
```

**RRF (Reciprocal Rank Fusion) 融合算法**：

```java
// RrfFusionStrategy.java - RRF融合逻辑
for (int i = 0; i < resultList.size(); i++) {
    int rank = i + 1;
    String docId = getDocumentId(doc);
    rrfScores.merge(docId, 1.0 / (k + rank), Double::sum);
}
```

RRF 公式：`score = Σ(1 / (k + rank))`，其中 k=60 是平滑常数。

**Sources**: [AbstractHybridRetrievalStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/retrieval/AbstractHybridRetrievalStrategy.java#L49-L93), [RrfFusionStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/fusion/impl/RrfFusionStrategy.java#L33-L78)

### 元数据过滤

DynamicFilterService 负责构建动态过滤条件，确保只检索已启用召回的知识：

```java
// DynamicFilterService.java - 动态过滤逻辑
case DocumentMetadataConstant.AGENT_KNOWLEDGE:
    List<Integer> validIds = agentKnowledgeMapper.selectRecalledKnowledgeIds(Integer.valueOf(agentId));
    if (validIds.isEmpty()) {
        return null; // 无有效知识，返回空
    }
    conditions.add(b.in(DocumentMetadataConstant.DB_AGENT_KNOWLEDGE_ID, validIds.toArray()).build());
```

**Sources**: [DynamicFilterService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/DynamicFilterService.java#L42-L91)

## 配置参考

### 向量存储配置

| 配置项 | 配置路径 | 默认值 | 描述 |
|-------|----------|--------|------|
| 向量库类型 | `spring.ai.vectorstore.type` | `simple` | 支持 simple、elasticsearch、milvus、pgvector |
| 表召回TopK | `spring.ai.alibaba.data-agent.vector-store.table-topk-limit` | 10 | Schema召回时返回的最大表数量 |
| 表召回相似度阈值 | `spring.ai.alibaba.data-agent.vector-store.table-similarity-threshold` | 0.2 | 表召回的最低相似度分数 |
| 默认TopK | `spring.ai.alibaba.data-agent.vector-store.default-topk-limit` | 8 | 知识召回时返回的最大文档数量 |
| 默认相似度阈值 | `spring.ai.alibaba.data-agent.vector-store.default-similarity-threshold` | 0.4 | 知识召回的最低相似度分数 |
| 启用混合搜索 | `spring.ai.alibaba.data-agent.vector-store.enable-hybrid-search` | false | 是否启用向量+关键词混合检索 |
| ES最小分数 | `spring.ai.alibaba.data-agent.vector-store.elasticsearch-min-score` | 0.5 | Elasticsearch关键词搜索的最小分数阈值 |
| 本地序列化路径 | `spring.ai.alibaba.data-agent.vector-store.file-path` | `./vectorstore/vectorstore.json` | SimpleVectorStore的本地存储路径 |

**Sources**: [application.yml](data-agent-management/src/main/resources/application.yml#L27-L36), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L257-L298)

### 文本分割配置

| 配置项 | 配置路径 | 默认值 | 描述 |
|-------|----------|--------|------|
| 默认分块大小 | `spring.ai.alibaba.data-agent.text-splitter.chunk-size` | 1000 | 基于Token数量的默认分块大小 |
| Token分割-最小分块字符数 | `spring.ai.alibaba.data-agent.text-splitter.token.min-chunk-size-chars` | 400 | Token分割的最小分块字符数 |
| 递归分割-重叠字符数 | `spring.ai.alibaba.data-agent.text-splitter.recursive.chunk-overlap` | 200 | 递归字符分割的重叠区域字符数 |
| 句子分割-重叠数量 | `spring.ai.alibaba.data-agent.text-splitter.sentence.sentence-overlap` | 1 | 句子分割保留前一个分块的最后句子数 |
| 语义分割-最小分块大小 | `spring.ai.alibaba.data-agent.text-splitter.semantic.min-chunk-size` | 200 | 语义分割的最小分块大小 |
| 语义分割-最大分块大小 | `spring.ai.alibaba.data-agent.text-splitter.semantic.max-chunk-size` | 1000 | 语义分割的最大分块大小 |
| 语义分割-相似度阈值 | `spring.ai.alibaba.data-agent.text-splitter.semantic.similarity-threshold` | 0.5 | 语义分割的相似度阈值（0-1） |
| 段落分割-重叠字符数 | `spring.ai.alibaba.data-agent.text-splitter.paragraph.paragraph-overlap-chars` | 200 | 段落分割的重叠字符数 |

**Sources**: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L97-L229)

### 嵌入批处理配置

| 配置项 | 配置路径 | 默认值 | 描述 |
|-------|----------|--------|------|
| 编码类型 | `spring.ai.alibaba.data-agent.embedding-batch.encoding-type` | `cl100k_base` | 适用于OpenAI等模型的编码类型 |
| 最大Token数 | `spring.ai.alibaba.data-agent.embedding-batch.max-token-count` | 8000 | 每批次最大令牌数 |
| 预留百分比 | `spring.ai.alibaba.data-agent.embedding-batch.reserve-percentage` | 0.2 | 预留缓冲空间百分比 |
| 最大文本数量 | `spring.ai.alibaba.data-agent.embedding-batch.max-text-count` | 10 | 每批次最大文本数量（DashScope限制） |

**Sources**: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L231-L255)

## 扩展向量库

DataAgent 支持多种向量库实现，通过 Spring AI 的 VectorStore 接口实现无缝切换：

### 支持的向量库

| 向量库 | 配置值 | 特点 | 适用场景 |
|-------|--------|------|----------|
| **SimpleVectorStore** | `simple` | 内存存储，本地JSON序列化 | 开发测试、小规模数据 |
| **Elasticsearch** | `elasticsearch` | 支持混合检索，分布式 | 生产环境，需要关键词搜索 |
| **Milvus** | `milvus` | 高性能向量数据库 | 大规模向量数据，高性能需求 |
| **PgVector** | `pgvector` | PostgreSQL扩展 | 已有PostgreSQL环境 |

### 扩展步骤

1. **添加依赖**：在 `pom.xml` 中添加对应向量库的 Spring Boot Starter 依赖
2. **配置属性**：在 `application.yml` 中配置 `spring.ai.vectorstore.type` 和相关连接信息
3. **实现混合检索**（可选）：如需关键词搜索能力，实现 `HybridRetrievalStrategy` 接口

**Sources**: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L263-L281)

## 最佳实践

### 知识配置建议

1. **业务知识配置**：
   - 为每个业务术语提供清晰的定义和计算公式
   - 配置完整的同义词列表，覆盖用户可能的提问方式
   - 启用"是否召回"功能，确保知识被正确检索

2. **智能体知识配置**：
   - 文档类型：上传详细的数据库设计文档、业务流程SOP
   - 问答类型：针对常见错误SQL生成模式，配置标准问答对
   - 定期更新知识库，保持与业务发展同步

3. **分割策略选择**：
   - 通用文档：使用 Token 分割或递归字符分割
   - 技术文档：使用句子分割或段落分割
   - 复杂业务文档：使用语义分割（需要嵌入模型支持）

### 性能优化建议

1. **批量处理**：配置合适的 `embedding-batch` 参数，平衡处理速度和API限制
2. **缓存策略**：对于频繁查询的业务术语，考虑在应用层增加缓存
3. **索引优化**：对于大规模向量数据，使用支持索引优化的向量库（如 Milvus）
4. **监控告警**：监控向量化任务的执行状态，及时处理失败任务

**Sources**: [AgentKnowledgeResourceManager.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/knowledge/AgentKnowledgeResourceManager.java#L55-L110), [BusinessKnowledgeServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/business/BusinessKnowledgeServiceImpl.java#L89-L114)

## 故障排查

### 常见问题与解决方案

| 问题 | 可能原因 | 解决方案 |
|------|----------|----------|
| 知识未被召回 | 未启用召回功能 | 检查知识的 `isRecall` 字段是否为1 |
| 向量化失败 | 嵌入模型配置错误 | 检查嵌入模型配置，查看错误日志 |
| 检索结果不准确 | 相似度阈值设置过高 | 降低 `default-similarity-threshold` 配置 |
| 混合检索无效果 | 未启用混合搜索 | 设置 `enable-hybrid-search: true` |
| 文档分割不合理 | 分割策略选择不当 | 根据文档类型调整分割策略和参数 |

### 日志分析

关键日志路径：

```bash
# 证据召回日志
grep "EvidenceRecallNode" logs/application.log

# 向量检索日志
grep "AgentVectorStoreService" logs/application.log

# 知识嵌入日志
grep "AgentKnowledgeResourceManager" logs/application.log
```

**Sources**: [AgentKnowledgeEventListener.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/event/AgentKnowledgeEventListener.java#L45-L76)

## 下一步

了解 RAG 检索增强后，建议继续阅读以下内容：

- [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian)：学习如何高效配置业务知识和智能体知识
- [向量库扩展与混合检索](21-xiang-liang-ku-kuo-zhan-yu-hun-he-jian-suo)：深入了解向量库扩展和高级检索策略
- [Schema阶段：表结构召回与关系推理](8-schemajie-duan-biao-jie-gou-zhao-hui-yu-guan-xi-tui-li)：了解 RAG 输出如何被后续节点使用
- [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)：查看完整的配置选项