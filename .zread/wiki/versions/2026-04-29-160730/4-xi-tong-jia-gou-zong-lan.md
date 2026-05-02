DataAgent 是一个基于 Spring AI Alibaba 构建的企业级智能数据分析 Agent，采用前后端分离架构，结合状态图工作流引擎实现智能数据分析流程。本文档从整体视角介绍系统的技术架构、核心组件和交互关系，帮助开发者快速理解系统全貌。

## 技术栈概览

DataAgent 采用现代化的技术栈，分为前端和后端两个独立模块：

| 层级 | 技术栈 | 版本 | 主要职责 |
|------|--------|------|----------|
| **前端** | Vue 3 + Vite + Element Plus | Vue 3.4+、Vite 5.x、Element Plus 2.9+ | 用户界面、交互体验、实时数据展示 |
| **后端** | Spring Boot + Spring AI + MyBatis | Spring Boot 3.4.8+、Spring AI 1.1.0、MyBatis 3.0.4 | 业务逻辑、工作流编排、AI 模型调用 |
| **数据库** | MySQL | 5.7+ | 管理数据存储、元数据管理 |
| **向量存储** | Simple VectorStore | 可扩展 | 语义检索、RAG 增强 |
| **Python 执行** | Docker/Local/AI 仿真 | Python 3.x | 深度分析、机器学习、数据可视化 |
| **可观测性** | Langfuse | 可选 | 调试、监控、性能分析 |

Sources: [pom.xml](pom.xml#L1-L80), [package.json](data-agent-frontend/package.json#L1-L47), [application.yml](data-agent-management/src/main/resources/application.yml#L1-L82)

## 系统架构分层

DataAgent 采用经典的分层架构设计，各层职责明确，支持独立扩展和部署：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 45}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TB
  subgraph PresentationLayer["展示层 (Presentation Layer)"]
    UserUI["用户界面 (Vue 3)"]
    AdminUI["管理界面"]
    MCPClient["MCP 客户端"]
  end

  subgraph AccessLayer["访问层 (Access Layer)"]
    RESTAPI["REST API (Spring WebFlux)"]
    SSE["SSE 流式输出"]
    MCPProtocol["MCP 协议"]
  end

  subgraph BusinessLayer["业务逻辑层 (Business Layer)"]
    subgraph Controllers["控制器层"]
      GraphController["GraphController"]
      AgentController["AgentController"]
      ModelController["ModelConfigController"]
      PromptController["PromptConfigController"]
    end
    
    subgraph Services["服务层"]
      GraphService["GraphService (工作流服务)"]
      AgentService["AgentService (智能体服务)"]
      ModelService["ModelService (模型管理)"]
      LlmService["LlmService (LLM 服务)"]
      VectorService["VectorService (向量检索)"]
    end
    
    subgraph DomainLogic["领域逻辑"]
      WorkflowEngine["工作流引擎"]
      NodeActions["节点动作"]
      Dispatchers["调度器"]
    end
  end

  subgraph DataLayer["数据层 (Data Layer)"]
    MetaDB[("管理数据库 (MySQL)")]
    VectorStore[("向量存储")]
    FileStorage[("文件存储")]
    BusinessDB[("业务数据源")]
  end

  subgraph ExternalServices["外部服务"]
    LLMProviders["LLM 服务提供商"]
    EmbeddingProviders["Embedding 模型"]
    PythonRuntime["Python 运行时"]
    LangfuseService["Langfuse 可观测性"]
  end

  UserUI --> RESTAPI
  UserUI --> SSE
  AdminUI --> RESTAPI
  MCPClient --> MCPProtocol
  
  RESTAPI --> Controllers
  SSE --> GraphController
  MCPProtocol --> MCPController
  
  Controllers --> Services
  Services --> DomainLogic
  
  DomainLogic --> MetaDB
  DomainLogic --> VectorStore
  DomainLogic --> FileStorage
  DomainLogic --> BusinessDB
  
  Services --> ExternalServices
  DomainLogic --> ExternalServices

  classDef presentation fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef access fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef business fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
  classDef external fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;

  class UserUI,AdminUI,MCPClient presentation
  class RESTAPI,SSE,MCPProtocol access
  class GraphController,AgentController,ModelController,PromptController,GraphService,AgentService,ModelService,LlmService,VectorService,WorkflowEngine,NodeActions,Dispatchers business
  class MetaDB,VectorStore,FileStorage,BusinessDB data
  class LLMProviders,EmbeddingProviders,PythonRuntime,LangfuseService external
