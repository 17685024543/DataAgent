DataAgent 支持同时管理多个大语言模型（LLM）配置，并可在不重启服务的前提下**即时切换**当前生效的模型。本文档深入剖析这一机制的架构设计、核心组件和实现原理，帮助开发者理解如何在运行时安全地完成模型替换。

## 整体架构概览

多模型调度与热切换的核心思想是**配置与实例分离**：模型配置持久化在数据库中，而模型实例以懒加载方式缓存在内存中。当用户通过前端激活某个配置时，系统清除内存缓存，下次调用时自动以新配置重建模型实例。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 45}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    subgraph Frontend["前端 (Vue3)"]
        ModelConfigPage["ModelConfig.vue<br/>模型配置管理页面"]
    end

    subgraph Controller["Controller 层"]
        MCC["ModelConfigController"]
    end

    subgraph Service["Service 层"]
        MCOS["ModelConfigOpsService<br/>操作编排服务"]
        MCDS["ModelConfigDataServiceImpl<br/>数据存取服务"]
    end

    subgraph Core["核心调度层"]
        AMR["AiModelRegistry<br/>模型注册中心"]
        DMF["DynamicModelFactory<br/>动态模型工厂"]
    end

    subgraph DB["数据层"]
        MCM["ModelConfigMapper<br/>(MyBatis)"]
        MySQL[("model_config 表")]
    end

    subgraph Usage["模型使用层"]
        LS["LlmService 接口"]
        BLS["BlockLlmService"]
        SLS["StreamLlmService"]
        LSF["LlmServiceFactory"]
    end

    ModelConfigPage -->|"REST API"| MCC
    MCC -->|"增删改查"| MCDS
    MCC -->|"激活/热刷新"| MCOS
    MCOS -->|"更新数据库"| MCDS
    MCOS -->|"清除缓存"| AMR
    MCDS -->|"SQL 操作"| MCM
    MCM --> MySQL
    AMR -->|"懒加载创建"| DMF
    DMF -->|"读取活动配置"| MCDS
    LSF -->|"根据配置创建"| BLS
    LSF -->|"根据配置创建"| SLS
    BLS -->|"使用"| AMR
    SLS -->|"使用"| AMR

    style Frontend fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937
    style Controller fill:#DBEAFE,stroke:#2563EB,stroke-width:1px,color:#1F2937
    style Service fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937
    style Core fill:#E0F7FA,stroke:#06B6D4,stroke-width:1.5px,color:#1F2937
    style DB fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937
    style Usage fill:#F3E8FF,stroke:#9333EA,stroke-width:1px,color:#1F2937
