欢迎参与 DataAgent 项目的贡献！本文档将为初次贡献者提供完整的指引，涵盖从环境准备到提交 PR 的全流程。无论你是修复一个错别字、提交 Bug 报告，还是开发新功能，每一份贡献都对项目有着重要价值。

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L1-L79), [CONTRIBUTING-en.md](CONTRIBUTING-en.md#L1-L79)

## 贡献前：了解项目技术栈

DataAgent 是一个基于 **Spring AI Alibaba Graph** 构建的企业级智能数据分析 Agent，采用前后端分离架构。在开始贡献之前，请先了解项目的核心技术栈：

| 层级 | 技术栈 | 版本要求 | 说明 |
|------|--------|----------|------|
| 后端框架 | Spring Boot + Spring AI | 3.4.8+ / 1.1.0+ | 核心业务与 AI 工作流 |
| 后端语言 | Java | 17+ | Maven 多模块项目 |
| 前端框架 | Vue 3 + Vite | 3.4+ / 5.0+ | 基于 Element Plus 组件库 |
| 前端语言 | TypeScript | 5.0+ | 类型安全的 JavaScript |
| 数据库 | MySQL | 5.7+ | 业务数据存储 |
| 向量库 | SimpleVectorStore（默认） | — | 支持扩展至 PGVector、Milvus 等 |
| 构建工具 | Maven / npm | 3.6+ / Node.js 16+ | 后端与前端分别管理 |

项目整体分为两个核心模块：`data-agent-management`（Spring Boot 后端，端口 8065）和 `data-agent-frontend`（Vue 3 前端，端口 3000）。

Sources: [pom.xml](pom.xml#L22-L42), [data-agent-frontend/package.json](data-agent-frontend/package.json#L1-L46), [CLAUDE.md](CLAUDE.md#L72-L81)

## 贡献类型与起步建议

项目欢迎任何形式的贡献。根据复杂程度，可以从以下层级逐步参与：

| 贡献类型 | 示例 | 难度 | 建议标签 |
|----------|------|------|----------|
| 文档修正 | 修复错别字、补充说明 | ⭐ | `docs` |
| Bug 修复 | 修复已知问题 | ⭐⭐ | `fix` |
| 代码优化 | 性能改善、重构 | ⭐⭐⭐ | `refactor` / `perf` |
| 新功能 | 添加新的工作流节点、前端页面 | ⭐⭐⭐⭐ | `feat` |
| 架构改进 | 向量库扩展、模型调度优化 | ⭐⭐⭐⭐⭐ | `feat` + Issue 讨论 |

**如果你是初次贡献者**，建议从项目标记为 [`good first issue`](https://github.com/spring-ai-alibaba/DataAgent/labels/good%20first%20issue) 或 [`help wanted`](https://github.com/spring-ai-alibaba/DataAgent/labels/help%20wanted) 的任务开始。对于复杂的修改，请先创建一个 Issue 进行讨论，说明你的设计思路和修改方案。

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L15-L23)

## 搭建开发环境

### 环境准备清单

在开始开发之前，请确保本地已安装以下工具：

```mermaid
flowchart LR
    A[开发环境准备] --> B[JDK 17+]
    A --> C[Node.js 16+]
    A --> D[MySQL 5.7+]
    A --> E[Git]
    A --> F[IDE]
    B --> G[Maven 3.6+\n或使用项目自带 mvnw]
    C --> H[npm\n随 Node.js 安装]
    F --> I[推荐 IntelliJ IDEA\n或 VS Code]
```

### Fork 并克隆仓库

Fork 是将项目仓库复制到你自己的 GitHub 账号下，以便进行独立开发。操作步骤如下：

1. 访问 [DataAgent 仓库](https://github.com/spring-ai-alibaba/DataAgent)，点击右上角 **Fork** 按钮
2. 将你账号下的仓库克隆到本地：

```bash
git clone https://github.com/<你的用户名>/DataAgent.git
cd DataAgent
```

3. 将原始仓库添加为上游（upstream），以便后续同步最新代码：

```bash
git remote add upstream https://github.com/spring-ai-alibaba/DataAgent.git
```

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L25-L28)

### 配置 Git 用户信息

请确保 Git 的用户名和邮箱与你的 GitHub 账号一致。执行以下命令检查：

```bash
git config --list
```

如果 `user.name` 或 `user.email` 与 GitHub 账号不匹配（例如使用了公司内部 GitLab），请为本项目单独设置：

```bash
git config user.name "你的 GitHub 用户名"
git config user.email "你的 GitHub 邮箱"
```

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L30-L35)

### 后端环境搭建

后端基于 Spring Boot 构建，使用 Maven 管理依赖。推荐使用 H2 内存数据库进行本地开发，无需额外配置 MySQL：

```bash
cd data-agent-management

# 使用 H2 开发环境启动（推荐）
./mvnw spring-boot:run -Dspring-boot.run.profiles=h2

# 或使用 Maven 直接编译
mvn clean package -DskipTests=true
```

如需使用 MySQL，需要先导入数据库初始化脚本：

```bash
mysql -u root -p your_database < data-agent-management/src/main/resources/sql/schema.sql
mysql -u root -p your_database < data-agent-management/src/main/resources/sql/data.sql
mysql -u root -p your_database < data-agent-management/src/main/resources/sql/product_schema.sql
mysql -u root -p your_database < data-agent-management/src/main/resources/sql/product_data.sql
```

然后修改 `data-agent-management/src/main/resources/application.yml` 中的数据库连接配置。

Sources: [CLAUDE.md](CLAUDE.md#L23-L26), [docs/QUICK_START.md](docs/QUICK_START.md#L16-L51)

### 前端环境搭建

前端基于 Vue 3 + Vite 构建。安装依赖并启动开发服务器：

```bash
cd data-agent-frontend
npm install
npm run dev
```

启动后访问 `http://localhost:3000` 即可查看前端页面。后端服务需要同时运行，前端默认会代理 API 请求到后端 `8065` 端口。

Sources: [CLAUDE.md](CLAUDE.md#L43-L49), [docs/DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md#L41-L55)

## 开发流程

### 创建特性分支

从最新的 main 分支创建特性分支进行开发：

```bash
# 同步上游最新代码
git fetch upstream
git checkout main
git rebase upstream/main

# 创建特性分支（使用有意义的分支名）
git checkout -b feature/your-feature-name
```

建议的分支命名规范：`feature/功能描述`、`fix/问题描述`、`docs/文档描述`。

### 编码规范

项目对前后端代码风格有严格要求，提交前必须通过代码格式检查。

**后端（Java）编码规范**：项目沿用 Spring AI 标准代码格式，主要规则包括：

| 规范项 | 要求 |
|--------|------|
| 缩进 | 4 个空格 |
| 行宽 | 不超过 120 字符 |
| 命名 | 类名大驼峰、方法名小驼峰、常量全大写下划线分隔 |
| 注释 | 公共类和方法必须有 JavaDoc |
| 格式工具 | Spring Java Format + Checkstyle |

**前端（TypeScript/Vue）编码规范**：

| 规范项 | 要求 |
|--------|------|
| 缩进 | 2 个空格 |
| 行宽 | 不超过 100 字符 |
| 引号 | 单引号 |
| 格式工具 | Prettier + ESLint |
| 类型检查 | TypeScript 严格模式，避免 `any` |

Sources: [docs/DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md#L107-L140), [data-agent-frontend/README-CODE-STYLE.md](data-agent-frontend/README-CODE-STYLE.md#L1-L115)

### 本地代码质量检查

在提交代码之前，**强烈建议**在本地运行完整的质量检查。项目提供了一套基于 Makefile 的本地 CI 命令，涵盖编译、格式化、代码检查等环节。

#### 后端检查流程

```mermaid
flowchart TD
    A[代码编写完成] --> B{格式化代码}
    B --> C[make format-fix\nSpring Java Format 格式化]
    C --> D{移除未使用的导入}
    D --> E[mvn spotless:apply\nSpotless 清理]
    E --> F{Checkstyle 检查}
    F -->|通过| G{编译与测试}
    F -->|失败| H[修复风格问题]
    H --> F
    G -->|通过| I[提交代码]
    G -->|失败| J[修复代码问题]
    J --> G
```

后端核心 Make 命令一览：

| 命令 | 作用 | 等效 Maven 命令 |
|------|------|-----------------|
| `make build` | 编译项目（跳过测试） | `mvnw clean package -DskipTests=true` |
| `make test` | 运行测试 | `mvnw test` |
| `make format-fix` | 格式化代码 | `mvnw spring-javaformat:apply` |
| `make format-check` | 检查格式 | `mvnw spring-javaformat:validate` |
| `make spotless-apply` | 删除未使用的导入 | `mvnw spotless:apply` |
| `make checkstyle-check` | Checkstyle 检查 | `mvnw checkstyle:check` |

#### 前端检查流程

前端检查命令在 `data-agent-frontend` 目录下执行：

| 命令 | 作用 |
|------|------|
| `npm run format` | Prettier 格式化所有代码 |
| `npm run format:check` | 检查格式是否符合规范 |
| `npm run lint` | ESLint 检查并自动修复 |
| `npm run lint:check` | 仅检查不修复 |
| `npm run type-check` | TypeScript 类型检查 |
| `npm run unused` | 检查未使用的导入和依赖 |

#### 全项目 Lint 检查

在项目根目录还可以运行全局 Lint 检查，包括 YAML 规范检查、拼写检查和换行符检查：

| 命令 | 作用 |
|------|------|
| `make lint` | 运行所有 Lint 检查 |
| `make codespell` | 拼写检查 |
| `make yaml-lint` | YAML 格式检查 |
| `make newline-check` | 换行符检查 |
| `make secrets-check` | 敏感信息泄露检查 |

Sources: [CI/make/java.mk](CI/make/java.mk#L1-L47), [CI/make/linter.mk](CI/make/linter.mk#L1-L80), [CLAUDE.md](CLAUDE.md#L8-L37)

### 提交代码

代码编写和本地检查完成后，按照项目的 Commit 规范提交。提交信息格式为：

```
<type>(<scope>): <subject>
```

其中 `type` 必须是以下之一：

| Type | 说明 | 示例 |
|------|------|------|
| `feat` | 新功能 | `feat(graph): add report export node` |
| `fix` | Bug 修复 | `fix(sql): handle null query result` |
| `docs` | 文档变更 | `docs(readme): update quick start guide` |
| `refactor` | 重构 | `refactor(vectorstore): simplify search logic` |
| `style` | 代码格式 | `style(java): fix indentation` |
| `test` | 测试相关 | `test(intent): add unit test for IntentNode` |
| `chore` | 构建/工具 | `chore(deps): upgrade spring-ai version` |
| `perf` | 性能优化 | `perf(sql): optimize query execution` |

**注意**：`subject` 不得以大写字母开头，这是 CI 自动检查的规则。

示例：

```bash
git commit -m "feat(graph): add report export node"
```

Sources: [.github/workflows/lint-pr-title.yml](.github/workflows/lint-pr-title.yml#L34-L53), [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L68-L69)

### 同步最新代码并解决冲突

在提交 PR 之前，务必再次同步上游 main 分支的最新代码：

```bash
git fetch upstream
git rebase upstream/main
```

如果出现冲突，需要手动解决冲突后再继续。确保你的分支始终基于最新的 main 分支，这样可以最大程度减少合并冲突。

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L37-L44), [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L71-L74)

## 提交 Pull Request

完成开发和本地检查后，将你的分支推送到远程仓库，然后在 GitHub 上创建 Pull Request：

```bash
git push origin feature/your-feature-name
```

创建 PR 时，请按照 PR 模板填写以下内容：

| 字段 | 要求 |
|------|------|
| PR 标题 | 遵循 Commit 规范格式，如 `feat(module): description` |
| 修改描述 | 说明本次 PR 做了什么、为什么需要这个改动 |
| 关联 Issue | 如有对应 Issue，填写 `Fixes #xxx` |
| 实现方案 | 简述你的实现思路和关键修改点 |
| 验证方式 | 说明如何验证这些改动是正确的 |

PR 标题会在 CI 中自动检查是否符合 [Conventional Commits](https://www.conventionalcommits.org/) 规范。提交后，等待团队成员进行 Code Review，根据反馈意见进行修改，直到最终合并。

Sources: [.github/PULL_REQUEST_TEMPLATE.md](.github/PULL_REQUEST_TEMPLATE.md#L1-L16), [.github/workflows/lint-pr-title.yml](.github/workflows/lint-pr-title.yml#L1-L58)

## CI/CD 检查说明

当你提交 PR 后，GitHub Actions 会自动运行一系列检查。了解这些检查有助于你在本地提前发现问题：

| 检查项 | 说明 | 工作流文件 |
|--------|------|-----------|
| PR 标题规范 | 验证 PR 标题是否符合 Conventional Commits | `lint-pr-title.yml` |
| 代码编译与测试 | 后端 Maven 编译和测试 | `build-and-test.yml` |
| 前端检查 | 前端 lint、格式化、类型检查 | `frontend-check.yml` |
| 代码风格 | 全局代码风格检查 | `linter.yml` |
| 许可证头 | 检查源文件是否包含 Apache 2.0 许可证头 | `license-check.yml` |
| 敏感信息 | 检查是否泄露密钥等敏感信息 | `secret-check.yml` |

```mermaid
flowchart LR
    A[提交 PR] --> B[PR 标题检查]
    A --> C[代码编译与测试]
    A --> D[前端检查]
    A --> E[代码风格检查]
    A --> F[许可证头检查]
    A --> G[敏感信息检查]
    B --> H{全部通过?}
    C --> H
    D --> H
    E --> H
    F --> H
    G --> H
    H -->|是| I[等待 Code Review]
    H -->|否| J[修复问题并推送]
    J --> A
```

Sources: [.github/workflows/](.github/workflows/)

## 项目目录结构速查

在贡献代码时，了解项目的目录结构有助于快速定位文件：

```
DataAgent/
├── data-agent-management/          # 后端 Spring Boot 模块
│   ├── src/main/java/              # Java 源代码
│   │   └── .../workflow/node/      #   工作流节点
│   │   └── .../service/            #   核心服务
│   │   └── .../controller/         #   API 控制器
│   └── src/main/resources/         # 配置文件与 SQL
│       └── application.yml         #   主配置文件
│       └── application-h2.yml      #   H2 开发环境配置
│       └── sql/                    #   数据库初始化脚本
├── data-agent-frontend/            # 前端 Vue 3 模块
│   ├── src/components/             #   Vue 组件
│   ├── src/views/                  #   页面视图
│   ├── src/services/               #   API 服务层
│   ├── src/router/                 #   路由配置
│   └── src/styles/                 #   全局样式
├── CI/                             # CI/CD 配置与脚本
│   ├── make/                       #   Makefile 模块
│   ├── linter/                     #   Lint 规则配置
│   └── scripts/                    #   CI 辅助脚本
├── docs/                           # 项目文档
├── docker-file/                    # Docker 部署配置
└── .github/                        # GitHub 模板与工作流
    ├── ISSUE_TEMPLATE/             #   Issue 模板
    └── workflows/                  #   CI 工作流
```

Sources: [项目目录结构](F:\workspace\AI\DataAgent-main)

## 常见问题

**Q: 我本地使用了公司内部的 GitLab，提交时用户名和邮箱不匹配怎么办？**

A: 在项目目录下执行 `git config user.name` 和 `git config user.email` 为当前项目单独配置 GitHub 账号信息，不会影响全局配置。

**Q: `make` 命令提示找不到怎么办？**

A: Windows 用户需要安装 Git Bash 或 WSL 来运行 Makefile。或者直接使用等效的 Maven/npm 命令（参考上方的"后端检查流程"表格）。部分命令如 `codespell`、`yamllint` 需要额外安装 Python 工具，可执行 `make tools` 查看所需工具列表。

Sources: [CI/make/tools.mk](CI/make/tools.mk#L1-L61)

**Q: 本地 CI 检查失败，但我确信代码逻辑没有问题？**

A: CI 检查主要关注代码风格而非逻辑正确性。请仔细阅读检查的错误输出，常见的修复方式包括：运行 `make format-fix` 自动格式化、运行 `make spotless-apply` 清理未使用的导入、检查 Commit 信息是否符合规范格式。

**Q: 提交 PR 后发现需要修改怎么办？**

A: 直接在本地分支上修改并推送即可，PR 会自动更新。无需关闭旧 PR 重新创建。如果需要修改 Commit 信息，可以使用 `git commit --amend`（最近一次提交）或 `git rebase -i`（多个提交）进行修改后强推。

**Q: 我应该从哪里开始了解项目架构？**

A: 建议按以下顺序阅读文档：[项目概述](1-xiang-mu-gai-shu) → [快速开始](2-kuai-su-kai-shi) → [系统架构总览](4-xi-tong-jia-gou-zong-lan)。如需深入了解工作流机制，可继续阅读 [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)。

## 后续阅读建议

完成贡献指南的学习后，建议按照以下路径继续深入了解项目：

```mermaid
flowchart TD
    A[贡献指南] --> B[项目概述]
    B --> C[快速开始]
    C --> D[系统架构总览]
    D --> E[前端架构与组件]
    D --> F[状态图工作流设计]
    F --> G[工作流节点详解]
    G --> H[核心服务与机制]
    H --> I[编码规范与代码格式]
    I --> J[测试与 CI/CD]
```

- **想要了解系统设计**：前往 [系统架构总览](4-xi-tong-jia-gou-zong-lan)
- **想要开发前端功能**：前往 [前端架构与组件](5-qian-duan-jia-gou-yu-zu-jian)
- **想要扩展工作流**：前往 [状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)
- **想要深入代码规范**：前往 [编码规范与代码格式](26-bian-ma-gui-fan-yu-dai-ma-ge-shi)
- **想要了解测试策略**：前往 [测试与 CI/CD](27-ce-shi-yu-ci-cd)