```

Sources: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L1-L100), [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L1-L96)

## 核心组件架构

### 1. 前端架构

前端采用 Vue 3 组合式 API 设计，主要包含以下核心模块：

| 模块 | 组件 | 职责 |
|------|------|------|
| **视图层** | AgentList、AgentCreate、AgentDetail、AgentRun | 智能体管理、创建、配置、运行 |
| **路由管理** | Vue Router 4.x | 页面导航、权限控制、懒加载 |
| **状态管理** | SessionStateManager | 会话状态、用户偏好、临时数据 |
| **服务层** | AgentService、GraphService、ModelConfigService | API 调用、数据封装、错误处理 |
| **UI 组件** | Element Plus | 表格、表单、对话框、通知 |
| **流式处理** | SSE 客户端、Markdown 渲染器 | 实时数据流、报告展示、图表渲染 |

前端通过 REST API 和 SSE（Server-Sent Events）两种方式与后端交互：管理操作使用 REST API，实时分析使用 SSE 流式输出。

Sources: [App.vue](data-agent-frontend/src/App.vue#L1-L33), [routes.js](data-agent-frontend/src/router/routes.js#L1-L88)

### 2. 后端架构

后端基于 Spring Boot 3.4.8 构建，采用模块化设计：

| 模块 | 包路径 | 主要类 | 职责 |
|------|--------|--------|------|
| **控制器层** | `controller` | GraphController、AgentController | HTTP 请求处理、参数验证、响应封装 |
| **服务层** | `service` | GraphServiceImpl、AgentServiceImpl、LlmService | 业务逻辑、事务管理、服务编排 |
| **工作流引擎** | `workflow` | StateGraph、NodeAction、Dispatcher | 状态机编排、节点执行、流程控制 |
| **数据访问层** | `mapper`、`entity` | MyBatis Mapper、实体类 | 数据库操作、对象映射、缓存管理 |
| **配置层** | `config`、`properties` | DataAgentConfiguration、DataAgentProperties | 配置管理、属性绑定、依赖注入 |
| **工具层** | `util`、`strategy` | JsonParseUtil、FusionStrategy | 工具方法、策略模式实现 |
| **集成层** | `service/llm`、`service/vectorstore` | LlmService、VectorStoreService | 外部服务集成、模型调用、向量操作 |

Sources: [GraphServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/graph/GraphServiceImpl.java#L1-L100), [AiModelRegistry.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/aimodelconfig/AiModelRegistry.java#L1-L100)

### 3. 工作流引擎架构

DataAgent 的核心是基于 Spring AI Alibaba Graph 的状态图工作流引擎，支持复杂的多阶段分析流程：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
  subgraph InputPhase["输入阶段"]
    UserInput["用户输入"]
    MultiTurnContext["多轮对话上下文"]
  end

  subgraph IntentPhase["意图识别阶段"]
    IntentRecognition["意图识别节点"]
    IntentGate{"需要分析？"}
  end

  subgraph DataPrepPhase["数据准备阶段"]
    EvidenceRecall["证据召回节点"]
    QueryEnhance["查询增强节点"]
    SchemaRecall["Schema 召回节点"]
    TableRelation["表关系推理节点"]
  end

  subgraph PlanningPhase["计划生成阶段"]
    FeasibilityAssessment["可行性评估节点"]
    Planner["计划生成节点"]
    PlanExecutor["计划执行器节点"]
    HumanFeedback{"人工反馈？"}
    HumanFeedbackNode["人工反馈节点"]
  end

  subgraph ExecutionPhase["执行阶段"]
    StepSelect{"步骤选择"}
    
    subgraph SQLSubflow["SQL 子流程"]
      SQLGenerate["SQL 生成节点"]
      SemanticConsistency["语义一致性检查"]
      SQLExecute["SQL 执行节点"]
    end
    
    subgraph PythonSubflow["Python 子流程"]
      PythonGenerate["Python 代码生成"]
      PythonExecute["Python 执行节点"]
      PythonAnalyze["Python 分析节点"]
    end
  end

  subgraph OutputPhase["输出阶段"]
    ReportGenerate["报告生成节点"]
    StreamOutput["流式输出"]
  end

  UserInput --> IntentRecognition
  MultiTurnContext --> IntentRecognition
  IntentRecognition --> IntentGate
  
  IntentGate -->|是| EvidenceRecall
  IntentGate -->|否| End["结束"]
  
  EvidenceRecall --> QueryEnhance
  QueryEnhance --> SchemaRecall
  SchemaRecall --> TableRelation
  
  TableRelation --> FeasibilityAssessment
  FeasibilityAssessment --> Planner
  
  Planner --> PlanExecutor
  PlanExecutor --> HumanFeedback
  
  HumanFeedback -->|是| HumanFeedbackNode
  HumanFeedback -->|否| StepSelect
  
  HumanFeedbackNode -->|批准| StepSelect
  HumanFeedbackNode -->|拒绝| Planner
  
  StepSelect --> SQLGenerate
  StepSelect --> PythonGenerate
  StepSelect --> ReportGenerate
  
  SQLGenerate --> SemanticConsistency
  SemanticConsistency --> SQLExecute
  SQLExecute --> StepSelect
  
  PythonGenerate --> PythonExecute
  PythonExecute --> PythonAnalyze
  PythonAnalyze --> StepSelect
  
  ReportGenerate --> StreamOutput

  classDef input fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef intent fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef data fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;
  classDef planning fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
  classDef execution fill:#FFF8E1,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
  classDef output fill:#F0FDF4,stroke:#22C55E,stroke-width:1px,color:#1F2937;
  classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
  classDef terminal fill:#E5E7EB,stroke:#9CA3AF,stroke-width:1px,color:#1F2937;

  class UserInput,MultiTurnContext input
  class IntentRecognition intent
  class EvidenceRecall,QueryEnhance,SchemaRecall,TableRelation data
  class FeasibilityAssessment,Planner,PlanExecutor,HumanFeedbackNode planning
  class SQLGenerate,SemanticConsistency,SQLExecute,PythonGenerate,PythonExecute,PythonAnalyze execution
  class ReportGenerate,StreamOutput output
  class IntentGate,HumanFeedback,StepSelect decision
  class End terminal
```