```

数据流向可以概括为三个阶段：**配置持久化**（数据库）、**模型实例化**（懒加载工厂）和**运行时调用**（LLM 服务抽象层）。

Sources: [AiModelRegistry.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/AiModelRegistry.java#L1-L160), [DynamicModelFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/DynamicModelFactory.java#L1-L166), [ModelConfigOpsService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigOpsService.java#L1-L190)

## 核心组件详解

### 模型配置数据模型

系统支持两种模型类型，它们是整个调度体系的基本分类维度：

| 模型类型 | 枚举值 | 用途 | 使用场景 |
|---------|--------|------|---------|
| 对话模型 | `CHAT` | 自然语言对话、SQL 生成、代码生成等推理任务 | 工作流中每个 LLM 节点的核心引擎 |
| 嵌入模型 | `EMBEDDING` | 文本向量化，用于语义检索 | 业务知识、智能体知识的向量化入库与召回 |

每条模型配置记录包含以下核心字段：

| 字段 | 类型 | 说明 |
|------|------|------|
| `provider` | String | 厂商标识（如 `openai`、`deepseek`、`qwen`），用于前端展示 |
| `baseUrl` | String | 兼容 OpenAI 协议的 API 基地址 |
| `apiKey` | String | API 密钥 |
| `modelName` | String | 模型名称（如 `deepseek-chat`、`gpt-4`） |
| `modelType` | String | `CHAT` 或 `EMBEDDING` |
| `completionsPath` | String | 对话接口的自定义路径（可选） |
| `embeddingsPath` | String | 嵌入接口的自定义路径（可选） |
| `temperature` | Double | 生成温度参数，默认 `0.0` |
| `maxTokens` | Integer | 最大输出 Token 数，默认 `2000` |
| `isActive` | Boolean | 是否为当前启用的配置 |
| `proxyEnabled` | Boolean | 是否启用网络代理 |
| `proxyHost/Port/User/Password` | 多种 | 代理服务器连接信息 |

Sources: [ModelConfigDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/ModelConfigDTO.java#L1-L73), [ModelConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/ModelConfig.java#L1-L74), [ModelType.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/ModelType.java#L1-L56), [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L232-L271)

### AiModelRegistry — 模型注册中心

`AiModelRegistry` 是整个多模型调度体系的**中枢神经**，负责管理 `ChatClient` 和 `EmbeddingModel` 两个全局单例的生命周期。它采用 **双重检查锁定（Double-Checked Locking）** 的懒加载模式，确保线程安全的同时避免不必要的模型初始化。

**关键设计要点：**

- **缓存字段**使用 `volatile` 修饰，保证多线程间的可见性
- `getChatClient()` 方法在首次调用时，通过 `synchronized` 块确保只初始化一次
- 如果数据库中没有配置活动的对话模型，会直接抛出 `RuntimeException`，阻断系统启动
- `getEmbeddingModel()` 方法具有**兜底机制**：当没有配置嵌入模型时，返回一个 `DummyEmbeddingModel`，避免向量库初始化时崩溃
- `DummyEmbeddingModel.dimensions()` 返回 `1536`（OpenAI 的标准维度），用于"欺骗"向量库的初始化检查

Sources: [AiModelRegistry.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/AiModelRegistry.java#L38-L109)

### DynamicModelFactory — 动态模型工厂

`DynamicModelFactory` 的核心思想是**统一接口，多厂商兼容**。它通过 Spring AI 的 `OpenAiChatModel` / `OpenAiEmbeddingModel` 作为统一实现，仅通过 `baseUrl` 和 `apiKey` 等配置来适配不同的模型提供商。

这种设计的精髓在于：**所有兼容 OpenAI API 协议的厂商，都可以通过同一个客户端类接入**，切换厂商只需修改配置中的 `baseUrl` 和 `apiKey`。

创建流程如下：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A["接收 ModelConfigDTO"] --> B{"验证基本参数"}
    B -->|通过| C["构建 OpenAiApi<br/>(apiKey + baseUrl + 路径)"]
    B -->|失败| ERR["抛出异常"]
    C --> D{"是否启用代理?"}
    D -->|是| E["配置 Proxy RestClient<br/>和 Proxy WebClient"]
    D -->|否| F["使用默认 RestClient<br/>和 WebClient"]
    E --> G["构建 OpenAiApi 实例"]
    F --> G
    G --> H{"模型类型?"}
    H -->|CHAT| I["设置 OpenAiChatOptions<br/>(modelName, temperature, maxTokens)"]
    H -->|EMBEDDING| J["设置 OpenAiEmbeddingOptions<br/>(modelName)"]
    I --> K["创建 OpenAiChatModel"]
    J --> L["创建 OpenAiEmbeddingModel"]

    style A fill:#DBEAFE,stroke:#2563EB
    style ERR fill:#FEE2E2,stroke:#EF4444
    style K fill:#ECFDF3,stroke:#16A34A
    style L fill:#ECFDF3,stroke:#16A34A
```

**代理支持：** `DynamicModelFactory` 同时支持同步（Apache HttpClient 5）和异步（Reactor Netty）两种代理通道，分别用于 `RestClient`（阻塞调用）和 `WebClient`（流式调用），确保代理配置在两种调用模式下均生效。

