本文档深入剖析 Data Agent 项目的前端技术架构，涵盖技术栈选型、项目结构、核心组件体系、状态管理机制及服务层设计。面向具备 Vue.js 基础知识的中级开发者，帮助您快速理解代码组织模式并高效参与开发。

## 技术栈概览

Data Agent 前端采用**现代化 Vue 3 生态**构建，核心技术选型如下：

| 技术领域 | 技术选型 | 版本 | 作用 |
|---------|---------|------|------|
| **框架** | Vue 3 | ^3.4.0 | 响应式 UI 框架，使用 Composition API |
| **类型系统** | TypeScript | ^5.0.0 | 静态类型检查，提升代码可维护性 |
| **构建工具** | Vite | ^5.0.0 | 快速开发服务器与生产构建 |
| **路由** | Vue Router | ^4.2.0 | SPA 路由管理，支持 History 模式 |
| **UI 框架** | Element Plus | ^2.9.11 | 企业级 UI 组件库 |
| **HTTP 客户端** | Axios | ^1.6.0 | RESTful API 调用 |
| **图表库** | ECharts | ^6.0.0 | 数据可视化与图表渲染 |
| **Markdown 渲染** | markdown-it | ^12.0.0 | 报告内容的 Markdown 解析与渲染 |
| **代码高亮** | highlight.js | ^11.11.1 | SQL/Python 代码语法高亮 |
| **XSS 防护** | DOMPurify | ^3.2.4 | HTML 内容安全过滤 |

代码格式化采用 **Prettier**，代码质量检查使用 **ESLint + TypeScript ESLint + Vue ESLint**。未使用代码检测配置了 **unimported** 和 **knip** 两款工具。

