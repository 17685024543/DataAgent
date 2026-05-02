本文档详细介绍 DataAgent 项目的测试策略、代码质量保障体系和持续集成/持续交付（CI/CD）流水线。项目采用**前后端分离的测试架构**，后端基于 JUnit 5 + Spring Boot Test + JaCoCo 构建完整测试链路，前端通过 ESLint、Prettier 和 Knip 确保代码质量；所有检查在 GitHub Actions 中自动执行，同时提供本地 Makefile 命令集供开发者在提交前完成全量验证。

Sources: [build-and-test.yml](.github/workflows/build-and-test.yml#L16-L60), [frontend-check.yml](.github/workflows/frontend-check.yml#L16-L59)

## CI/CD 总体架构

项目的 CI/CD 体系由**6 个 GitHub Actions 工作流**和**1 套本地 Makefile 命令集**组成，形成了从代码风格到安全检查的多层质量门禁。

```mermaid
graph TB
    subgraph "触发事件"
        PUSH[Push to main]
        PR[Pull Request to main]
        PR_EVENT[PR 事件<br/>opened/edited/reopened]
    end

    subgraph "GitHub Actions 工作流"
        BT["🛠️ Build and Test<br/>format → check-style → test-and-build"]
        FC["Frontend Check<br/>build → eslint → prettier → unused"]
        LI["👀 Linter<br/>yaml-lint → codespell → newline-check"]
        LC["🗒️ License Check<br/>Apache License 头校验"]
        SC["🗝️ Secrets Check<br/>gitleaks 密钥泄露扫描"]
        LP["🤔 Lint PR<br/>Semantic PR Title 验证"]
    end

    subgraph "本地 Makefile 命令"
        MAKE["make <target>"]
        JAVA["Java: test / build / format-check / checkstyle-check"]
        LINT["Linter: lint / codespell / yaml-lint / newline-check"]
        TOOLS["Tools: 自动安装所有 CI 依赖"]
    end

    PUSH --> BT
    PUSH --> FC
    PUSH --> LI
    PUSH --> LC
    PUSH --> SC
    PR --> BT
    PR --> FC
    PR --> LI
    PR --> LC
    PR --> SC
    PR_EVENT --> LP

    MAKE --> JAVA
    MAKE --> LINT
    MAKE --> TOOLS
```

Sources: [build-and-test.yml](.github/workflows/build-and-test.yml#L17-L27), [frontend-check.yml](.github/workflows/frontend-check.yml#L18-L24), [linter.yml](.github/workflows/linter.yml#L17-L23), [license-check.yml](.github/workflows/license-check.yml#L17-L23), [secret-check.yml](.github/workflows/secret-check.yml#L17-L23), [lint-pr-title.yml](.github/workflows/lint-pr-title.yml#L18-L22)

## 后端测试体系

后端测试基于 **JUnit 5** 框架，结合 **Mockito** 进行单元隔离，使用 **Testcontainers** 实现数据库集成测试，并通过 **JaCoCo** 强制执行 80% 的行覆盖率门槛。

### 测试层次结构

| 测试类型 | 框架 | 覆盖范围 | 执行方式 |
|---------|------|---------|---------|
| **单元测试** | JUnit 5 + Mockito | 控制器、服务、工具类、枚举、转换器 | `make test` |
| **集成测试** | JUnit 5 + Testcontainers + H2 | 完整工作流链路（Text-to-SQL、Python 工作流） | `make test` |
| **代码覆盖率** | JaCoCo | 所有 PACKAGE 的 LINE 覆盖率 ≥ 80% | 测试阶段自动执行 |
| **代码风格** | Checkstyle + Spring Java Format | 导入规范、许可证头、格式 | `make checkstyle-check` / `make format-check` |

Sources: [pom.xml](data-agent-management/pom.xml#L391-L437), [java.mk](CI/make/java.mk#L17-L47)

### 测试依赖配置

项目在 `pom.xml` 中声明了丰富的测试依赖栈：

| 依赖 | 用途 |
|------|------|
| `spring-boot-starter-test` | Spring 测试基础设施（MockMvc、TestRestTemplate 等） |
| `junit-jupiter-api` | JUnit 5 测试框架 |
| `testcontainers` + `junit-jupiter` | 容器化集成测试（MySQL 等数据库） |
| `spring-boot-testcontainers` | Spring Boot 与 Testcontainers 深度集成 |
| `reactor-test` | WebFlux 响应式流测试 |
| `awaitility` | 异步测试等待条件 |
| `micrometer-observation-test` | 可观测性测试 |

Sources: [pom.xml](data-agent-management/pom.xml#L42-L44), [pom.xml](data-agent-management/pom.xml#L74-L77), [pom.xml](data-agent-management/pom.xml#L172-L186)

### JaCoCo 代码覆盖率配置

JaCoCo 插件配置于后端模块 `data-agent-management/pom.xml`，执行三个目标阶段：

```mermaid
graph LR
    A["prepare-agent<br/>注入覆盖率探针"] --> B["test<br/>执行测试"]
    B --> C["report<br/>生成 HTML/XML 报告"]
    C --> D["check<br/>验证覆盖率阈值"]
    
    D --> E{"LINE ≥ 80%?"}
    E -->|是| F["✅ 通过"]
    E -->|否| G["❌ 构建失败"]
```

覆盖率检查以 **PACKAGE** 为粒度，要求每个包的 **行覆盖率（LINE COVEREDRATIO）不低于 0.80**。排除了 `**/excel/**/*.class`、`**/*.xlsx` 和 `**/*.xls` 等非代码文件。

Sources: [pom.xml](data-agent-management/pom.xml#L391-L437)

### 测试编写模式

项目中的测试遵循统一的编码模式。以控制器测试为例，使用 `@ExtendWith(MockitoExtension.class)` 驱动 Mockito 注解，并通过 `@Mock` 注入依赖：

```java
@ExtendWith(MockitoExtension.class)
class AgentControllerTest {

    @Mock
    private AgentService agentService;

    private AgentController agentController;

    @BeforeEach
    void setUp() {
        agentController = new AgentController(agentService);
    }

    @Test
    void createAgent_validRequest_returnsCreatedAgent() {
        // Given - Arrange
        // When - Act
        // Then - Assert
    }
}
```

Sources: [AgentControllerTest.java](data-agent-management/src/test/java/com/alibaba/cloud/ai/dataagent/controller/AgentControllerTest.java#L35-L50)

工作流节点测试则更加复杂，需要构建完整的图状态（`OverAllState`）并模拟 LLM 服务调用。`SqlExecuteNodeTest` 展示了对数据库连接器、LLM 服务和配置属性的完整模拟链路：

Sources: [SqlExecuteNodeTest.java](data-agent-management/src/test/java/com/alibaba/cloud/ai/dataagent/workflow/node/sql/SqlExecuteNodeTest.java#L49-L80)

集成测试（如 `TextToSqlWorkflowIntegrationTest`）则将多个节点串联，验证从 SQL 生成到执行的完整工作流路径，使用 `@MockitoSettings(strictness = Strictness.LENIENT)` 放宽严格模式以适应复杂场景：

Sources: [TextToSqlWorkflowIntegrationTest.java](data-agent-management/src/test/java/com/alibaba/cloud/ai/dataagent/integration/TextToSqlWorkflowIntegrationTest.java#L51-L80)

### 测试类全景

后端测试覆盖了项目的各个核心层次：

| 测试目录 | 测试范围 | 代表性测试类 |
|---------|---------|-------------|
| `controller/` | REST API 控制器 | `AgentControllerTest`、`ChatControllerTest`、`GraphControllerTest` |
| `service/` | 业务服务层 | `AgentServiceImplTest`、`ChatSessionServiceImplTest`、`GraphServiceImplTest` |
| `workflow/node/` | 工作流节点 | `IntentRecognitionNodeTest`、`SqlGenerateNodeTest`、`PythonAnalyzeNodeTest` |
| `workflow/dispatcher/` | 路由分发器 | `FeasibilityAssessmentDispatcherTest`、`HumanFeedbackDispatcherTest` |
| `connector/` | 数据库连接器 | `SqlExecutorTest`、`ResultSetBuilderTest`、各数据库 DDL 测试 |
| `integration/` | 端到端集成 | `TextToSqlWorkflowIntegrationTest`、`PythonWorkflowIntegrationTest` |
| `util/` | 工具类 | `SqlUtilTest`、`JsonParseUtilTest`、`DateTimeUtilTest` |
| `enums/` | 枚举值校验 | `DatabaseDialectEnumTest`、`ErrorCodeEnumTest` |
| `splitter/` | 文本分割策略 | `ParagraphTextSplitterTest`、`SemanticTextSplitterTest` |

Sources: [test 目录结构](data-agent-management/src/test/java/com/alibaba/cloud/ai/dataagent/)

## 前端测试与质量检查

前端项目通过 `package.json` 中的脚本命令集成到 CI 流程，涵盖构建验证、代码规范和死代码检测三个维度。

| 命令 | 工具 | 作用 |
|------|------|------|
| `npm run build` | Vite | 生产构建验证 |
| `npm run lint:check` | ESLint | 代码质量静态检查（不修复） |
| `npm run format:check` | Prettier | 代码格式一致性检查（不修复） |
| `npm run unused` | unimported + Knip | 未使用的导入、文件和依赖检测 |
| `npm run lint` | ESLint --fix | 检查并自动修复代码问题 |
| `npm run format` | Prettier --write | 检查并自动格式化代码 |
| `npm run type-check` | vue-tsc | TypeScript 类型检查 |

Sources: [package.json](data-agent-frontend/package.json#L5-L16), [frontend-check.yml](.github/workflows/frontend-check.yml#L39-L58)

### ESLint 规则体系

前端 ESLint 配置继承了四个预设，并自定义了严格的质量规则：

| 规则类别 | 规则 | 级别 |
|---------|------|------|
| **TypeScript** | `@typescript-eslint/no-unused-vars` | error |
| **TypeScript** | `@typescript-eslint/no-explicit-any` | warn |
| **Vue** | `vue/no-unused-components` | error |
| **Vue** | `vue/require-default-prop` | error |
| **通用** | `prefer-const` | error |
| **通用** | `no-var` | error |
| **通用** | `no-console`（生产环境） | warn |

Sources: [.eslintrc.js](data-agent-frontend/.eslintrc.js#L1-L49)

### Prettier 格式规范

| 配置项 | 值 | 说明 |
|-------|-----|------|
| `semi` | true | 语句末尾分号 |
| `singleQuote` | true | 使用单引号 |
| `trailingComma` | all | 尾随逗号 |
| `printWidth` | 100 | 最大行宽 |
| `tabWidth` | 2 | 缩进空格数 |
| `endOfLine` | lf | Unix 换行符 |

Sources: [.prettierrc](data-agent-frontend/.prettierrc#L1-L13)

## 本地 CI 工具链

项目提供基于 Makefile 的本地命令集，开发者可在提交 PR 前运行完整检查，确保与 CI 流水线一致的结果。

```mermaid
graph TD
    ROOT["Makefile<br/>统一入口"]
    ROOT --> COMMON["CI/make/common.mk<br/>日志、帮助"]
    ROOT --> JAVA["CI/make/java.mk<br/>Java 构建与测试"]
    ROOT --> LINTER["CI/make/linter.mk<br/>代码质量检查"]
    ROOT --> TOOLS["CI/make/tools.mk<br/>工具安装"]

    JAVA --> TEST["make test<br/>运行全部测试"]
    JAVA --> BUILD["make build<br/>打包（跳过测试）"]
    JAVA --> FORMAT["make format-check<br/>Spring Java Format 校验"]
    JAVA --> CHECKSTYLE["make checkstyle-check<br/>Checkstyle 代码检查"]

    LINTER --> LINT["make lint<br/>全量 Linter 检查"]
    LINTER --> CODESPELL["make codespell<br/>拼写检查"]
    LINTER --> YAMLLINT["make yaml-lint<br/>YAML 语法检查"]
    LINTER --> NEWLINE["make newline-check<br/>文件末尾换行检查"]
    LINTER --> LICENSES["make licenses-check<br/>许可证头检查"]
    LINTER --> SECRETS["make secrets-check<br/>密钥泄露检查"]
    LINTER --> MDLINT["make markdown-lint<br/>Markdown 格式检查"]

    TOOLS --> INSTALL["自动安装以下工具：<br/>mvnd / license-eye / codespell<br/>yamllint / yamlfmt / gitleaks<br/>markdownlint-cli"]
```

Sources: [Makefile](Makefile#L1-L28), [java.mk](CI/make/java.mk#L1-L47), [linter.mk](CI/make/linter.mk#L1-L80), [tools.mk](CI/make/tools.mk#L1-L61)

### 常用本地命令速查

| 命令 | 作用 | 使用场景 |
|------|------|---------|
| `make help` | 查看所有可用目标 | 首次使用时了解命令列表 |
| `make tools` | 安装全部 CI 工具依赖 | 首次设置开发环境 |
| `make test` | 运行后端全部测试 | 修改代码后验证功能 |
| `make build` | 后端构建打包（跳过测试） | 需要可执行 JAR 时 |
| `make format-check` | 检查 Spring Java Format | 提交前验证代码格式 |
| `make format-fix` | 自动修复代码格式 | 格式检查失败后修正 |
| `make checkstyle-check` | Checkstyle 代码风格检查 | 检查导入和许可证头 |
| `make lint` | 运行全量 Linter（yaml + codespell + newline） | 提交前全面质量检查 |
| `make licenses-check` | 检查 Apache License 头 | 确保新文件包含许可证 |
| `make licenses-fix` | 自动添加许可证头 | 缺少许可证时批量修复 |
| `make secrets-check` | gitleaks 密钥泄露扫描 | 确保无敏感信息提交 |
| `make newline-fix` | 修复文件末尾换行 | newline-check 失败时 |

Sources: [java.mk](CI/make/java.mk#L17-L47), [linter.mk](CI/make/linter.mk#L17-L80)

## Linter 工具详解

### 拼写检查（codespell）

codespell 扫描项目中的代码和文档文件，检测拼写错误。通过 `.codespell.skip` 配置跳过目录（如 `node_modules`、`target`），通过 `.codespell.ignorewords` 定义允许的特殊词汇（如 `AfterAll`、`interruptable` 等）。

Sources: [linter.mk](CI/make/linter.mk#L23-L28), [.codespell.ignorewords](CI/linter/codespell/.codespell.ignorewords#L1-L101), [.codespell.skip](CI/linter/codespell/.codespell.skip#L1-L15)

### YAML 校验（yamllint）

yamllint 对所有 YAML 文件执行语法和风格检查，核心规则包括：2 空格缩进、Unix 换行符、文件末尾换行、最大连续空行数为 2。跳过 `node_modules`、`target`、`build` 等构建产物目录。

Sources: [.yamllint](CI/linter/yamllint/.yamllint#L17-L78)

### 许可证头校验（license-eye）

使用 Apache SkyWalking 的 license-eye 工具确保所有源文件包含标准 Apache License 2.0 许可证头。配置文件定义了版权年份范围（2024-2026）、版权持有者（Spring AI Alibaba Community）以及排除路径（如 `.md`、`.json`、`.xml`、`pom.xml` 等）。

Sources: [.licenserc.yaml](CI/linter/license/.licenserc.yaml#L14-L88)

### 新行检查（new-line-check.py）

自定义 Python 脚本检查所有源文件是否以空行结尾。支持 `check`（仅检查，失败返回非零退出码）和 `fix`（自动修复）两种模式。忽略 `node_modules`、`.idea`、`target` 等目录以及图片、二进制等非文本文件。

Sources: [new-line-check.py](CI/scripts/new-line-check.py#L1-L110)

### 密钥泄露检测（gitleaks）

使用 gitleaks 扫描项目目录，检测可能泄露的 API Key、密码、Token 等敏感信息。在每次 Push 和 PR 时自动执行。

Sources: [secret-check.yml](.github/workflows/secret-check.yml#L24-L31), [linter.mk](CI/make/linter.mk#L76-L79)

### Markdown 校验（markdownlint）

虽然当前 `make lint` 命令中暂时禁用了 markdown-lint（注释中提到"文件错误过多"），但工具已配置完成。禁用的规则包括：尾部空格（MD009）、行长度限制（MD013）、行内 HTML（MD033）、裸 URL（MD034）等，以适应文档中的灵活性需求。

Sources: [markdown_lint_config.yaml](CI/linter/markdownlint/markdown_lint_config.yaml#L16-L44), [linter.mk](CI/make/linter.mk#L19-L21)

## PR 规范与提交检查

### PR 标题规范

项目使用 `action-semantic-pull-request` 强制执行语义化 PR 标题。PR 标题必须以以下类型前缀开头：

| 类型 | 用途 |
|------|------|
| `feat` | 新功能 |
| `fix` | Bug 修复 |
| `refactor` | 重构 |
| `docs` | 文档变更 |
| `chore` | 构建/工具变更 |
| `perf` | 性能优化 |
| `infra` | 基础设施 |
| `test` | 测试相关 |
| `style` | 代码风格 |
| `revert` | 回滚 |
| `release` | 发布 |

PR 标题的主题部分不得以大写字母开头，且不允许使用全大写的作用域。

Sources: [lint-pr-title.yml](.github/workflows/lint-pr-title.yml#L30-L57)

### Java 代码检查流程

后端代码在 `build-and-test.yml` 中经历三道检查门禁：

```mermaid
graph LR
    A["格式检查<br/>make format-check<br/>Spring Java Format"] --> B["代码风格检查<br/>make checkstyle-check<br/>Checkstyle"]
    B --> C["测试 + 构建<br/>make test<br/>make build"]
    
    A -.->|失败| X1["❌ 阻断"]
    B -.->|失败| X2["❌ 阻断"]
    C -.->|失败| X3["❌ 阻断"]
```

**Spring Java Format** 通过 `spring-javaformat-maven-plugin` 插件执行，自动处理代码格式化并注入许可证头。**Checkstyle** 使用自定义配置 `CI/src/checkstyle/checkstyle.xml`，主要检查：文件末尾换行、非法导入、冗余导入、未使用的导入。

Sources: [build-and-test.yml](.github/workflows/build-and-test.yml#L33-L59), [checkstyle.xml](CI/src/checkstyle/checkstyle.xml#L21-L205)

## CI 环境配置

GitHub Actions 中的后端 CI 使用自定义的 `setup-deps` 复合 Action 安装所需运行时环境：

| 运行时 | 版本 | 用途 |
|--------|------|------|
| Java | 17 (Temurin) | 后端编译和运行 |
| Go | 1.23 | license-eye、yamlfmt 等工具 |
| Python | 3.13 | codespell、new-line-check |
| Node.js | 22 | markdownlint-cli |
| Docker | python:3.10 镜像 | Testcontainers 集成测试 |

工具安装通过 `make tools` 命令统一完成，安装 mvnd（Maven Daemon，v2.0.0-rc-3）以加速 Maven 构建。

Sources: [action.yml](CI/github-actions/setup-deps/action.yml#L16-L38), [tools.mk](CI/make/tools.mk#L19-L60)

## 贡献者本地工作流

作为贡献者，推荐在提交 PR 前按以下顺序执行本地检查：

```mermaid
graph TD
    A["1. 安装工具<br/>make tools"] --> B["2. 格式化代码<br/>make format-fix"]
    B --> C["3. 检查代码风格<br/>make checkstyle-check"]
    C --> D["4. 运行测试<br/>make test"]
    D --> E["5. 本地 Linter<br/>make lint"]
    E --> F["6. 许可证检查<br/>make licenses-check"]
    F --> G["7. 密钥检查<br/>make secrets-check"]
    G --> H["8. 提交代码<br/>git commit -m 'feat(module): 描述'"]
    H --> I["9. 创建 PR"]
```

前端开发者需要额外在 `data-agent-frontend` 目录下执行：

```bash
npm ci                          # 安装依赖
npm run build                   # 验证构建
npm run lint:check              # ESLint 检查
npm run format:check            # Prettier 检查
npm run unused                  # 未使用代码检查
```

Sources: [CONTRIBUTING-zh.md](CONTRIBUTING-zh.md#L54-L64), [frontend-check.yml](.github/workflows/frontend-check.yml#L39-L58)

## 工作流触发条件总结

| 工作流 | 触发条件 | 排除条件 | 仓库限制 |
|--------|---------|---------|---------|
| Build and Test | push/PR → main | `**.md` 文件 | spring-ai-alibaba/DataAgent |
| Frontend Check | push/PR → main | — | — |
| Linter | push/PR → main | — | spring-ai-alibaba/DataAgent |
| License Check | push/PR → main | — | spring-ai-alibaba/DataAgent |
| Secrets Check | push/PR → main | — | — |
| Lint PR Title | PR opened/edited/reopened | — | — |