Sources: [DynamicModelFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/DynamicModelFactory.java#L44-L108)

### LlmService — LLM 调用抽象层

`LlmService` 接口为工作流节点提供了统一的 LLM 调用入口。它有**两种实现**，由 `LlmServiceFactory` 根据配置 `llm-service-type` 决定注入哪个：

| 实现类 | 调用模式 | 特点 | 适用场景 |
|--------|---------|------|---------|
| `StreamLlmService` | 流式（`stream()`） | 返回 `Flux<ChatResponse>`，边生成边输出 | 默认模式，支持 SSE 流式响应 |
| `BlockLlmService` | 阻塞（`call()`） | 使用 `Mono.fromCallable()` 包装阻塞调用 | 调试场景或网络不稳定时使用 |

两种实现都通过 `AiModelRegistry.getChatClient()` 获取当前活动的 `ChatClient`，因此**模型切换对上层完全透明**——工作流节点无需感知底层模型的变更。

Sources: [LlmService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/llm/LlmService.java#L1-L42), [StreamLlmService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/llm/impls/StreamLlmService.java#L1-L45), [BlockLlmService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/llm/impls/BlockLlmService.java#L1-L48), [LlmServiceFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/llm/LlmServiceFactory.java#L1-L50)

## 热切换机制

热切换是本系统的核心能力之一。所谓"热切换"，是指在**不重启服务**的情况下，将当前生效的模型配置替换为另一条配置。整个过程涉及三层操作编排。

### 热切换流程

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
sequenceDiagram
    participant FE as 前端 (Vue3)
    participant Ctrl as ModelConfigController
    participant Ops as ModelConfigOpsService
    participant Data as ModelConfigDataServiceImpl
    participant Registry as AiModelRegistry
    participant Factory as DynamicModelFactory
    participant DB as MySQL

    FE->>Ctrl: POST /api/model-config/activate/{id}
    Ctrl->>Ops: activateConfig(id)
    Ops->>Data: findById(id)
    Data->>DB: SELECT * FROM model_config WHERE id=?
    DB-->>Data: ModelConfig 实体
    Data-->>Ops: ModelConfig 实体
    
    Ops->>Ops: refreshMemoryModel(type)
    alt 模型类型为 CHAT
        Ops->>Registry: refreshChat()
        Registry->>Registry: currentChatClient = null
    else 模型类型为 EMBEDDING
        Ops->>Registry: refreshEmbedding()
        Registry->>Registry: currentEmbeddingModel = null
    end
    
    Ops->>Data: switchActiveStatus(id, type)
    Data->>DB: UPDATE ... SET is_active=0<br/>WHERE model_type=? AND id!=?
    Data->>DB: UPDATE ... SET is_active=1<br/>WHERE id=?
    DB-->>Data: 完成
    Data-->>Ops: 完成
    Ops-->>Ctrl: 完成
    Ctrl-->>FE: 200 "模型切换成功！"
    
    Note over FE,Factory: 此时内存中缓存已清空，下一次 LLM 调用将触发重新初始化
    
    FE->>Ctrl: [后续的 LLM 调用请求]
    Ctrl->>Registry: getChatClient()
    Registry->>Registry: currentChatClient == null?
    Registry->>Data: getActiveConfigByType(CHAT)
    Data->>DB: SELECT ... WHERE is_active=1 AND model_type=?
    DB-->>Data: 新的 ModelConfigDTO
    Data-->>Registry: ModelConfigDTO
    Registry->>Factory: createChatModel(newConfig)
    Factory-->>Registry: 新 ChatModel 实例
    Registry->>Registry: ChatClient.builder(newChatModel).build()
    Registry-->>Ctrl: 新 ChatClient
```

### 关键设计：先清缓存，后更新数据库

请注意热切换的执行顺序是**有意为之**的：

1. **先清缓存** (`refreshMemoryModel`) — 确保内存中的旧模型实例被清除
2. **后更新数据库** (`switchActiveStatus`) — 确保数据库状态与内存一致

如果顺序颠倒（先更新数据库再清缓存），在并发场景下可能出现短暂的状态不一致：数据库已指向新配置，但内存中仍是旧模型。当前设计确保了即使清缓存后、更新数据库前发生异常，数据库状态不会被破坏。

Sources: [ModelConfigOpsService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigOpsService.java#L51-L80), [ModelConfigDataServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigDataServiceImpl.java#L51-L64)

### 配置更新与热刷新

除了显式切换配置外，**编辑当前活动配置**也会触发热刷新。`ModelConfigOpsService.updateAndRefresh()` 方法封装了这一复合操作：

```java
// 核心逻辑（简化示意）
public void updateAndRefresh(ModelConfigDTO dto) {
    // 1. 更新数据库（不处理热切换）
    ModelConfig entity = modelConfigDataService.updateConfigInDb(dto);
    
    // 2. 如果被更新的配置恰好是当前激活的，刷新内存
    if (Boolean.TRUE.equals(entity.getIsActive())) {
        refreshMemoryModel(entity.getModelType());
    }
}
```

这意味着用户修改了当前活动模型的 `modelName`、`baseUrl` 或 `apiKey` 后，系统会**自动重建模型实例**，无需额外操作。

Sources: [ModelConfigOpsService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigOpsService.java#L45-L56), [ModelConfigDataServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigDataServiceImpl.java#L77-L110)

## API 接口说明

模型配置管理通过 `ModelConfigController` 暴露 REST API，所有接口均以 `/api/model-config` 为前缀：

| HTTP 方法 | 路径 | 功能 | 是否触发热切换 |
|-----------|------|------|--------------|
| `GET` | `/list` | 获取所有模型配置列表 | 否 |
| `POST` | `/add` | 新增模型配置 | 否（仅入库，不激活） |
| `PUT` | `/update` | 更新模型配置 | 是（如果更新的是活动配置） |
| `DELETE` | `/{id}` | 删除模型配置 | 否（活动配置禁止删除） |
| `POST` | `/activate/{id}` | 激活指定配置 | 是（切换同类型的活动配置） |
| `POST` | `/test` | 测试模型连接 | 否（使用临时实例） |
| `GET` | `/check-ready` | 检查模型配置就绪状态 | 否 |

**安全约束：** 删除操作会检查目标配置是否为活动状态。如果正在使用中，系统将拒绝删除并提示用户先切换到其他配置。

Sources: [ModelConfigController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ModelConfigController.java#L1-L136)

## 连通性测试机制

在添加或修改模型配置后，用户可以通过"连接测试"功能验证配置是否正确。测试的核心特点是**隔离性**：它创建的模型实例是临时的，测试完成后即丢弃，不会影响系统当前正在运行的模型。

测试流程：
1. 接收前端提交的 `ModelConfigDTO`
2. 调用 `DynamicModelFactory` 创建**临时模型实例**
3. 对对话模型发送 `"Hello"` 文本，对嵌入模型发送 `"Test"` 文本
4. 校验返回结果是否有效
5. 解析错误信息，给出友好提示（如 401 鉴权失败、404 接口未找到、429 额度不足等）

Sources: [ModelConfigOpsService.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigOpsService.java#L93-L165)

## 支持的模型提供商

系统通过统一的 OpenAI 兼容协议接入模型服务，前端预置了以下常见提供商：

| 提供商 | 典型 baseUrl | 对话模型示例 | 嵌入模型示例 |
|--------|-------------|-------------|-------------|
| DeepSeek | `https://api.deepseek.com` | `deepseek-chat` | — |
| Qwen (通义千问) | `https://dashscope.aliyuncs.com/compatible-mode` | `qwen-plus` | `text-embedding-v4` |
| OpenAI | `https://api.openai.com` | `gpt-4` | `text-embedding-3-small` |
| SiliconFlow | `https://api.siliconflow.cn` | 多种开源模型 | 多种开源模型 |
| Custom | 用户自定义 | 任何兼容协议的模型 | 任何兼容协议的模型 |

**关键原则：** 只要模型服务兼容 OpenAI 的 `/v1/chat/completions` 或 `/v1/embeddings` 协议，就可以通过配置 `baseUrl`、`apiKey` 和 `modelName` 接入。对于非标准路径，可以通过 `completionsPath` 或 `embeddingsPath` 字段自定义。

Sources: [ModelConfig.vue](data-agent-frontend/src/views/ModelConfig.vue#L200-L260), [DynamicModelFactory.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/DynamicModelFactory.java#L44-L82)

## 配置最佳实践

### 环境变量与属性配置

系统运行时的默认 LLM 服务类型通过 `application.yml` 配置：

```yaml
spring:
  ai:
    alibaba:
      data-agent:
        llm-service-type: stream  # stream（默认）或 block
```

该配置映射到 `DataAgentProperties.llmServiceType`，由 `LlmServiceFactory` 读取以决定注入 `StreamLlmService` 还是 `BlockLlmService`。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L35-L36), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L33-L35)

### 使用建议

| 场景 | 建议 |
|------|------|
| **生产环境** | 始终使用 `stream` 模式，配合 SSE 流式输出获得最佳用户体验 |
| **调试问题** | 临时切换到 `block` 模式，便于观察完整的请求-响应链路 |
| **模型冗余** | 为同一类型配置多个模型，切换时无需手动输入配置 |
| **代理网络** | 在受限内网环境中启用代理配置，支持 HTTP Basic 认证 |
| **新模型接入** | 先使用"连接测试"验证配置正确性，再点击"启用" |

### 注意事项

1. **同类型互斥**：每种模型类型（CHAT / EMBEDDING）同一时刻只能有一个活动配置。激活新配置会自动禁用同类型的旧配置。
2. **活动配置不可删除**：删除活动配置前必须先切换到其他同类型配置。
3. **延迟生效**：热切换后，当前正在进行的请求不会中断。新配置在**下一次 LLM 调用**时生效。
4. **嵌入模型降级**：如果未配置嵌入模型，系统会使用 `DummyEmbeddingModel` 兜底，但向量检索功能不可用。

Sources: [ModelConfigDataServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/ModelConfigDataServiceImpl.java#L51-L64), [AiModelRegistry.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/AiModelRegistry.java#L96-L108)

## 相关页面

- 了解系统整体架构，请参阅 [系统架构总览](4-xi-tong-jia-gou-zong-lan)
- 了解工作流如何使用 LLM 服务，请参阅 [SQL分析阶段：计划生成、SQL生成与执行](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing)
- 了解流式输出与多轮对话机制，请参阅 [流式输出与多轮对话](13-liu-shi-shu-chu-yu-duo-lun-dui-hua)
- 了解向量检索如何使用嵌入模型，请参阅 [RAG 检索增强](16-rag-jian-suo-zeng-qiang)
- 查看完整配置参考，请参阅 [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)