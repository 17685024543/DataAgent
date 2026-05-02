本页面将引导你从零完成 DataAgent 的环境搭建与首次运行。无论你偏好**本地开发调试**、**MySQL 完整部署**还是**Docker 一键启动**，均可在 10 分钟内跑通整个系统。读完本文，你将能够创建一个数据智能体、连接业务数据库并发起第一条自然语言查询。

---

## 架构概览

在动手之前，先了解 DataAgent 的整体架构，建立全局认知。系统由**前端**、**后端**、**数据层**三大模块组成，后端核心是一个基于 Spring AI Alibaba Graph 的状态图工作流引擎，驱动意图识别 → Schema 召回 → SQL 生成 → 报告输出的全流程。

```mermaid
%%{init: {"theme": "base", "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TB
    subgraph Frontend["🌐 前端 · data-agent-frontend (Vue 3 · 端口 3000)"]
        UI[用户界面]
    end

    subgraph Backend["⚙️ 后端 · data-agent-management (Spring Boot · 端口 8065)"]
        API[REST API + SSE 流式接口]
        Graph[StateGraph 工作流引擎]
        LLM[多模型调度服务]
        RAG[RAG 检索增强]
        Python[Python 执行引擎]
    end

    subgraph Data["💾 数据层"]
        MetaDB[(管理数据库<br/>存储智能体/模型配置)]
        BizDB[(业务数据库<br/>被分析的数据源)]
        VecDB[(向量库<br/>知识语义检索)]
        Files[(文件存储<br/>报告/上传)]
    end

    UI -- "HTTP / SSE" --> API
    API --> Graph
    Graph --> LLM
    Graph --> RAG
    Graph --> Python
    Graph --> MetaDB
    LLM -- "Text-to-SQL" --> BizDB
    RAG --> VecDB
    Python --> Files
```

> 数据流简述：用户在前端输入自然语言问题 → 后端工作流引擎依次完成意图识别、表结构召回、SQL 生成与执行 → 如需深度分析则调用 Python 引擎 → 最终合成可视化报告返回前端。

