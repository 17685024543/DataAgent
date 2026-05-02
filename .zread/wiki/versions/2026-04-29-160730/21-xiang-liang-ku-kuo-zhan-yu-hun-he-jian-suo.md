DataAgent 的检索增强生成（RAG）能力建立在 **Spring AI VectorStore 抽象**之上，通过策略模式实现了可扩展的混合检索架构。本文档深入解析向量存储层的设计、混合检索的工作原理、融合算法的实现细节，以及如何扩展支持新的向量数据库。

---

## 一、架构总览

DataAgent 的检索子系统采用**分层架构**，从底向上依次为：向量存储适配层、混合检索策略层、融合算法层、业务服务层。这种设计将「存储在哪」、「如何检索」、「如何融合」三个关注点完全解耦。

```mermaid
graph TB
    subgraph "业务层"
        A[AgentVectorStoreService] --> B[DynamicFilterService]
        A --> C{混合检索启用?}
    end

    subgraph "策略层"
        C -->|是| D[HybridRetrievalStrategy]
        C -->|否| E[VectorStore.similaritySearch]
        D --> F[AbstractHybridRetrievalStrategy]
        F --> G[ElasticsearchHybridRetrievalStrategy]
        F --> H[DefaultHybridRetrievalStrategy]
    end

    subgraph "融合层"
        F --> I[FusionStrategy]
        I --> J[RrfFusionStrategy]
        I --> K[WeightedAverageStrategy]
    end

    subgraph "存储层"
        E --> L[VectorStore]
        L --> M[SimpleVectorStore<br/>本地JSON文件]
        L --> N[ElasticsearchVectorStore]
        L --> O[其他扩展...<br/>PgVector / Milvus]
    end

    style A fill:#e1f5fe
    style D fill:#fff3e0
    style I fill:#f3e5f5
    style L fill:#e8f5e9
```

**核心设计决策**：混合检索并非对所有向量库都使用同一套实现。系统通过工厂模式（`HybridRetrievalStrategyFactory`）根据 `spring.ai.vectorstore.type` 配置动态选择策略，天然支持向量库扩展。

Sources: [HybridRetrievalStrategyFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/factory/HybridRetrievalStrategyFactory.java#L37-L93), [AgentVectorStoreServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/AgentVectorStoreServiceImpl.java#L39-L92)

---

## 二、向量存储抽象层

### 2.1 Spring AI VectorStore 集成

DataAgent 基于 Spring AI 的 `VectorStore` 接口统一管理向量数据库操作。该接口定义了三个核心方法：`add`（写入文档）、`similaritySearch`（相似性检索）、`delete`（删除文档）。系统通过 Spring Boot 的自动配置机制，根据 `spring.ai.vectorstore.type` 属性自动装配对应的 VectorStore 实现。

当前内置支持两种向量存储：

| 存储类型 | 配置值 | 适用场景 | 持久化方式 |
|:---|:---|:---|:---|
| **SimpleVectorStore** | `simple` | 开发测试、小规模数据 | 本地 JSON 文件序列化 |
| **Elasticsearch** | `elasticsearch` | 生产环境、需要关键词检索 | Elasticsearch 集群 |

**SimpleVectorStore** 是默认选项，数据以 JSON 格式存储在本地文件中（默认路径：`./vectorstore/vectorstore.json`）。系统通过 `SimpleVectorStoreInitialization` 在启动时自动加载、关闭时自动持久化，确保数据不丢失。

Sources: [SimpleVectorStoreInitialization.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/SimpleVectorStoreInitialization.java#L36-L86), [application.yml](data-agent-management/src/main/resources/application.yml#L27-L28)

### 2.2 文档元数据规范

所有写入向量库的文档均携带结构化元数据，用于后续的动态过滤和精准召回。核心元数据字段定义在 `DocumentMetadataConstant` 中：

| 元数据键 | 常量名 | 说明 | 使用场景 |
|:---|:---|:---|:---|
| `agentId` | `AGENT_ID` | 智能体 ID | 所有文档必填 |
| `vectorType` | `VECTOR_TYPE` | 文档类型标识 | 所有文档必填 |
| `datasourceId` | `DATASOURCE_ID` | 数据源 ID | TABLE / COLUMN 类型必填 |
| `agentKnowledgeId` | `DB_AGENT_KNOWLEDGE_ID` | 知识库条目 ID | agentKnowledge 类型 |
| `businessTermId` | `DB_BUSINESS_TERM_ID` | 业务术语 ID | businessTerm 类型 |
| `name` | `NAME` | 文档名称 | TABLE 类型 |
| `tableName` | `TABLE_NAME` | 所属表名 | COLUMN 类型 |

**vectorType 取值**：`table`（表结构）、`column`（列信息）、`agentKnowledge`（智能体知识库）、`businessTerm`（业务术语）。

Sources: [DocumentMetadataConstant.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/constant/DocumentMetadataConstant.java#L19-L55)

### 2.3 动态过滤机制

`DynamicFilterService` 负责在检索前构建精确的元数据过滤条件。其核心逻辑根据 `vectorType` 动态调整：

```mermaid
flowchart TD
    A[入参: agentId + vectorType] --> B{vectorType?}
    B -->|agentKnowledge| C[查询 MySQL 获取已启用的知识库 ID 列表]
    C --> D["过滤条件: agentId=X AND vectorType=agentKnowledge AND agentKnowledgeId IN (...)"]
    B -->|businessTerm| E[查询 MySQL 获取已召回的业务术语 ID 列表]
    E --> F["过滤条件: agentId=X AND vectorType=businessTerm AND businessTermId IN (...)"]
    B -->|table / column| G["仅使用基础条件: agentId + vectorType"]
    D --> H[返回 Filter.Expression]
    F --> H
    G --> H

    style C fill:#fff3e0
    style E fill:#fff3e0
```

**设计亮点**：对于知识类文档（`agentKnowledge`、`businessTerm`），系统会先查询 MySQL 数据库确认哪些条目处于「已启用/已召回」状态，再将对应 ID 列表注入过滤条件。这确保了即使向量库中存储了大量知识文档，检索时也只会命中当前生效的条目。若查询结果为空，`DynamicFilterService` 返回 `null`，直接跳过检索返回空结果，避免无效的向量库查询。

Sources: [DynamicFilterService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/DynamicFilterService.java#L42-L91)

---

## 三、混合检索系统

### 3.1 策略接口设计

混合检索的核心抽象为 `HybridRetrievalStrategy` 接口，仅定义一个方法：

```java
public interface HybridRetrievalStrategy {
    List<Document> retrieve(HybridSearchRequest request);
}
```

`HybridSearchRequest` 是检索请求的统一数据模型，包含以下关键参数：

| 参数 | 类型 | 默认值 | 说明 |
|:---|:---|:---|:---|
| `query` | String | — | 用户查询文本 |
| `topK` | Integer | — | 返回文档数量上限 |
| `similarityThreshold` | double | 0.0 | 向量相似度阈值 |
| `filterExpression` | Filter.Expression | — | 元数据过滤表达式 |
| `vectorWeight` | Double | 0.5 | 向量检索权重（预留） |
| `keywordWeight` | Double | 0.5 | 关键词检索权重（预留） |
| `useRerank` | boolean | false | 是否启用重排序（预留） |
| `extraParams` | Map | {} | 扩展参数 |

**注意**：`vectorWeight` 和 `keywordWeight` 是为未来的加权平均融合策略预留的参数，当前 RRF 融合算法不直接使用这两个权重。

Sources: [HybridRetrievalStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/retrieval/HybridRetrievalStrategy.java#L23-L31), [HybridSearchRequest.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/search/HybridSearchRequest.java#L32-L68)

### 3.2 模板方法模式

`AbstractHybridRetrievalStrategy` 采用**模板方法模式**定义了混合检索的标准流程：异步并行执行向量检索与关键词检索，然后融合结果。

```mermaid
sequenceDiagram
    participant Client as AgentVectorStoreService
    participant Abstract as AbstractHybridRetrievalStrategy
    participant VS as VectorStore (向量检索)
    participant KS as getDocumentsByKeywords (关键词检索)
    participant FS as FusionStrategy (融合)

    Client->>Abstract: retrieve(request)
    par 并行执行
        Abstract->>VS: similaritySearch(vectorSearchRequest)
        Abstract->>KS: getDocumentsByKeywords(request)
    end
    VS-->>Abstract: vectorResults
    KS-->>Abstract: keywordResults
    Abstract->>FS: fuseResults(topK, vectorResults, keywordResults)
    FS-->>Abstract: mergedDocuments
    Abstract-->>Client: finalDocuments
```

**并发模型**：使用 `CompletableFuture` + 自定义 `ExecutorService` 实现并行检索。向量检索和关键词检索互不阻塞，总耗时取两者中最慢的一个。若关键词搜索失败（如 Elasticsearch 不可用），异常被捕获并返回空列表，向量检索结果仍能兜底。

Sources: [AbstractHybridRetrievalStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/retrieval/AbstractHybridRetrievalStrategy.java#L49-L97)

### 3.3 Elasticsearch 混合检索实现

`ElasticsearchHybridRetrievalStrategy` 是当前唯一实现了关键词检索能力的具体策略。它直接使用 Elasticsearch Java Client 构建原生查询：

**检索流程**：
1. 将用户的自然语言查询作为 `match` 查询的输入，对 `content` 字段进行全文检索
2. 将 `DynamicFilterService` 生成的 `Filter.Expression` 转换为 Elasticsearch 的 `queryString` 过滤条件
3. 两者通过 `bool` 查询的 `must` + `filter` 组合，确保结果同时满足语义匹配和元数据过滤
4. 设置 `minScore` 阈值过滤低相关性结果
5. 请求数量设为 `topK * 2`，为后续融合预留充足候选

**关键配置**：

| 配置项 | 属性路径 | 默认值 | 说明 |
|:---|:---|:---|:---|
| 索引名称 | `spring.ai.vectorstore.elasticsearch.index-name` | `spring-ai-document-index` | Elasticsearch 索引名 |
| 最小分数 | `spring.ai.alibaba.data-agent.vector-store.elasticsearch-min-score` | 0.5 | 关键词搜索的最低相关性阈值 |

**设计取舍**：当前 Elasticsearch 实现仍遵循模板方法的并行流程（客户端融合），而非使用 Elasticsearch 企业版内置的 RRF 服务端融合。这是因为服务端 RRF 仅在 Elasticsearch 付费版中可用，为了兼容开源版本，系统在客户端实现了融合逻辑。

Sources: [ElasticsearchHybridRetrievalStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/retrieval/impl/ElasticsearchHybridRetrievalStrategy.java#L45-L146)

### 3.4 默认回退策略

`DefaultHybridRetrievalStrategy` 是一个无关键词检索能力的回退实现，适用于测试环境或尚无对应策略的向量库（如 PgVector、Milvus）。其 `getDocumentsByKeywords` 方法直接返回空列表，最终结果仅来自向量检索。

Sources: [DefaultHybridRetrievalStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/retrieval/impl/DefaultHybridRetrievalStrategy.java#L33-L46)

---

## 四、融合算法

### 4.1 RRF（Reciprocal Rank Fusion）

`RrfFusionStrategy` 是默认的融合算法，实现了经典的 **倒数排名融合** 方法。其核心公式为：

$$\text{score}(d) = \sum_{i=1}^{n} \frac{1}{k + \text{rank}_i(d)}$$

其中 $k=60$ 为平滑常数，$\text{rank}_i(d)$ 为文档 $d$ 在第 $i$ 个结果列表中的排名（从 1 开始）。

**算法特点**：
- **不依赖原始分数**：RRF 仅使用排名信息，不依赖不同检索方法返回的相似度分数，天然解决了向量检索（余弦相似度 0-1）与关键词检索（BM25 分数 0-∞）分数尺度不统一的问题
- **多列表支持**：`FusionStrategy` 接口使用可变参数 `List<Document>...`，理论上支持融合任意多个检索通道的结果
- **文档去重**：通过文档 ID 哈希表实现跨列表去重，同一文档在多个列表中出现时其 RRF 分数会累加

Sources: [RrfFusionStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/fusion/impl/RrfFusionStrategy.java#L29-L89)

### 4.2 加权平均融合（预留）

`WeightedAverageStrategy` 是为未来扩展预留的融合策略框架。当前实现直接抛出 `UnsupportedOperationException`，开发者可基于此骨架实现自定义的加权融合逻辑。

**实现建议**：如果需要实现加权平均融合，可利用 `HybridSearchRequest` 中已定义的 `vectorWeight` 和 `keywordWeight` 参数，在各结果列表上根据原始相似度分数加权计算最终排序。

Sources: [WeightedAverageStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/fusion/impl/WeightedAverageStrategy.java#L23-L31)

---

## 五、配置参考

### 5.1 核心配置项

所有向量库与混合检索配置均位于 `spring.ai.alibaba.data-agent` 前缀下：

```yaml
spring:
  ai:
    # Spring AI 官方属性 - 向量存储类型
    vectorstore:
      type: simple  # simple | elasticsearch
      elasticsearch:
        index-name: spring-ai-document-index  # ES 索引名称
    # DataAgent 自定义属性
    alibaba:
      data-agent:
        # 向量检索全局参数
        vector-store:
          table-topk-limit: 10              # 表结构召回数量上限
          table-similarity-threshold: 0.2   # 表结构相似度阈值（较低以保证不漏召）
          default-topk-limit: 8             # 知识/术语召回数量上限
          default-similarity-threshold: 0.4 # 知识/术语相似度阈值
          batch-del-topk-limit: 5000        # 批量删除每批数量
          # 混合检索配置
          enable-hybrid-search: false       # 是否启用混合检索
          elasticsearch-min-score: 0.5      # ES 关键词搜索最小分数
        # 融合策略配置（全局属性）
        fusion-strategy: rrf               # rrf | weighted
```

### 5.2 配置决策矩阵

| 场景 | `vectorstore.type` | `enable-hybrid-search` | `fusion-strategy` | 预期行为 |
|:---|:---|:---|:---|:---|
| **开发/测试** | `simple` | `false` | — | 纯向量检索，数据存本地 JSON |
| **生产 + 纯语义** | `elasticsearch` | `false` | — | 仅向量相似度检索 |
| **生产 + 混合检索** | `elasticsearch` | `true` | `rrf` | 向量 + 关键词并行检索 + RRF 融合 |
| **自定义融合** | `elasticsearch` | `true` | `weighted` | 需实现 WeightedAverageStrategy |

### 5.3 Elasticsearch 连接配置

当使用 Elasticsearch 时，需额外配置连接参数（遵循 Spring AI Elasticsearch 自动配置规范）：

```yaml
spring:
  ai:
    vectorstore:
      type: elasticsearch
      elasticsearch:
        index-name: spring-ai-document-index
        uris: http://localhost:9200
        username: elastic
        password: changeme
```

Maven 依赖已在 `pom.xml` 中声明，包括 `spring-ai-starter-vector-store-elasticsearch`、`elasticsearch-java`（8.18.0）和 `elasticsearch-rest-client`。

Sources: [pom.xml](data-agent-management/pom.xml#L311-L326), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L257-L298), [FusionStrategyFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/factory/FusionStrategyFactory.java#L34-L35)

---

## 六、扩展指南：接入新的向量数据库

### 6.1 扩展路径概览

```mermaid
flowchart LR
    A[1. 添加依赖] --> B[2. 配置 VectorStore]
    B --> C{需要混合检索?}
    C -->|是| D[3. 实现 HybridRetrievalStrategy]
    C -->|否| E[完成: 仅向量检索]
    D --> F{需要自定义融合?}
    F -->|是| G[4. 实现 FusionStrategy]
    F -->|否| H[完成: 使用默认 RRF]

    style A fill:#e1f5fe
    style D fill:#fff3e0
    style G fill:#f3e5f5
```

### 6.2 第一步：实现 VectorStore Bean

对于 Spring AI 已支持的向量库（如 PgVector、Milvus、Chroma 等），只需添加对应的 `spring-ai-starter-vector-store-*` 依赖并配置连接参数，Spring Boot 自动配置会创建 `VectorStore` Bean。系统会自动注入到 `AgentVectorStoreServiceImpl` 中。

对于 Spring AI 尚未支持的向量库，需自行实现 `VectorStore` 接口并注册为 Spring Bean。

### 6.3 第二步：实现混合检索策略（可选）

如果目标向量库**原生支持混合检索**（如 Milvus 2.4+ 的 Hybrid Search），建议直接在策略实现中调用原生 API，而非走模板方法的客户端融合。这能获得更好的性能和更精确的融合效果。

```java
public class MilvusHybridRetrievalStrategy extends AbstractHybridRetrievalStrategy {

    public MilvusHybridRetrievalStrategy(ExecutorService executorService, 
                                          VectorStore vectorStore,
                                          FusionStrategy fusionStrategy) {
        super(executorService, vectorStore, fusionStrategy);
    }

    @Override
    public List<Document> retrieve(HybridSearchRequest request) {
        // 直接调用 Milvus 原生混合检索 API，跳过模板方法
        // Milvus 服务端会执行 RRF 融合
        // ...
    }

    @Override
    public List<Document> getDocumentsByKeywords(HybridSearchRequest request) {
        // 如直接重写 retrieve，则此方法可不实现
        return Collections.emptyList();
    }
}
```

### 6.4 第三步：注册工厂逻辑

在 `HybridRetrievalStrategyFactory.getObject()` 方法中添加新的类型判断分支：

```java
@Override
public HybridRetrievalStrategy getObject() throws Exception {
    if ("elasticsearch".equalsIgnoreCase(vectorStoreType)) {
        // 现有 ES 逻辑
    } else if ("milvus".equalsIgnoreCase(vectorStoreType)) {
        return new MilvusHybridRetrievalStrategy(executorService, vectorStore, fusionStrategy);
    } else {
        // 默认回退
    }
}
```

### 6.5 第四步：实现自定义融合策略（可选）

若需新的融合算法，实现 `FusionStrategy` 接口并在 `FusionStrategyFactory` 中注册：

```java
public class MyCustomFusionStrategy implements FusionStrategy {
    @Override
    public List<Document> fuseResults(int topK, List<Document>... resultLists) {
        // 自定义融合逻辑
    }
}
```

Sources: [HybridRetrievalStrategyFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/factory/HybridRetrievalStrategyFactory.java#L60-L81), [FusionStrategyFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/factory/FusionStrategyFactory.java#L42-L58), [FusionStrategy.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/hybrid/fusion/FusionStrategy.java#L23-L28)

---

## 七、在工作流中的应用

混合检索并非独立运行，而是嵌入在 DataAgent 的工作流节点中。`EvidenceRecallNode`（证据召回节点）是核心消费方，它在以下场景中触发向量检索：

1. **业务知识召回**：当用户提问中涉及专业术语（如"GMV"、"复购率"），系统检索 `businessTerm` 类型的文档，将术语定义注入上下文
2. **智能体知识库召回**：检索 `agentKnowledge` 类型的文档，获取背景知识、SOP 文档或 Q&A 对
3. **表结构召回**：在 `SchemaRecallNode` 中检索 `table` / `column` 类型的文档，定位相关的数据表和列信息

检索入口统一为 `AgentVectorStoreServiceImpl.search()`，该方法自动处理过滤条件构建、混合检索路由等逻辑，对上层节点完全透明。

Sources: [EvidenceRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/EvidenceRecallNode.java#L51-L99), [AgentVectorStoreServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/AgentVectorStoreServiceImpl.java#L62-L92)

---

## 下一步

- 如需了解知识文档的上传与管理流程，请参阅 [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian)
- 如需了解证据召回节点如何在工作流中使用检索结果，请参阅 [数据准备阶段：意图识别、证据召回与查询增强](7-shu-ju-zhun-bei-jie-duan-yi-tu-shi-bie-zheng-ju-zhao-hui-yu-cha-xun-zeng-qiang)
- 如需了解完整的配置参考，请参阅 [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)
- 如需了解 MCP 服务器如何对外暴露检索能力，请参阅 [MCP 服务器集成](19-mcp-fu-wu-qi-ji-cheng)