Sources: [package.json](data-agent-frontend/package.json#L17-L29)

## 项目目录结构

前端项目的目录组织遵循**功能模块化**与**关注点分离**原则：

```
data-agent-frontend/
├── src/
│   ├── main.js                     # 应用入口，挂载 Vue 实例与全局插件
│   ├── App.vue                     # 根组件，仅包含 <router-view/>
│   ├── router/
│   │   ├── index.js                # 路由实例创建与全局守卫
│   │   └── routes.js               # 路由声明定义
│   ├── views/                      # 页面级组件（路由映射目标）
│   │   ├── AgentList.vue           # 智能体列表页
│   │   ├── AgentCreate.vue         # 智能体创建页
│   │   ├── AgentDetail.vue         # 智能体详情配置页
│   │   ├── AgentRun.vue            # 智能体运行对话页（核心）
│   │   ├── ModelConfig.vue         # 模型配置页
│   │   └── NotFound.vue            # 404 页面
│   ├── components/
│   │   ├── agent/                  # 智能体配置相关组件
│   │   │   ├── BaseSetting.vue     # 基本信息设置
│   │   │   ├── DataSourceConfig.vue# 数据源配置
│   │   │   ├── PromptConfig.vue    # Prompt 配置
│   │   │   ├── AgentKnowledgeConfig.vue  # 智能体知识配置
│   │   │   ├── BusinessKnowledgeConfig.vue # 业务知识配置
│   │   │   ├── SemanticsConfig.vue # 语义模型配置
│   │   │   ├── PresetsConfig.vue   # 预设问题配置
│   │   │   └── AccessApi.vue       # API 访问配置
│   │   └── run/                    # 对话运行相关组件
│   │       ├── ChatSessionSidebar.vue  # 会话历史侧边栏
│   │       ├── HumanFeedback.vue   # 人类反馈交互区
│   │       ├── PresetQuestions.vue  # 预设问题面板
│   │       ├── ResultSetDisplay.vue # 查询结果集展示
│   │       ├── ReportHtmlView.vue  # HTML 报告渲染
│   │       ├── ChartComponent.vue  # ECharts 图表组件
│   │       ├── charts/             # 图表工厂与类型
│   │       │   ├── BaseChart.ts    # 图表基类
│   │       │   ├── ChartFactory.ts # 图表工厂
│   │       │   ├── BarChart.ts     # 柱状图
│   │       │   ├── LineChart.ts    # 折线图
│   │       │   └── PieChart.ts     # 饼图
│   │       └── markdown/           # Markdown 渲染引擎
│   │           ├── MarkdownAgentContainer.vue # 核心渲染容器
│   │           ├── markdown-plugin-echarts.ts # ECharts 嵌入插件
│   │           └── markdown-plugin-highlight.ts # 代码高亮插件
│   ├── services/                   # API 服务层（TypeScript 类封装）
│   │   ├── common.ts               # 通用类型定义（ApiResponse/PageResponse）
│   │   ├── agent.ts                # 智能体 CRUD 服务
│   │   ├── chat.ts                 # 会话与消息服务
│   │   ├── graph.ts                # SSE 流式图请求服务
│   │   ├── sessionStateManager.ts  # 会话运行时状态管理
│   │   ├── modelConfig.ts          # 模型配置服务
│   │   ├── datasource.ts           # 数据源服务
│   │   ├── agentDatasource.ts      # 智能体数据源关联服务
│   │   ├── agentKnowledge.ts       # 智能体知识服务
│   │   ├── businessKnowledge.ts    # 业务知识服务
│   │   ├── semanticModel.ts        # 语义模型服务
│   │   ├── logicalRelation.ts      # 逻辑外键服务
│   │   ├── presetQuestion.ts       # 预设问题服务
│   │   ├── resultSet.ts            # 结果集类型定义
│   │   └── fileUpload.ts           # 文件上传服务
│   ├── layouts/
│   │   └── BaseLayout.vue          # 全局布局（头部导航 + 内容插槽）
│   └── styles/
│       └── global.css              # CSS 变量与全局样式
├── index.html                      # HTML 入口
├── vite.config.js                  # Vite 构建配置与代理设置
├── package.json                    # 依赖声明与脚本命令
├── tsconfig.json                   # TypeScript 配置
└── .eslintrc.js / .prettierrc      # 代码规范配置
```

Sources: [目录结构](data-agent-frontend/src/)

## 核心架构模式

### 应用启动流程

应用从 `main.js` 入口启动，依次完成 Vue 实例创建、路由注册、UI 框架安装，最终挂载到 DOM：

```mermaid
graph TD
    A[main.js 入口] --> B[createApp 创建 Vue 实例]
    B --> C[app.use router 注册路由]
    B --> D[app.use ElementPlus 注册 UI 组件库]
    C --> E[全局路由守卫 beforeEach]
    E --> F{模型配置就绪?}
    F -->|否| G[重定向到 /model-config]
    F -->|是| H[正常导航]
    D --> I[app.mount '#app' 挂载到 DOM]
```

路由守卫是应用的**第一道安全门**：每次路由切换前，都会调用 `modelConfigService.checkReady()` 检查聊天模型和嵌入模型是否配置完成。若未配置就绪，用户将被强制引导至模型配置页面。

Sources: [main.js](data-agent-frontend/src/main.js#L16-L29), [router/index.js](data-agent-frontend/src/router/index.js#L37-L96)

### 路由与页面映射

前端采用 **History 模式**路由，定义了以下核心路由：

| 路径 | 路由名称 | 对应组件 | 功能 |
|------|---------|---------|------|
| `/` | - | 重定向 | 跳转至 `/agents` |
| `/agents` | AgentList | AgentList.vue | 智能体列表管理 |
| `/agent/create` | AgentCreate | AgentCreate.vue | 创建新智能体 |
| `/agent/:id` | AgentDetail | AgentDetail.vue | 智能体详情与配置 |
| `/agent/:id/run` | AgentRun | AgentRun.vue | 智能体对话运行 |
| `/model-config` | ModelConfig | ModelConfig.vue | 模型参数配置 |
| `/:pathMatch(.*)*` | NotFound | NotFound.vue | 404 错误页 |

路由配置使用**懒加载**（`() => import()`）实现代码分割，减少首屏加载体积。每个路由通过 `meta` 字段附加 `title` 和 `module` 元数据，用于页面标题设置和导航高亮。

Sources: [routes.js](data-agent-frontend/src/router/routes.js#L18-L88)

### 全局布局体系

`BaseLayout.vue` 提供统一的页面骨架，包含**顶部导航栏**和**内容插槽**：

```mermaid
graph TB
    subgraph "BaseLayout.vue"
        Header[顶部导航栏]
        Nav1[智能体列表 nav-item]
        Nav2[模型配置 nav-item]
        Slot[内容插槽 slot]
    end
    
    Header --> Nav1
    Header --> Nav2
    Header --> Slot
    
    Slot --> AgentList[AgentList.vue]
    Slot --> AgentCreate[AgentCreate.vue]
    Slot --> AgentDetail[AgentDetail.vue]
    Slot --> AgentRun[AgentRun.vue]
    Slot --> ModelConfig[ModelConfig.vue]
```

导航栏通过 `isAgentPage()` 和 `isModelConfigPage()` 方法动态高亮当前模块。页面组件使用 `<BaseLayout>` 作为根元素包裹，通过默认插槽注入内容。

Sources: [BaseLayout.vue](data-agent-frontend/src/layouts/BaseLayout.vue#L16-L84)

## 组件体系设计

### 智能体配置组件（agent/）

智能体配置采用**标签页导航**模式，在 `AgentDetail.vue` 中通过左侧菜单切换不同的配置面板：

| 组件 | 职责 | 核心功能 |
|------|------|---------|
| `BaseSetting.vue` | 基本信息设置 | 名称、描述、分类、头像、API Key |
| `DataSourceConfig.vue` | 数据源管理 | 添加/删除数据源、选择数据表、初始化 |
| `PromptConfig.vue` | Prompt 自定义 | 编辑系统提示词模板 |
| `AgentKnowledgeConfig.vue` | 智能体专属知识 | 上传知识文档，向量化存储 |
| `BusinessKnowledgeConfig.vue` | 业务知识库 | 全局业务知识管理 |
| `SemanticsConfig.vue` | 语义模型配置 | 逻辑外键关系定义 |
| `PresetsConfig.vue` | 预设问题 | 配置推荐问题列表 |
| `AccessApi.vue` | API 访问 | API Key 生成与管理 |

`AgentDetail.vue` 通过 `activeMenuIndex` 状态变量控制当前显示的配置面板，使用 `el-menu` 组件实现垂直导航。

Sources: [AgentDetail.vue](data-agent-frontend/src/views/AgentDetail.vue#L68-L100), [目录结构](data-agent-frontend/src/components/agent/)

### 对话运行组件（run/）

对话运行是系统的核心交互场景，`AgentRun.vue` 页面整合了多个子组件：

```mermaid
graph TB
    subgraph "AgentRun.vue 页面结构"
        BaseLayout[BaseLayout 全局布局]
        Sidebar[ChatSessionSidebar 会话侧边栏]
        Main[主对话区域]
        Empty[空状态 + PresetQuestions]
        Messages[消息列表]
        Streaming[流式响应区]
        Feedback[HumanFeedback 人类反馈区]
        Input[输入区域 + 更多选项]
    end
    
    BaseLayout --> Sidebar
    BaseLayout --> Main
    Main --> Empty
    Main --> Messages
    Main --> Streaming
    Main --> Feedback
    Main --> Input
    
    subgraph "消息类型渲染"
        TextMsg[文本消息]
        HtmlMsg[HTML 消息 v-html]
        ResultSetMsg[ResultSetDisplay 结果集]
        MarkdownMsg[MarkdownAgentContainer 报告]
    end
    
    Messages --> TextMsg
    Messages --> HtmlMsg
    Messages --> ResultSetMsg
    Messages --> MarkdownMsg
```

#### 核心运行组件详解

**ChatSessionSidebar.vue**：管理对话历史的侧边栏组件，支持创建新会话、切换会话、删除会话。通过 `agent` prop 接收当前智能体信息，使用回调函数 `handleSetCurrentSession` 通知父组件切换会话。

**HumanFeedback.vue**：实现**人在环中（Human-in-the-Loop）** 机制。当启用人工反馈模式时，智能体执行到计划生成阶段会暂停，展示"通过计划"和"不通过计划"按钮，用户可输入反馈意见指导后续执行。该组件接收 `GraphRequest` 对象和 `handleFeedback` 回调函数。

**ResultSetDisplay.vue**：结果集展示组件，支持**表格视图**和**图表视图**两种模式切换。表格模式使用动态生成的 HTML 实现分页功能；图表模式通过 `ChartComponent` 渲染 ECharts 图表。

**ChartComponent.vue**：基于工厂模式的图表组件，根据 `displayStyle.type` 自动选择柱状图、折线图或饼图渲染。图表配置由后端返回的 `ResultDisplayStyleBO` 决定。

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L17-L354), [HumanFeedback.vue](data-agent-frontend/src/components/run/HumanFeedback.vue#L17-L87), [ResultSetDisplay.vue](data-agent-frontend/src/components/run/ResultSetDisplay.vue#L17-L99)

### 图表工厂模式

图表系统采用经典的**工厂模式**设计，通过 `ChartFactory` 统一创建不同类型的图表实例：

```mermaid
classDiagram
    class BaseChart {
        <<abstract>>
        +id: string
        +name: string
        +destroy()
    }
    
    class BarChart {
        +render(data, axes)
    }
    
    class LineChart {
        +render(data, axes)
    }
    
    class PieChart {
        +render(data, axes)
    }
    
    class ChartFactory {
        +createChart(type, id, name) BaseChart
    }
    
    BaseChart <|-- BarChart
    BaseChart <|-- LineChart
    BaseChart <|-- PieChart
    ChartFactory --> BaseChart : creates
```

`ChartFactory.createChart()` 静态方法根据 `ChartTypes`（`'bar' | 'column' | 'line' | 'pie'`）创建对应实例，返回 `BaseChart` 基类引用。颜色方案使用 `EXTENDED_COLORS` 预定义数组，支持自动生成不重复的颜色。

Sources: [ChartFactory.ts](data-agent-frontend/src/components/run/charts/ChartFactory.ts#L24-L38), [BaseChart.ts](data-agent-frontend/src/components/run/charts/BaseChart.ts#L17-L50)

### Markdown 渲染引擎

Markdown 渲染由 `MarkdownAgentContainer.vue` 组件驱动，基于 **markdown-it** 库并扩展了两个自定义插件：

1. **markdown-plugin-echarts.ts**：识别 ` ```echarts ` 代码块，解析其中的 JSON 配置并渲染为 ECharts 图表容器
2. **markdown-plugin-highlight.ts**：集成 highlight.js 实现代码语法高亮

渲染流程：

```mermaid
graph LR
    A[Markdown 文本] --> B[markdown-it 解析]
    B --> C[MarkdownPluginHighlight 代码高亮]
    B --> D[MarkdownPluginEcharts 图表渲染]
    B --> E[MarkdownItContainer 容器语法]
    C --> F[最终 HTML 输出]
    D --> F
    E --> F
```

ECharts 插件通过检查 ` ```echarts ` 代码块中的 JSON 完整性（花括号匹配），自动将图表配置转换为可渲染的 DOM 容器。

Sources: [MarkdownAgentContainer.vue](data-agent-frontend/src/components/run/markdown/MarkdownAgentContainer.vue#L23-L100), [markdown-plugin-echarts.ts](data-agent-frontend/src/components/run/markdown/markdown-plugin-echarts.ts#L19-L47)

## 服务层架构

服务层位于 `src/services/` 目录，采用 **TypeScript 类封装**模式，每个服务对应一个后端 API 模块：

### 服务类结构

| 服务类 | API 基础路径 | 主要职责 |
|--------|-------------|---------|
| `AgentService` | `/api/agent` | 智能体 CRUD 操作 |
| `ChatService` | `/api` | 会话管理与消息存储 |
| `GraphService` | `/api` | SSE 流式图查询 |
| `ModelConfigService` | `/api/model` | 模型配置管理 |
| `DataSourceService` | `/api/datasource` | 数据源管理 |
| `AgentDatasourceService` | `/api/agent` | 智能体数据源关联 |
| `AgentKnowledgeService` | `/api/agent` | 智能体知识管理 |
| `BusinessKnowledgeService` | `/api/business` | 业务知识管理 |
| `SemanticModelService` | `/api/agent` | 语义模型管理 |
| `LogicalRelationService` | `/api/agent` | 逻辑外键管理 |
| `PresetQuestionService` | `/api/agent` | 预设问题管理 |
| `FileUploadService` | `/api` | 文件上传处理 |

### 通用类型定义

`common.ts` 定义了 API 响应的通用结构：

```typescript
// 通用 API 响应
interface ApiResponse<T = unknown> {
  success: boolean;
  message: string;
  data?: T;
}

// 分页响应
interface PageResponse<T = unknown> {
  success: boolean;
  message: string;
  data: T;
  total: number;
  pageNum: number;
  pageSize: number;
  totalPages: number;
}
```

Sources: [common.ts](data-agent-frontend/src/services/common.ts#L17-L32)

### SSE 流式通信机制

`GraphService` 是前端与后端交互的**核心通道**，通过 Server-Sent Events 实现实时流式数据传输：

```mermaid
sequenceDiagram
    participant U as 用户
    participant A as AgentRun.vue
    participant G as GraphService
    participant S as 后端服务
    
    U->>A: 输入问题并发送
    A->>G: streamSearch(request, onMessage, onError, onComplete)
    G->>S: EventSource GET /api/stream/search
    S-->>G: SSE 事件流 (GraphNodeResponse)
    G-->>A: onMessage 回调
    A->>A: 按 nodeName 分组 nodeBlocks
    A-->>U: 实时渲染流式内容
    
    Note over A,S: 每个 GraphNodeResponse 包含:<br/>nodeName, textType, text, error, complete
    
    S-->>G: 流结束
    G-->>A: onComplete 回调
    A->>A: 保存消息到后端
```

`GraphNodeResponse` 数据结构：

```typescript
interface GraphNodeResponse {
  agentId: string;
  threadId: string;
  nodeName: string;       // 节点名称（如 SQLGeneratorNode、ReportGeneratorNode）
  textType: TextType;     // 内容类型：JSON/SQL/PYTHON/HTML/MARK_DOWN/RESULT_SET/TEXT
  text: string;           // 节点输出内容
  error: boolean;         // 是否出错
  complete: boolean;      // 是否完成
}
```

前端通过 `nodeBlocks` 数组按 `nodeName` 分组存储流式数据，实现**分节点渐进式渲染**。

Sources: [graph.ts](data-agent-frontend/src/services/graph.ts#L17-L46), [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L626-L689)

## 状态管理策略

项目未引入 Vuex/Pinia 等全局状态管理库，而是采用**组件本地状态 + 服务层状态管理器**的轻量级方案。

### 会话状态管理器

`sessionStateManager.ts` 实现了会话级运行时状态隔离，解决多会话并行时的状态竞争问题：

```typescript
interface SessionRuntimeState {
  isStreaming: boolean;                  // 是否正在流式接收
  nodeBlocks: GraphNodeResponse[][];     // 节点输出块
  closeStream: (() => void) | null;      // 关闭 SSE 连接的函数
  lastRequest: GraphRequest | null;      // 最后一次请求（用于人工反馈续传）
  htmlReportContent: string;             // HTML 报告内容
  htmlReportSize: number;                // 报告大小
  markdownReportContent: string;         // Markdown 报告内容
}
```

核心方法：

| 方法 | 功能 |
|------|------|
| `getSessionState(sessionId)` | 获取或创建会话状态实例 |
| `syncStateToView(sessionId, viewState)` | 将存储状态同步到页面响应式变量 |
| `saveViewToState(sessionId, viewState)` | 将页面状态保存到存储 |
| `deleteSessionState(sessionId)` | 删除会话状态并关闭流连接 |

当用户切换会话时，系统自动保存当前会话状态、加载目标会话状态，实现**无缝会话切换**。

Sources: [sessionStateManager.ts](data-agent-frontend/src/services/sessionStateManager.ts#L20-L94)

### 组件内状态设计

`AgentRun.vue` 使用 Composition API 管理丰富的本地状态：

| 状态变量 | 类型 | 用途 |
|---------|------|------|
| `agent` | `Agent` | 当前智能体信息 |
| `currentSession` | `ChatSession \| null` | 当前活跃会话 |
| `currentMessages` | `ChatMessage[]` | 当前会话消息列表 |
| `userInput` | `string` | 用户输入框内容 |
| `isStreaming` | `boolean` | 是否正在流式接收 |
| `nodeBlocks` | `GraphNodeResponse[][]` | 流式节点输出块 |
| `showHumanFeedback` | `boolean` | 是否显示人类反馈区 |
| `lastRequest` | `GraphRequest \| null` | 最后请求（用于反馈续传） |
| `requestOptions` | `object` | 请求选项（humanFeedback、nl2sqlOnly、reportFormat） |
| `resultSetDisplayConfig` | `ResultSetDisplayConfig` | 结果集显示配置 |
| `autoScroll` | `boolean` | 是否自动滚动 |

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L491-L541)

## 构建与开发配置

### Vite 构建配置

`vite.config.js` 配置了开发服务器代理，将 `/api`、`/nl2sql`、`/uploads` 请求代理到后端 `localhost:8065`：

| 配置项 | 值 | 说明 |
|--------|-----|------|
| `server.port` | 3000 | 开发服务器端口 |
| `server.proxy['/api']` | `http://localhost:8065` | API 请求代理 |
| `server.proxy['/nl2sql']` | `http://localhost:8065` | NL2SQL 请求代理 |
| `server.proxy['/uploads']` | `http://localhost:8065` | 文件上传代理 |
| `build.outDir` | `dist` | 生产构建输出目录 |

路径别名 `@` 映射到 `src/` 目录，简化模块导入路径。

Sources: [vite.config.js](data-agent-frontend/vite.config.js#L20-L49)

### 开发命令

| 命令 | 功能 |
|------|------|
| `npm run dev` | 启动开发服务器（端口 3000） |
| `npm run build` | 生产环境构建 |
| `npm run preview` | 预览生产构建 |
| `npm run lint` | ESLint 检查并自动修复 |
| `npm run format` | Prettier 格式化代码 |
| `npm run type-check` | TypeScript 类型检查 |
| `npm run unused` | 检查未使用的代码和依赖 |

### CSS 设计系统

`global.css` 定义了完整的 CSS 变量体系，涵盖色彩、字体、间距、圆角、阴影等设计 token：

| 类别 | 变量前缀 | 示例 |
|------|---------|------|
| 主色调 | `--primary-*` | `--primary-color: #5f70e1` |
| 辅助色 | `--accent-*` | `--accent-color: #917dfe` |
| 功能色 | `--success/warning/error/info-*` | `--success-color: #52c41a` |
| 文字色 | `--text-*` | `--text-primary: #1f1f1f` |
| 背景色 | `--bg-*` | `--bg-secondary: #f5f6fa` |
| 间距 | `--space-*` | 基于 4px 的倍数系统 |
| 圆角 | `--radius-*` | `--radius-base: 6px` |
| 字体 | `--font-size-*` | 从 `xs: 12px` 到 `4xl: 36px` |

Sources: [global.css](data-agent-frontend/src/styles/global.css#L18-L100)

## 核心交互流程

### 智能体运行完整流程

用户在 `AgentRun.vue` 页面与智能体交互的完整流程如下：

```mermaid
graph TD
    A[用户输入问题] --> B[sendMessage 保存用户消息]
    B --> C[构建 GraphRequest]
    C --> D[sendGraphRequest 发起 SSE 请求]
    D --> E[GraphService.streamSearch]
    E --> F{流式接收 GraphNodeResponse}
    
    F -->|isStreaming=true| G[实时渲染 nodeBlocks]
    G --> H{按 nodeName 分类}
    
    H -->|SQLGeneratorNode| I[渲染 SQL 代码块]
    H -->|PythonExecutorNode| J[渲染 Python 代码块]
    H -->|SQLResultNode| K[渲染结果集 ResultSetDisplay]
    H -->|ReportGeneratorNode| L[渲染 Markdown/HTML 报告]
    
    I --> M[自动滚动到底部]
    J --> M
    K --> M
    L --> M
    
    F -->|流结束| N[onComplete 回调]
    N --> O[保存所有节点消息到后端]
    O --> P[isStreaming = false]
    
    F -->|HumanFeedback 启用| Q[计划生成后暂停]
    Q --> R[显示 HumanFeedback 组件]
    R -->|通过| S[继续执行 humanFeedback=false]
    R -->|不通过| T[携带反馈重新请求 rejectedPlan=true]
```

### 消息类型体系

系统支持多种消息类型，通过 `messageType` 字段区分渲染方式：

| messageType | 渲染方式 | 数据格式 |
|-------------|---------|---------|
| `text` | 带头像的消息气泡 | 纯文本 |
| `html` | `v-html` 直接渲染 | HTML 字符串 |
| `result-set` | `ResultSetDisplay` 组件 | JSON ResultData |
| `markdown-report` | `MarkdownAgentContainer` 或 `ReportHtmlView` | Markdown/HTML 报告文本 |
| `sql` | highlight.js 高亮 | SQL 代码 |
| `error` | 错误样式 | 错误信息文本 |

流式阶段的节点输出按 `TextType` 枚举（`JSON/PYTHON/SQL/HTML/MARK_DOWN/RESULT_SET/TEXT`）分类渲染。

Sources: [AgentRun.vue](data-agent-frontend/src/views/AgentRun.vue#L57-L100), [graph.ts](data-agent-frontend/src/services/graph.ts#L37-L45)

## 进一步阅读

- 如需了解后端服务架构与 API 设计，请参阅 [系统架构总览](4-xi-tong-jia-gou-zong-lan)
- 如需深入了解流式输出与多轮对话机制，请参阅 [流式输出与多轮对话](13-liu-shi-shu-chu-yu-duo-lun-dui-hua)
- 如需了解人类反馈机制的完整设计，请参阅 [人类反馈机制](14-ren-lei-fan-kui-ji-zhi)
- 如需了解工作流节点的执行逻辑，请参阅 [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)
- 如需了解前端编码规范与代码格式，请参阅 [编码规范与代码格式](26-bian-ma-gui-fan-yu-dai-ma-ge-shi)
- 如需快速上手开发环境搭建，请参阅 [快速开始](2-kuai-su-kai-shi)