欢迎来到 **Spring AI Alibaba DataAgent** 项目文档！本页面将为您全面介绍 DataAgent 的项目定位、核心特性、系统架构和技术栈，帮助您快速建立对项目的整体认知。

## 项目简介与定位

**DataAgent** 是一个基于 **Spring AI Alibaba Graph** 打造的企业级智能数据分析 Agent，它超越了传统的 Text-to-SQL 工具，进化为一个能够执行 **Python 深度分析**、生成 **多维度图表报告** 的 AI 智能数据分析师。

系统采用高度可扩展的架构设计，**全面兼容 OpenAI 接口规范**的对话模型与 Embedding 模型，并支持**灵活挂载任意向量数据库**。无论是私有化部署还是接入主流大模型服务（如 Qwen、Deepseek），都能轻松适配，为企业提供灵活、可控的智能数据分析解决方案。

同时，本项目原生支持 **MCP (Model Context Protocol)**，可作为 MCP 服务器无缝集成到 Claude Desktop 等支持 MCP 的生态工具中。

Sources: [README.md](README.md#L29-L45)

## 核心特性

DataAgent 提供了丰富的智能数据分析能力，以下是其核心特性的详细说明：

| 特性 | 说明 | 典型应用场景 |
| :--- | :--- | :--- |
| **智能数据分析** | 基于 StateGraph 的 Text-to-SQL 转换，支持复杂的多表查询和多轮对话意图理解 | 用户用自然语言提问，系统自动生成并执行 SQL 查询 |
| **Python 深度分析** | 内置 Docker/Local Python 执行器，自动生成并执行 Python 代码进行统计分析与机器学习预测 | 数据可视化、统计建模、预测分析 |
| **智能报告生成** | 分析结果自动汇总为包含 ECharts 图表的 HTML/Markdown 报告，所见即所得 | 自动生成包含图表的分析报告 |
| **人工反馈机制** | 独创的 Human-in-the-loop 机制，支持用户在计划生成阶段进行干预和调整 | 关键决策点的人工审核与确认 |
| **RAG 检索增强** | 集成向量数据库，支持对业务元数据、术语库的语义检索，提升 SQL 生成准确率 | 复杂业务术语理解和表结构召回 |
| **多模型调度** | 内置模型注册表，支持运行时动态切换不同的 LLM 和 Embedding 模型 | 多模型对比测试、成本优化 |
| **MCP 服务器** | 遵循 MCP 协议，支持作为 Tool Server 对外提供 NL2SQL 和智能体管理能力 | 与 Claude Desktop 等工具集成 |
| **API Key 管理** | 完善的 API Key 生命周期管理，支持细粒度的权限控制 | 多租户环境下的权限隔离 |

Sources: [README.md](README.md#L47-L76)

## 系统架构概览

DataAgent 采用分层架构设计，包含客户端层、接入层、业务管理层、数据存储层、LLM 服务层和执行器层。以下是系统的总体架构图：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 45}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
  subgraph Clients[Clients]
    UserUI[data-agent-frontend UI]
    AdminUI[Admin Console]
    MCPClient[MCP Client]
  end

  subgraph Access[Access Layer]
    RestAPI[REST API]
    SSE[SSE Stream]
  end

  subgraph Management[data-agent-management Spring Boot]
    GraphCtl[GraphController]
    AgentCtl[AgentController]
    PromptCtl[PromptConfigController]
    ModelCtl[ModelConfigController]
    GraphSvc[GraphServiceImpl]
    Context[MultiTurnContextManager]
    Graph[StateGraph Workflow]
    LlmSvc[LlmService]
    ModelRegistry[AiModelRegistry]
    VectorSvc[AgentVectorStoreService]
    Hybrid[HybridRetrievalStrategy]
    CodePool[CodePoolExecutorService]
    McpSvc[McpServerService]
    LangfuseSvc[LangfuseService]
  end

  subgraph Observability[Observability]
    Langfuse[Langfuse Platform]
  end

  subgraph Data[Data Storage]
    BizDB[(Business DB)]
    MetaDB[(Management DB)]
    VectorDB[(Vector Store)]
    Files[(Knowledge Files)]
  end

  subgraph LLMs[LLM Providers]
    ChatLLM[Chat Model]
    EmbeddingLLM[Embedding Model]
  end

  subgraph Exec[Python Runtime]
    Docker[Docker Executor]
    Local[Local Executor]
    AISim[AI Simulation Executor]
  end

  UserUI --> RestAPI
  UserUI --> SSE
  AdminUI --> RestAPI
  MCPClient --> McpSvc
  RestAPI --> AgentCtl
  RestAPI --> PromptCtl
  RestAPI --> ModelCtl
  SSE --> GraphCtl
  GraphCtl --> GraphSvc
  GraphSvc --> Context
  GraphSvc --> Graph
  Graph --> LlmSvc
  GraphSvc --> VectorSvc
  VectorSvc --> Hybrid
  VectorSvc --> VectorDB
  VectorSvc --> Files
  Graph --> BizDB
  GraphSvc --> ModelRegistry
  ModelRegistry --> ChatLLM
  ModelRegistry --> EmbeddingLLM
  GraphSvc --> CodePool
  CodePool --> Docker
  CodePool --> Local
  CodePool --> AISim
  GraphSvc --> LangfuseSvc
  LangfuseSvc --> Langfuse
  AgentCtl --> MetaDB
  PromptCtl --> MetaDB
  ModelCtl --> MetaDB

  classDef client fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef access fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef api fill:#DBEAFE,stroke:#2563EB,stroke-width:1px,color:#1F2937;
  classDef service fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef workflow fill:#F0FDF4,stroke:#22C55E,stroke-width:1.5px,color:#1F2937;
  classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
  classDef llm fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;
  classDef exec fill:#FFE4E6,stroke:#EF4444,stroke-width:1px,color:#1F2937;
  classDef observability fill:#F3E8FF,stroke:#9333EA,stroke-width:1px,color:#1F2937;

  class UserUI,AdminUI,MCPClient client
  class RestAPI,SSE access
  class GraphCtl,AgentCtl,PromptCtl,ModelCtl api
  class GraphSvc,Context,LlmSvc,ModelRegistry,VectorSvc,Hybrid,CodePool,McpSvc,LangfuseSvc service
  class Graph workflow
  class BizDB,MetaDB,VectorDB,Files data
  class ChatLLM,EmbeddingLLM llm
  class Docker,Local,AISim exec
  class Langfuse observability

  style Clients fill:#FFF7ED,stroke:#D97706,stroke-width:1.5px
  style Access fill:#EFF6FF,stroke:#0284C7,stroke-width:1.5px
  style Management fill:#F0FDF4,stroke:#16A34A,stroke-width:1.5px
  style Data fill:#FFFBEB,stroke:#F59E0B,stroke-width:1.5px
  style LLMs fill:#ECFEFF,stroke:#06B6D4,stroke-width:1.5px
  style Exec fill:#FFF1F2,stroke:#EF4444,stroke-width:1.5px
  style Observability fill:#FAF5FF,stroke:#9333EA,stroke-width:1.5px
```

### 架构层次说明

1. **客户端层（Clients）**：包括用户界面、管理控制台和 MCP 客户端，提供多样化的交互方式
2. **接入层（Access Layer）**：通过 REST API 和 SSE 流式接口实现前后端通信
3. **业务管理层（Management）**：核心业务逻辑层，包含工作流引擎、模型调度、向量检索等服务
4. **数据存储层（Data Storage）**：存储业务数据、管理元数据、向量数据和知识文件
5. **LLM 服务层（LLM Providers）**：集成各类大语言模型，支持对话和嵌入模型
6. **执行器层（Python Runtime）**：支持 Docker、本地和 AI 模拟三种 Python 执行环境

Sources: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#L1-L100)

## 技术栈

### 前端技术栈

| 技术 | 版本 | 用途 |
| :--- | :--- | :--- |
| **Vue 3** | 3.4.0+ | 响应式前端框架 |
| **Vite** | 5.0.0+ | 现代化构建工具 |
| **Element Plus** | 2.9.11+ | UI 组件库 |
| **ECharts** | 6.0.0+ | 数据可视化图表库 |
| **TypeScript** | 5.0.0+ | 类型安全的 JavaScript |
| **Axios** | 1.6.0+ | HTTP 客户端 |

Sources: [data-agent-frontend/package.json](data-agent-frontend/package.json#L1-L47)

### 后端技术栈

| 技术 | 版本 | 用途 |
| :--- | :--- | :--- |
| **Spring Boot** | 3.4.8+ | 后端应用框架 |
| **Spring AI Alibaba** | 1.1.0.0 | AI 能力集成框架 |
| **MyBatis** | 2.3.2+ | 数据持久化框架 |
| **Java** | 17+ | 编程语言 |
| **MySQL** | 5.7+ | 关系型数据库 |
| **Druid** | - | 数据库连接池 |

Sources: [data-agent-management/pom.xml](data-agent-management/pom.xml#L1-L80), [README.md](README.md#L1-L20)

### AI 与向量存储

| 技术 | 说明 |
| :--- | :--- |
| **Spring AI** | 统一 AI 模型接入抽象 |
| **向量数据库** | 支持内存向量库、PGvector、Elasticsearch 等多种实现 |
| **Embedding 模型** | 支持 OpenAI 接口规范的各类嵌入模型 |

## 项目结构

DataAgent 采用模块化设计，主要包含以下核心模块：

```
DataAgent/
├── data-agent-frontend/          # 前端模块（Vue 3）
│   ├── src/
│   │   ├── components/           # 通用组件
│   │   ├── views/                # 页面视图
│   │   ├── services/             # API 服务层
│   │   ├── router/               # 路由配置
│   │   └── styles/               # 样式文件
│   └── package.json              # 前端依赖配置
│
├── data-agent-management/        # 后端管理模块（Spring Boot）
│   ├── src/main/java/
│   │   └── com/alibaba/cloud/ai/dataagent/
│   │       ├── controller/       # REST API 控制器
│   │       ├── service/          # 业务服务层
│   │       ├── workflow/         # 工作流引擎
│   │       │   ├── node/         # 工作流节点实现
│   │       │   └── dispatcher/   # 节点调度器
│   │       ├── entity/           # 数据实体
│   │       ├── mapper/           # 数据访问层
│   │       └── config/           # 配置类
│   └── pom.xml                   # 后端依赖配置
│
├── docker-file/                  # Docker 部署配置
│   ├── Dockerfile-backend        # 后端容器配置
│   ├── Dockerfile-frontend       # 前端容器配置
│   └── docker-compose.yml        # 容器编排配置
│
├── docs/                         # 项目文档
│   ├── QUICK_START.md            # 快速开始指南
│   ├── ARCHITECTURE.md           # 架构设计文档
│   └── DEVELOPER_GUIDE.md        # 开发者指南
│
└── README.md                     # 项目说明文档
```

Sources: [项目目录结构](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent), [data-agent-frontend/src](data-agent-frontend/src)

## 核心工作流

DataAgent 的核心是一个基于 **StateGraph** 的智能分析工作流，它定义了从用户提问到生成报告的完整处理流程：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
  Start([开始]) --> BuildCtx[构建多轮上下文]
  BuildCtx --> Intent[意图识别节点]
  Intent --> IntentGate{需要分析?}
  IntentGate -->|否| End([结束])
  IntentGate -->|是| Evidence[证据召回节点]
  Evidence --> Rewrite[查询增强节点]
  Rewrite --> Schema[Schema 召回节点]
  Schema --> Relation[表关系推理节点]
  Relation --> RelGate{关系推理成功?}
  RelGate -->|重试| Relation
  RelGate --> Feasible[可行性评估节点]
  Feasible --> FeasibleGate{可行?}
  FeasibleGate -->|否| End
  FeasibleGate -->|是| Planner[计划生成节点]
  Planner --> PlanValidate[计划验证]
  PlanValidate -->|无效| Planner
  PlanValidate --> HumanGate{人工审核?}
  HumanGate -->|是| Human[人工反馈节点]
  HumanGate -->|否| StepSelect[选择下一步]

  Human -->|同意| StepSelect
  Human -->|拒绝| Planner

  StepSelect --> SQLGate{SQL 步骤?}
  SQLGate -->|是| SQLGen[SQL 生成节点]
  SQLGen --> SemCheck[语义一致性检查]
  SemCheck --> SemGate{语义正确?}
  SemGate -->|否| SQLGen
  SemGate --> SQLExec[SQL 执行节点]
  SQLExec --> SQLGate2{执行成功?}
  SQLGate2 -->|否| SQLGen
  SQLGate2 --> StoreSQL[存储 SQL 结果]
  StoreSQL --> StepSelect

  StepSelect --> PyGate{Python 步骤?}
  PyGate -->|是| PyGen[Python 代码生成节点]
  PyGen --> PyExec[Python 执行节点]
  PyExec --> PyGate2{执行成功?}
  PyGate2 -->|否| PyGen
  PyGate2 --> PyAnalyze[Python 分析节点]
  PyAnalyze --> StorePy[存储分析结果]
  StorePy --> StepSelect

  StepSelect --> ReportGate{报告步骤?}
  ReportGate -->|是| Report[报告生成节点]
  ReportGate -->|否| End
  Report --> End

  classDef input fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef retrieval fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;
  classDef planning fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
  classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
  classDef execution fill:#FFF8E1,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
  classDef data fill:#FEF3C7,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef feedback fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
  classDef output fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
  classDef terminal fill:#E5E7EB,stroke:#9CA3AF,stroke-width:1px,color:#1F2937;

  class Start,End terminal
  class BuildCtx,Intent input
  class Evidence,Rewrite,Schema,Relation retrieval
  class Feasible,Planner,PlanValidate,StepSelect planning
  class IntentGate,RelGate,FeasibleGate,HumanGate,SQLGate,SemGate,SQLGate2,PyGate,PyGate2,ReportGate decision
  class Human feedback
  class SQLGen,SemCheck,SQLExec,PyGen,PyExec,PyAnalyze execution
  class StoreSQL,StorePy data
  class Report output
```

### 工作流关键阶段

1. **数据准备阶段**：意图识别、证据召回与查询增强
2. **Schema 阶段**：表结构召回与关系推理
3. **SQL 分析阶段**：计划生成、SQL 生成与执行
4. **Python 分析阶段**：代码生成、执行与分析
5. **报告生成阶段**：报告合成与输出

Sources: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#L100-L200), [data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node)

## 适用场景

DataAgent 适用于以下典型场景：

### 1. 企业数据分析平台
- 业务人员用自然语言查询数据，无需编写 SQL
- 自动生成包含图表的分析报告
- 支持多轮对话深入分析数据

### 2. 数据中台智能查询层
- 作为数据中台的智能查询入口
- 支持多数据源接入和统一查询
- 集成业务知识库，提升查询准确性

### 3. AI 应用开发平台
- 作为 MCP 服务器提供 NL2SQL 能力
- 支持自定义工作流和节点扩展
- 完善的 API 接口，易于集成

### 4. 数据科学工作台
- 自动生成 Python 分析代码
- 支持统计分析和机器学习预测
- 代码执行环境隔离（Docker）

## 快速体验

想要快速体验 DataAgent？请按照以下步骤操作：

1. **环境准备**：确保已安装 JDK 17+、MySQL 5.7+、Node.js 16+
2. **数据库初始化**：导入项目提供的 SQL 文件
3. **配置模型**：添加您的 AI 模型 API Key
4. **启动服务**：分别启动后端和前端服务
5. **开始使用**：访问 `http://localhost:3000` 创建您的第一个数据智能体

详细的安装和配置指南请参考：[快速开始](docs/QUICK_START.md)

## 下一步阅读建议

根据您的角色和需求，建议按以下顺序阅读相关文档：

| 角色 | 推荐阅读顺序 | 说明 |
| :--- | :--- | :--- |
| **新用户** | [快速开始](2-kuai-su-kai-shi) → [系统架构总览](4-xi-tong-jia-gou-zong-lan) → [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian) | 从安装配置开始，了解系统架构，学习如何配置知识库 |
| **前端开发者** | [前端架构与组件](5-qian-duan-jia-gou-yu-zu-jian) → [编码规范与代码格式](26-bian-ma-gui-fan-yu-dai-ma-ge-shi) → [测试与 CI/CD](27-ce-shi-yu-ci-cd) | 了解前端架构，学习编码规范和测试实践 |
| **后端开发者** | [系统架构总览](4-xi-tong-jia-gou-zong-lan) → [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji) → [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) | 深入理解系统架构和工作流设计 |
| **运维人员** | [Docker 部署指南](25-docker-bu-shu-zhi-nan) → [可观测性配置](22-ke-guan-ce-xing-pei-zhi) → [数据库设计与初始化](24-shu-ju-ku-she-ji-yu-chu-shi-hua) | 学习部署、监控和数据库管理 |
| **架构师** | [系统架构总览](4-xi-tong-jia-gou-zong-lan) → [多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan) → [向量库扩展与混合检索](21-xiang-liang-ku-kuo-zhan-yu-hun-he-jian-suo) | 了解核心架构和扩展能力 |

## 社区与贡献

DataAgent 是一个开源项目，欢迎社区贡献！

- **GitHub 仓库**：[spring-ai-alibaba/DataAgent](https://github.com/spring-ai-alibaba/DataAgent)
- **贡献指南**：[贡献指南](CONTRIBUTING-zh.md)
- **问题反馈**：[GitHub Issues](https://github.com/spring-ai-alibaba/DataAgent/issues)
- **交流群**：钉钉群号 `154405001431`（DataAgent用户1群）

Sources: [README.md](README.md#L100-L122)

## 许可证

本项目采用 **Apache License 2.0** 许可证，详情请查看 [LICENSE](LICENSE) 文件。