Sources: [ARCHITECTURE.md](docs/ARCHITECTURE.md#L1-L50), [README.md](README.md#L1-L122)

---

## 环境要求

下表列出三种部署方式各自的依赖要求，**本地开发 (H2)** 方式最为轻量，推荐初次体验的开发者使用。

| 依赖项 | 版本要求 | 本地开发 (H2) | MySQL 部署 | Docker 部署 |
|:---|:---|:---:|:---:|:---:|
| **JDK** | 17+ | ✅ 必需 | ✅ 必需 | ❌ 无需 |
| **Maven** | 3.8+ (或使用内置 mvnw) | ✅ 必需 | ✅ 必需 | ❌ 无需 |
| **Node.js** | 16+ | ✅ 必需 | ✅ 必需 | ❌ 无需 |
| **MySQL** | 5.7+ / 8.0+ | ❌ 无需 | ✅ 必需 | ❌ 无需 |
| **Docker** | 20+ / Docker Compose 2+ | ❌ 无需 | ❌ 可选 | ✅ 必需 |
| **大模型 API Key** | 任意 OpenAI 兼容接口 | ✅ 必需 | ✅ 必需 | ✅ 必需 |

> **提示**：DataAgent 全面兼容 OpenAI 接口规范，支持 Qwen、Deepseek、OpenAI 等模型服务商，也可接入 Ollama 等本地部署的模型。

Sources: [QUICK_START.md](docs/QUICK_START.md#L1-L15), [pom.xml](pom.xml#L24-L30)

---

## 方式一：本地开发（H2 内存数据库 · 推荐新手）

这是最轻量的启动方式，**无需安装 MySQL**，后端自动使用 H2 内存数据库并完成数据初始化。适合快速体验和开发调试。

### 第 1 步：克隆项目

```bash
git clone https://github.com/spring-ai-alibaba/DataAgent.git
cd DataAgent
```

### 第 2 步：启动后端

```bash
cd data-agent-management
./mvnw spring-boot:run -Dspring-boot.run.profiles=h2
```

> Windows 环境下请使用 `mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=h2`

后端启动完成后，默认监听 **8065** 端口。你可以访问 H2 控制台 `http://localhost:8065/h2-console` 查看数据库状态（用户名/密码均为 `root`）。

### 第 3 步：启动前端

新开一个终端窗口：

```bash
cd data-agent-frontend
npm install
npm run dev
```

前端默认在 **3000** 端口启动，并通过 Vite 代理将 `/api`、`/nl2sql`、`/uploads` 请求转发到后端 8065 端口。

### 第 4 步：访问系统

浏览器打开 `http://localhost:3000`，即可看到智能体列表页面。

```mermaid
flowchart LR
    A[克隆项目] --> B[启动后端<br/>H2 Profile]
    B --> C[安装前端依赖]
    C --> D[启动前端]
    D --> E["访问 localhost:3000"]
    E --> F[配置模型 API Key]
    F --> G[创建智能体]
    G --> H[开始查询]
```

Sources: [application-h2.yml](data-agent-management/src/main/resources/application-h2.yml#L1-L83), [CLAUDE.md](CLAUDE.md#L1-L40), [vite.config.js](data-agent-frontend/vite.config.js#L30-L42)

---

## 方式二：MySQL 完整部署

适用于需要连接真实业务数据库进行分析的场景。

### 第 1 步：准备 MySQL 数据库

确保 MySQL 5.7+ 已安装并运行，然后创建数据库并导入系统表和示例业务数据：

```bash
# 创建数据库
mysql -u root -p -e "CREATE DATABASE saa_data_agent CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

# 导入系统管理表
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/schema.sql
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/data.sql

# 导入示例业务数据（可选，用于快速体验）
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/product_schema.sql
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/product_data.sql
```

项目提供的 SQL 文件说明：

| 文件 | 用途 |
|:---|:---|
| `schema.sql` | DataAgent 管理端表结构（智能体、业务知识、语义模型等） |
| `data.sql` | 管理端初始数据 |
| `product_schema.sql` | 模拟业务数据表结构（用户、商品、订单等） |
| `product_data.sql` | 模拟业务数据（可用于测试查询） |

### 第 2 步：配置数据库连接

编辑 `data-agent-management/src/main/resources/application.yml`，修改数据库连接信息：

```yaml
spring:
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/saa_data_agent?useUnicode=true&characterEncoding=utf-8&zeroDateTimeBehavior=convertToNull&transformedBitIsBoolean=true&allowMultiQueries=true&allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai
    username: root        # 替换为你的 MySQL 用户名
    password: root        # 替换为你的 MySQL 密码
    driver-class-name: com.mysql.cj.jdbc.Driver
  sql:
    init:
      mode: never         # 已手动导入数据，关闭自动初始化
```

> **重要**：`spring.sql.init.mode` 默认为 `never`。如果你使用自动初始化设为 `always`，生产环境请务必改回 `never`，防止示例数据覆盖业务数据。

### 第 3 步：启动后端与前端

```bash
# 终端 1：启动后端
cd data-agent-management
./mvnw spring-boot:run

# 终端 2：启动前端
cd data-agent-frontend
npm install && npm run dev
```

Sources: [QUICK_START.md](docs/QUICK_START.md#L20-L50), [application.yml](data-agent-management/src/main/resources/application.yml#L10-L22), [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L1-L50)

---

## 方式三：Docker 一键部署

Docker 方式会自动拉起 MySQL、后端、前端以及示例数据源，适合快速演示和评估。

### 第 1 步：设置模型 API Key

在项目根目录创建 `.env` 文件，填入你的大模型 API Key：

```bash
# .env
AI_DASHSCOPE_API_KEY=sk-xxxxxxxxxxxxxxxx
```

### 第 2 步：启动所有服务

```bash
cd docker-file
docker compose up -d
```

该命令将启动以下容器：

| 服务 | 容器名 | 端口映射 | 说明 |
|:---|:---|:---|:---|
| MySQL (管理库) | data-agent-mysql-inner | 内部 | DataAgent 管理数据 |
| MySQL (示例数据源) | data-agent-mysql-datasource | 13306:3306 | 模拟业务数据库 |
| PostgreSQL (示例数据源) | data-agent-postgres-datasource | 15432:5432 | 模拟业务数据库 |
| 后端 | data-agent-backend | 8065:8065 | Spring Boot 服务 |
| 前端 | data-agent-frontend | 3000:3000 | Vue 3 前端 |

### 第 3 步：访问系统

等待所有容器启动完成后（首次启动可能需要 1-2 分钟），浏览器访问 `http://localhost:3000`。

> **仅启动示例数据源**：如果你只需 MySQL/PostgreSQL 测试数据库，可使用 `docker compose -f docker-compose-datasource.yml up -d`，数据源将分别映射到 13306 和 15432 端口。

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L22-L122), [docker-compose-datasource.yml](docker-file/docker-compose-datasource.yml#L1-L51)

---

## 首次配置与体验

启动系统后，需要完成以下配置才能开始数据查询。

### 步骤 1：配置大模型

系统启动后，首先进入**模型配置**页面，添加你使用的 AI 模型。

![添加模型](../img/add-model.png)

配置要点：

| 配置项 | 说明 | 示例 |
|:---|:---|:---|
| **模型名称** | 模型的标识名 | `qwen-max`、`deepseek-chat` |
| **API Key** | 模型服务商提供的密钥 | `sk-xxxxxxxx` |
| **Base URL** | 自定义模型的接口地址（标准提供商可留空） | `http://localhost:11434/v1` |
| **Completions Path** | 请求路径（与 Base URL 拼接） | `/chat/completions` |

> 使用 Ollama 等本地模型时，需确保网关响应格式兼容 OpenAI 接口协议。建议先用 Postman 测试接口连通性。

### 步骤 2：创建数据智能体

在首页点击**创建智能体**，输入名称后即进入智能体配置页面。

![创建智能体](../img/agent-create.png)

![智能体配置](../img/agent-config.png)

### 步骤 3：配置数据源

进入数据源配置，填写业务数据库连接信息。添加完成后点击**验证**确认连接正常。

![数据源配置](../img/datasource-config.png)

![数据源验证](../img/datasource-validation.png)

选择需要分析的数据表，然后点击**初始化数据源**。

![数据源表选择](../img/datasource-tables.png)

### 步骤 4：开始查询

配置完成后，点击**前往运行界面**，在输入框中输入自然语言问题即可开始数据分析。

![运行界面](../img/run-page.png)

![分析问题](../img/analyze-question.png)

系统将返回包含 ECharts 图表的 HTML 报告，可点击**下载报告**保存。

![分析结果](../img/analyze-result.png)

Sources: [QUICK_START.md](docs/QUICK_START.md#L80-L200), [img/](img/)

---

## 运行模式速查

智能体运行时支持多种模式，满足不同场景需求：

| 模式 | 开启方式 | 行为说明 | 适用场景 |
|:---|:---|:---|:---|
| **默认模式** | 无需额外设置 | 自动生成计划 → 执行 → 生成报告 | 常规数据分析 |
| **人工反馈** | 运行时勾选 | 生成计划后等待用户确认再执行 | 需要干预和校正计划时 |
| **仅 NL2SQL** | 运行时勾选 | 只生成 SQL 并返回结果，不生成报告 | 只需要查询原始数据 |
| **简洁报告** | 运行时勾选 | 生成精简版报告 | 快速查看关键结论 |
| **显示 SQL 结果** | 运行时勾选 | 展示 SQL 执行的原始结果集 | 调试 SQL 生成准确性 |

![人工反馈模式](../img/feedback-mode.png)

![仅NL2SQL模式](../img/nl2sql-mode.png)

![显示SQL结果](../img/show-sql-result.png)

Sources: [QUICK_START.md](docs/QUICK_START.md#L210-L335)

---

## 常见问题排查

| 问题 | 可能原因 | 解决方案 |
|:---|:---|:---|
| 后端启动报数据库连接失败 | MySQL 未启动或连接信息错误 | 检查 MySQL 服务状态；确认 `application.yml` 中的 `url`/`username`/`password` 正确 |
| 前端页面空白或接口 404 | 后端未启动或端口不匹配 | 确认后端 8065 端口可访问；检查 Vite 代理配置 |
| H2 控制台无法登录 | JDBC URL 或凭证错误 | URL 选择 `Generic H2 (Embedded)`，JDBC URL 填 `jdbc:h2:mem:nl2sql_database`，用户名/密码均为 `root` |
| 模型调用失败 | API Key 无效或网络不通 | 用 Postman 直接测试模型接口；确认 Base URL 和 Completions Path 配置正确 |
| Docker 首次启动超时 | 镜像拉取或数据库初始化耗时 | 使用 `docker compose logs -f` 查看日志等待所有服务就绪 |
| `./mvnw` 权限不足 (Linux/Mac) | 执行权限未设置 | 运行 `chmod +x ./mvnw` 后重试 |

Sources: [QUICK_START.md](docs/QUICK_START.md#L50-L80), [application.yml](data-agent-management/src/main/resources/application.yml#L1-L82)

---

## 项目结构速览

快速了解各目录的职责：

```
DataAgent/
├── data-agent-management/     # 后端 · Spring Boot 应用 (端口 8065)
│   ├── pom.xml                # Maven 配置
│   └── src/main/
│       ├── java/              # Java 源码（控制器、服务、工作流节点）
│       └── resources/
│           ├── application.yml          # MySQL 环境配置
│           ├── application-h2.yml       # H2 开发环境配置
│           ├── sql/                     # 数据库初始化脚本
│           └── prompts/                 # LLM Prompt 模板
├── data-agent-frontend/       # 前端 · Vue 3 + Element Plus (端口 3000)
│   ├── src/
│   │   ├── views/             # 页面视图
│   │   ├── components/        # 通用组件
│   │   ├── services/          # API 调用封装
│   │   └── router/            # 路由配置
│   └── package.json           # 前端依赖
├── docker-file/               # Docker 部署配置
│   ├── docker-compose.yml     # 全栈编排
│   └── config/                # Nginx、MySQL、PostgreSQL 配置
├── docs/                      # 项目文档
└── img/                       # 文档截图资源
```

Sources: [README.md](README.md#L55-L75), [data-agent-management/pom.xml](data-agent-management/pom.xml#L1-L10), [data-agent-frontend/package.json](data-agent-frontend/package.json#L1-L47)

---

## 下一步

完成快速开始后，建议按以下路径深入学习：

| 学习目标 | 推荐文档 |
|:---|:---|
| 理解系统分层架构与状态图工作流设计 | [系统架构总览](4-xi-tong-jia-gou-zong-lan) |
| 深入配置模型、向量库、Python 执行器 | [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) |
| 了解各工作流节点的职责与数据流转 | [数据准备阶段：意图识别、证据召回与查询增强](7-shu-ju-zhun-bei-jie-duan-yi-tu-shi-bie-zheng-ju-zhao-hui-yu-cha-xun-zeng-qiang) |
| 为智能体配置高质量的业务知识 | [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian) |
| 使用 Docker 进行生产环境部署 | [Docker 部署指南](25-docker-bu-shu-zhi-nan) |
| 参与项目贡献 | [贡献指南](3-gong-xian-zhi-nan) |