**工作流核心特点**：
- **状态驱动**：基于 `OverAllState` 的状态传递，每个节点可读取和更新全局状态
- **条件分支**：通过 `Dispatcher` 实现动态路由，支持复杂逻辑判断
- **中断恢复**：支持人工反馈中断和基于 `threadId` 的恢复机制
- **流式输出**：每个节点支持流式输出，实时反馈处理进度

Sources: [IntentRecognitionNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/IntentRecognitionNode.java#L1-L80), [workflow/nodes](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/)

## 数据流架构

### 1. 请求处理流程

一个典型的用户请求经历以下处理流程：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
sequenceDiagram
  participant U as 用户界面
  participant C as GraphController
  participant G as GraphService
  participant W as 工作流引擎
  participant L as LLM 服务
  participant D as 数据存储

  U->>C: POST /api/stream/search
  C->>G: graphStreamProcess()
  G->>W: 创建 CompiledGraph 实例
  W->>L: 调用 LLM 进行意图识别
  L-->>W: 返回识别结果
  W->>D: 查询元数据、业务知识
  D-->>W: 返回数据
  W->>W: 执行工作流节点
  W-->>G: 流式输出处理结果
  G-->>C: SSE 事件流
  C-->>U: 实时数据推送
```

### 2. 数据存储架构

系统采用多数据源架构，满足不同数据需求：

| 数据存储 | 技术 | 数据类型 | 主要用途 |
|----------|------|----------|----------|
| **管理数据库** | MySQL 8.0 | 关系型数据 | 智能体配置、模型配置、用户数据、会话记录 |
| **业务数据源** | MySQL/PostgreSQL/Oracle/SQLServer | 业务数据 | Agent 分析的数据来源，支持多种数据库 |
| **向量存储** | Simple VectorStore | 向量数据 | 语义检索、知识库索引、RAG 增强 |
| **文件存储** | 本地文件系统/OSS | 文件数据 | 知识文档、上传文件、临时文件 |

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L1-L100), [docker-compose.yml](docker-file/docker-compose.yml#L1-L122)

## 部署架构

### 1. 开发环境部署

开发环境采用单机部署，适合本地开发和调试：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TB
  subgraph DevEnvironment["开发环境"]
    Frontend["Vue 开发服务器<br/>端口: 3000"]
    Backend["Spring Boot 应用<br/>端口: 8065"]
    MySQL["MySQL 数据库<br/>端口: 3306"]
    VectorStore["Simple VectorStore<br/>内存存储"]
  end

  subgraph ExternalServices["外部服务"]
    LLM["LLM 服务<br/>(DashScope/OpenAI)"]
    Embedding["Embedding 服务"]
  end

  Frontend -->|HTTP/SSE| Backend
  Backend -->|JDBC| MySQL
  Backend -->|内存| VectorStore
  Backend -->|HTTP| LLM
  Backend -->|HTTP| Embedding

  classDef dev fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef external fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;

  class Frontend,Backend,MySQL,VectorStore dev
  class LLM,Embedding external
```

### 2. 生产环境部署

生产环境采用 Docker 容器化部署，支持水平扩展：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TB
  subgraph ProductionEnv["生产环境"]
    subgraph LoadBalancer["负载均衡层"]
      Nginx["Nginx 反向代理<br/>端口: 80/443"]
    end
    
    subgraph AppLayer["应用层"]
      Frontend1["Vue 前端实例 1<br/>端口: 3000"]
      Frontend2["Vue 前端实例 2<br/>端口: 3001"]
      Backend1["Spring Boot 实例 1<br/>端口: 8065"]
      Backend2["Spring Boot 实例 2<br/>端口: 8066"]
    end
    
    subgraph DataLayer["数据层"]
      MySQLMaster["MySQL 主库"]
      MySQLSlave["MySQL 从库"]
      VectorDB["向量数据库<br/>(可选: Milvus/Pinecone)"]
      FileStorage["文件存储<br/>(OSS/MinIO)"]
    end
    
    subgraph ExternalServices["外部服务"]
      LLM["LLM 服务集群"]
      PythonRuntime["Python 运行时集群"]
      Langfuse["Langfuse 监控"]
    end
  end

  Nginx --> Frontend1
  Nginx --> Frontend2
  Nginx --> Backend1
  Nginx --> Backend2
  
  Frontend1 --> Backend1
  Frontend2 --> Backend2
  
  Backend1 --> MySQLMaster
  Backend2 --> MySQLMaster
  MySQLMaster --> MySQLSlave
  
  Backend1 --> VectorDB
  Backend2 --> VectorDB
  
  Backend1 --> FileStorage
  Backend2 --> FileStorage
  
  Backend1 --> LLM
  Backend2 --> LLM
  Backend1 --> PythonRuntime
  Backend2 --> PythonRuntime
  
  Backend1 --> Langfuse
  Backend2 --> Langfuse

  classDef loadbalancer fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef app fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
  classDef external fill:#F0FDF4,stroke:#22C55E,stroke-width:1px,color:#1F2937;

  class Nginx loadbalancer
  class Frontend1,Frontend2,Backend1,Backend2 app
  class MySQLMaster,MySQLSlave,VectorDB,FileStorage data
  class LLM,PythonRuntime,Langfuse external
```

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L1-L122), [Dockerfile-backend](docker-file/Dockerfile-backend), [Dockerfile-frontend](docker-file/Dockerfile-frontend)

## 扩展点设计

DataAgent 提供了多个扩展点，支持定制化开发和集成：

### 1. LLM 模型扩展

| 扩展点 | 接口/类 | 扩展方式 | 说明 |
|--------|--------|----------|------|
| **Chat 模型** | `ChatModel` | 实现 Spring AI 接口 | 支持任意 OpenAI 兼容模型 |
| **Embedding 模型** | `EmbeddingModel` | 实现 Spring AI 接口 | 支持向量模型集成 |
| **模型注册** | `AiModelRegistry` | 继承或重写 | 自定义模型选择和缓存策略 |
| **模型工厂** | `DynamicModelFactory` | 继承或重写 | 动态创建模型实例 |

### 2. 向量存储扩展

| 扩展点 | 接口/类 | 扩展方式 | 说明 |
|--------|--------|----------|------|
| **向量存储** | `VectorStore` | 实现 Spring AI 接口 | 支持 Milvus、Pinecone、Weaviate 等 |
| **检索策略** | `HybridRetrievalStrategy` | 继承抽象类 | 自定义混合检索策略 |
| **融合算法** | `FusionStrategy` | 实现接口 | 自定义检索结果融合算法 |

### 3. 工作流扩展

| 扩展点 | 接口/类 | 扩展方式 | 说明 |
|--------|--------|----------|------|
| **节点动作** | `NodeAction` | 实现接口 | 添加自定义分析节点 |
| **调度器** | `Dispatcher` | 实现接口 | 自定义流程路由逻辑 |
| **状态策略** | `KeyStrategy` | 实现接口 | 自定义状态键管理 |

### 4. 集成扩展

| 扩展点 | 接口/类 | 扩展方式 | 说明 |
|--------|--------|----------|------|
| **MCP 服务** | `McpServerService` | 继承或重写 | 扩展 MCP 工具集 |
| **文件存储** | `FileStorageService` | 实现接口 | 支持 OSS、S3 等存储 |
| **Python 执行** | `CodePoolExecutorService` | 实现接口 | 自定义 Python 执行环境 |

Sources: [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L100-L200), [service/llm](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/llm/), [service/vectorstore](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/vectorstore/)

## 关键设计决策

### 1. 为什么选择状态图工作流？

- **可视化**：状态图提供直观的流程可视化，便于理解和调试
- **灵活性**：支持复杂的条件分支、循环和中断恢复
- **可扩展性**：节点可独立开发、测试和部署
- **状态管理**：统一的 OverAllState 管理，避免状态分散

### 2. 为什么采用 SSE 流式输出？

- **实时性**：用户可实时看到分析进度和中间结果
- **用户体验**：避免长时间等待，提升交互体验
- **资源效率**：支持客户端主动断开连接，释放服务器资源
- **兼容性**：SSE 是标准 HTTP 协议，易于实现和调试

### 3. 为什么支持多种 Python 执行环境？

- **安全性**：Docker 隔离提供安全的代码执行环境
- **性能**：本地执行适合开发环境，延迟更低
- **灵活性**：AI 仿真执行可在无 Python 环境下运行
- **可扩展性**：支持自定义执行器实现

## 下一步阅读

基于本文档的架构概述，建议按以下顺序深入学习：

1. **[前端架构与组件](5-qian-duan-jia-gou-yu-zu-jian)** - 深入了解 Vue 3 前端实现细节
2. **[状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)** - 理解工作流引擎的核心机制
3. **[数据准备阶段](7-shu-ju-zhun-bei-jie-duan-yi-tu-shi-bie-zheng-ju-zhao-hui-yu-cha-xun-zeng-qiang)** - 学习意图识别、证据召回和查询增强
4. **[多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)** - 掌握模型管理和切换机制
5. **[流式输出与多轮对话](13-liu-shi-shu-chu-yu-duo-lun-dui-hua)** - 理解实时通信和会话管理

## 附录：项目目录结构

```
data-agent-main/
├── data-agent-frontend/          # Vue 3 前端项目
│   ├── src/                      # 源代码
│   │   ├── components/           # 组件库
│   │   ├── views/                # 页面视图
│   │   ├── services/             # API 服务
│   │   ├── router/               # 路由配置
│   │   └── styles/               # 样式文件
│   ├── public/                   # 静态资源
│   └── package.json              # 前端依赖
├── data-agent-management/        # Spring Boot 后端项目
│   ├── src/main/java/            # Java 源代码
│   │   └── com/alibaba/cloud/ai/dataagent/
│   │       ├── controller/       # REST 控制器
│   │       ├── service/          # 业务服务
│   │       ├── workflow/         # 工作流引擎
│   │       ├── config/           # 配置类
│   │       └── ...               # 其他模块
│   ├── src/main/resources/       # 配置文件
│   │   ├── application.yml       # 应用配置
│   │   ├── sql/                  # SQL 脚本
│   │   └── prompts/              # 提示词模板
│   └── pom.xml                   # Maven 配置
├── docker-file/                  # Docker 配置
│   ├── Dockerfile-backend        # 后端镜像
│   ├── Dockerfile-frontend       # 前端镜像
│   ├── docker-compose.yml        # 容器编排
│   └── config/                   # 配置文件
├── docs/                         # 项目文档
├── img/                          # 图片资源
└── pom.xml                       # 父项目配置
```

通过本架构概述，开发者可以快速理解 DataAgent 的整体设计，为后续深入学习和开发奠定基础。系统采用模块化设计，各组件职责清晰，支持灵活扩展和定制化开发。