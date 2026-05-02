本文档详细介绍了 DataAgent 项目的编码规范和代码格式化工具配置，帮助开发者保持代码风格的一致性，提高代码质量和可维护性。

## 编码规范概览

DataAgent 项目采用多层次、多工具的编码规范体系，覆盖前端（Vue.js/TypeScript）、后端（Java）以及通用文件格式（YAML/Markdown）。项目通过自动化工具确保代码风格的一致性，并集成到 CI/CD 流程中进行持续检查。

## 前端编码规范

前端项目使用 ESLint、Prettier 和 TypeScript 等工具进行代码质量控制。

### ESLint 配置

ESLint 负责检查 JavaScript/TypeScript 代码的逻辑规范和潜在错误。配置文件位于 `data-agent-frontend/.eslintrc.js`，主要规则包括：

- **TypeScript 规则**：禁止未使用的变量，对 `any` 类型发出警告
- **Vue 组件规则**：强制要求 prop 类型定义，检查未使用的组件
- **通用规则**：强制使用 `const`，禁止 `var`，简化对象字面量
- **开发/生产环境差异**：生产环境禁止 `console.log` 和 `debugger`

Sources: [data-agent-frontend/.eslintrc.js](data-agent-frontend/.eslintrc.js#L1-L50)

### Prettier 配置

Prettier 负责自动格式化代码，确保统一的代码风格。配置文件位于 `data-agent-frontend/.prettierrc`，关键设置包括：

| 配置项 | 值 | 说明 |
|--------|-----|------|
| `semi` | `true` | 使用分号 |
| `trailingComma` | `"all"` | 尾随逗号 |
| `singleQuote` | `true` | 使用单引号 |
| `printWidth` | `100` | 最大行宽 100 字符 |
| `tabWidth` | `2` | 缩进 2 个空格 |
| `useTabs` | `false` | 使用空格缩进 |
| `bracketSpacing` | `true` | 对象括号间加空格 |
| `arrowParens` | `"avoid"` | 箭头函数单参数省略括号 |
| `endOfLine` | `"lf"` | 使用 LF 换行符 |
| `vueIndentScriptAndStyle` | `true` | Vue 文件中 script 和 style 标签内容缩进 |

Sources: [data-agent-frontend/.prettierrc](data-agent-frontend/.prettierrc#L1-L14)

### 前端代码风格文档

项目提供了详细的前端代码风格文档 `data-agent-frontend/README-CODE-STYLE.md`，其中包含：

1. **已配置的工具**：Prettier、ESLint、unimported、knip、vue-tsc
2. **安装步骤**：进入前端目录并执行 `npm install`
3. **使用命令**：
   - `npm run format`：格式化所有代码
   - `npm run format:check`：检查代码格式（不修改）
   - `npm run lint`：检查并自动修复代码规范问题
   - `npm run lint:check`：只检查不修复
   - `npm run unused`：检查未使用的导入和代码

4. **推荐的开发流程**：
   - 安装 VS Code 的 ESLint 和 Prettier 插件，启用保存时自动格式化
   - 提交前执行 `npm run lint && npm run format`
   - 定期执行 `npm run unused` 清理未使用代码

Sources: [data-agent-frontend/README-CODE-STYLE.md](data-agent-frontend/README-CODE-STYLE.md#L1-L115)

## 后端编码规范

后端 Java 项目使用 Checkstyle、Spring Java Format 和 Spotless 等工具进行代码质量控制。

### Checkstyle 配置

Checkstyle 用于检查 Java 代码是否符合预定义的编码规范。配置文件位于 `CI/src/checkstyle/checkstyle.xml`，主要检查项包括：

- **文件末尾换行**：确保文件以换行符结尾
- **导入检查**：禁止非法导入、冗余导入和未使用的导入
- **许可证头**：要求每个 Java 文件包含 Apache 2.0 许可证头

许可证头模板位于 `CI/src/checkstyle/checkstyle-header.txt`，要求格式为：

```java
/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * ...
 */
```

Sources: [CI/src/checkstyle/checkstyle.xml](CI/src/checkstyle/checkstyle.xml#L1-L206), [CI/src/checkstyle/checkstyle-header.txt](CI/src/checkstyle/checkstyle-header.txt#L1-L18)

### Spring Java Format

项目使用 `spring-javaformat-maven-plugin` 插件自动格式化 Java 代码，遵循 Spring 项目的代码风格。该插件在 `pom.xml` 中配置，版本为 `0.0.39`。

使用方法：
- **格式化代码**：执行 `mvn spring-javaformat:apply`
- **检查格式**：执行 `mvn spring-javaformat:validate`

Sources: [pom.xml](pom.xml#L200-L300)

### Spotless 插件

Spotless 插件用于自动删除未使用的导入和维护许可证头。配置位于 `pom.xml` 中，主要功能：

- **删除未使用导入**：自动移除 Java 文件中未使用的导入语句
- **许可证头管理**：自动添加或更新文件头的许可证信息
- **增量处理**：基于 `origin/main` 分支进行增量检查

使用方法：执行 `mvn spotless:apply`

Sources: [pom.xml](pom.xml#L300-L380)

## 通用文件格式规范

项目对 YAML、Markdown 等通用文件也有相应的格式规范。

### YAML 文件格式

YAML 文件使用 yamllint 工具进行格式检查，配置文件位于 `CI/linter/yamllint/.yamllint`。主要规则：

| 规则 | 配置 | 说明 |
|------|------|------|
| `indentation` | `spaces: 2` | 使用 2 个空格缩进 |
| `new-lines` | `type: unix` | 使用 Unix 换行符 |
| `trailing-spaces` | `enable` | 禁止尾随空格 |
| `new-line-at-end-of-file` | `enable` | 文件末尾必须有换行符 |
| `empty-lines` | `max: 2` | 最多允许连续 2 个空行 |
| `colons` | `max-spaces-after: 1` | 冒号后最多 1 个空格 |
| `commas` | `max-spaces-before: 1` | 逗号前最多 1 个空格 |
| `truthy` | `check-keys: false` | 不检查键的布尔值表示（避免 GitHub Actions 的 `on:` 键误报） |

Sources: [CI/linter/yamllint/.yamllint](CI/linter/yamllint/.yamllint#L1-L78)

### Markdown 文件格式

Markdown 文件使用 markdownlint 工具进行格式检查，配置文件位于 `CI/linter/markdownlint/markdown_lint_config.yaml`。当前配置禁用了部分严格规则以适应项目需求：

- **MD009**：禁用尾随空格检查
- **MD013**：禁用行长度限制
- **MD033**：禁用内联 HTML 检查
- **MD034**：禁用裸 URL 检查
- **MD040**：禁用代码块语言指定检查

Sources: [CI/linter/markdownlint/markdown_lint_config.yaml](CI/linter/markdownlint/markdown_lint_config.yaml#L1-L44)

### 文件末尾换行检查

项目使用自定义 Python 脚本 `CI/scripts/new-line-check.py` 检查所有文本文件是否以换行符结尾。该脚本会忽略以下目录和文件类型：

- **忽略目录**：`node_modules`、`.idea`、`.git`、`target`、`docs`、`docker` 等
- **忽略文件类型**：图片、视频、二进制文件、压缩包等

使用方法：
- **检查模式**：`python CI/scripts/new-line-check.py check`
- **修复模式**：`python CI/scripts/new-line-check.py fix`

Sources: [CI/scripts/new-line-check.py](CI/scripts/new-line-check.py#L1-L110)

## CI/CD 集成

编码规范检查已集成到 CI/CD 流程中，确保每次提交和合并请求都符合规范。

### 前端检查

前端检查在 GitHub Actions 的 `frontend-check.yml` 工作流中执行，包括：

1. **构建检查**：确保项目能正常构建
2. **ESLint 检查**：运行 `npm run lint:check`
3. **Prettier 格式检查**：运行 `npm run format:check`
4. **未使用代码检查**：运行 `npm run unused`

Sources: [.github/workflows/frontend-check.yml](.github/workflows/frontend-check.yml#L1-L59)

### 后端检查

后端检查在 GitHub Actions 的 `build-and-test.yml` 工作流中执行，包括：

1. **格式检查**：运行 `make format-check`（Spring Java Format）
2. **Checkstyle 检查**：运行 `make checkstyle-check`
3. **测试和构建**：运行 `make test` 和 `make build`

Sources: [.github/workflows/build-and-test.yml](.github/workflows/build-and-test.yml#L1-L60)

### 通用检查

通用文件检查在 GitHub Actions 的 `linter.yml` 工作流中执行，包括：

1. **YAML 检查**：检查 YAML 文件格式
2. **代码拼写检查**：使用 codespell 检查代码中的拼写错误
3. **换行检查**：检查文件末尾换行符

Sources: [.github/workflows/linter.yml](.github/workflows/linter.yml#L1-L35)

## Make 命令

项目提供了 Makefile 来简化常用操作：

| 命令 | 说明 |
|------|------|
| `make lint` | 运行所有 lint 检查（YAML、拼写、换行） |
| `make format-fix` | 格式化后端代码（Spring Java Format） |
| `make format-check` | 检查后端代码格式 |
| `make checkstyle-check` | 运行 Checkstyle 检查 |
| `make spotless-apply` | 运行 Spotless 插件删除未使用导入 |
| `make licenses-fix` | 修复许可证头 |
| `make licenses-check` | 检查许可证头 |
| `make markdown-lint` | 检查 Markdown 文件格式 |
| `make markdown-lint-fix` | 修复 Markdown 文件格式 |
| `make newline-check` | 检查文件末尾换行 |
| `make newline-fix` | 修复文件末尾换行 |
| `make secrets-check` | 检查代码中的敏感信息 |

Sources: [CI/make/linter.mk](CI/make/linter.mk#L1-L80), [CI/make/java.mk](CI/make/java.mk#L1-L47)

## 开发流程建议

为了确保代码符合项目规范，建议遵循以下开发流程：

### 1. 环境准备

**前端开发**：
- 安装 VS Code 的 ESLint 和 Prettier 插件
- 启用保存时自动格式化功能
- 进入 `data-agent-frontend` 目录执行 `npm install`

**后端开发**：
- 确保 Maven 环境正确配置
- 执行 `mvn spring-javaformat:apply` 格式化代码

### 2. 开发过程

- 编写代码时，IDE 会实时提示规范问题
- 定期执行格式化命令确保代码风格一致
- 提交前检查是否有未使用的导入

### 3. 提交前检查

**前端代码**：
```bash
cd data-agent-frontend
npm run lint:check
npm run format:check
npm run unused
```

**后端代码**：
```bash
make format-check
make checkstyle-check
make spotless-apply
```

**通用检查**：
```bash
make lint
```

### 4. 提交规范

提交信息需要遵循规范格式：`类型(模块): 空格 符合规范的提交信息`

例如：`feat(docs): contribute-zh 更新`

常见提交类型：
- `feat`：新功能
- `fix`：修复 Bug
- `docs`：文档更新
- `style`：代码格式调整
- `refactor`：代码重构
- `test`：测试相关
- `chore`：构建过程或辅助工具的变动

## 常见问题解答

### Q1: 如何自动修复代码格式问题？

**前端**：
```bash
cd data-agent-frontend
npm run lint
npm run format
```

**后端**：
```bash
make format-fix
make spotless-apply
```

### Q2: 如何忽略特定的 lint 规则？

**ESLint**：在代码中添加注释 `// eslint-disable-next-line 规则名称` 或在文件顶部添加 `/* eslint-disable 规则名称 */`

**Prettier**：在代码中添加注释 `// prettier-ignore` 来忽略特定行的格式化

**Checkstyle**：在代码中添加注释 `// CHECKSTYLE:OFF` 和 `// CHECKSTYLE:ON` 来忽略特定代码块

### Q3: 如何检查许可证头是否正确？

执行 `make licenses-check` 检查许可证头，如果有问题执行 `make licenses-fix` 自动修复。

### Q4: 如何处理 YAML 文件格式问题？

执行 `make yaml-lint-fix` 自动修复 YAML 文件格式问题。

## 最佳实践

1. **保持工具链更新**：定期更新 ESLint、Prettier、Checkstyle 等工具的版本
2. **使用 IDE 集成**：充分利用 IDE 的代码规范检查和自动格式化功能
3. **提交前检查**：养成提交前运行检查命令的习惯
4. **团队协作**：确保所有团队成员使用相同的工具配置
5. **文档更新**：当编码规范发生变化时，及时更新相关文档

## 下一步

了解了编码规范后，建议继续阅读以下文档：

- [测试与 CI/CD](27-ce-shi-yu-ci-cd) - 了解项目的测试策略和持续集成流程
- [贡献指南](3-gong-xian-zhi-nan) - 了解如何为项目贡献代码
- [快速开始](2-kuai-su-kai-shi) - 快速搭建开发环境