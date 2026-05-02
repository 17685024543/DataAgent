本手册是 DataAgent 项目所有配置项的集中参考文档，涵盖后端（Spring Boot / Spring AI Alibaba）、前端（Vue 3 / Vite）、Docker 部署以及工程化工具链的完整配置说明。无论您是初次搭建本地环境，还是在生产环境进行精细化调优，均可在本文档中找到对应的配置路径、参数含义和默认值。

## 配置架构总览

DataAgent 采用前后端分离的全栈架构，配置体系分为四个层级。理解配置层级的加载顺序和作用域，是正确进行配置管理的前提。

```mermaid
graph TD
    A["<b>后端 Spring Boot 配置层</b><br/>application.yml / 环境变量"] --> B["<b>DataAgent 业务配置层</b><br/>spring.ai.alibaba.data-agent.*"]
    B --> C["<b>前端 Vite 配置层</b><br/>vite.config.js / package.json"]
    B --> D["<b>Docker 部署配置层</b><br/>docker-compose.yml / Dockerfile"]
    D --> A
    D --> C
    
    style A fill:#e1f5fe,stroke:#0288d1
    style B fill:#f3e5f5,stroke:#7b1fa2
    style C fill:#e8f5e9,stroke:#388e3c
    style D fill:#fff3e0,stroke:#f57c00
```

配置加载的优先级遵循 Spring Boot 的标准规则：**命令行参数 > 环境变量 > application-{profile}.yml > application.yml**。项目后端所有业务配置统一在 `spring.ai.alibaba.data-agent` 前缀下进行组织，通过 `@ConfigurationProperties` 注解绑定到对应的 Java 属性类中。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L1-L82), [Constant.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/constant/Constant.java#L27), [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L86-L90)

## 后端基础配置

### 服务端口与 API 文档

项目后端默认监听 **8065** 端口，内置 SpringDoc OpenAPI 3（Swagger）自动生成 API 文档。这些配置位于 `application.yml` 的顶层。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `server.port` | 后端服务监听端口 | `8065` |
| `springdoc.api-docs.path` | OpenAPI JSON 文档路径 | `/v3/api-docs` |
| `springdoc.swagger-ui.path` | Swagger UI 访问路径 | `/swagger-ui.html` |

启动后访问 `http://localhost:8065/swagger-ui.html` 即可查看完整的 API 文档。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L1-L8)

### 业务数据库连接

项目使用 **Druid** 连接池连接 MySQL 数据库来存储业务元数据（智能体、数据源、知识库等配置信息），该数据库**不是** Agent 分析的目标数据源。所有连接参数均支持通过环境变量覆盖默认值。

| 配置项 | 环境变量 | 说明 | 默认值 |
|--------|----------|------|--------|
| `spring.datasource.url` | `DATA_AGENT_DATASOURCE_URL` | JDBC 连接地址 | `jdbc:mysql://127.0.0.1:3306/saa_data_agent?...` |
| `spring.datasource.username` | `DATA_AGENT_DATASOURCE_USERNAME` | 数据库用户名 | `root` |
| `spring.datasource.password` | `DATA_AGENT_DATASOURCE_PASSWORD` | 数据库密码 | `root` |
| `spring.datasource.driver-class-name` | - | JDBC 驱动类 | `com.mysql.cj.jdbc.Driver` |
| `spring.datasource.type` | - | 连接池实现 | `com.alibaba.druid.pool.DruidDataSource` |

> **生产环境建议**：使用环境变量注入数据库凭证，避免在配置文件中硬编码敏感信息。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L10-L17)

### 数据库初始化配置

项目通过 Spring Boot 的 SQL 初始化机制自动建表和填充数据。初始化行为通过以下参数控制：

| 配置项 | 环境变量 | 说明 | 默认值 | 建议 |
|--------|----------|------|--------|------|
| `spring.sql.init.mode` | `DATA_AGENT_DATASOURCE_SQL_INIT` | 初始化模式 | `never` | 开发设为 `always`，生产设为 `never` |
| `spring.sql.init.schema-locations` | - | 建表脚本路径 | `classpath:sql/schema.sql` | - |
| `spring.sql.init.data-locations` | - | 数据脚本路径 | `classpath:sql/data.sql` | - |
| `spring.sql.init.continue-on-error` | - | 出错是否继续 | `true` | - |
| `spring.sql.init.separator` | - | SQL 语句分隔符 | `;` | - |
| `spring.sql.init.encoding` | - | 脚本文件编码 | `utf-8` | - |

初始化脚本位于 `data-agent-management/src/main/resources/sql/` 目录下，包含以下文件：

| 文件 | 用途 |
|------|------|
| `schema.sql` | 核心业务表结构（agent、datasource、knowledge 等） |
| `data.sql` | 示例数据（智能体、知识库、数据源示例） |
| `product_schema.sql` | 模拟产品数据表结构 |
| `product_data.sql` | 模拟产品数据 |
| `h2/schema-h2.sql` | H2 数据库适配的表结构 |
| `h2/data-h2.sql` | H2 数据库适配的示例数据 |

> **H2 开发模式**：激活 `application-h2.yml` profile 可使用内存 H2 数据库进行开发，无需外部 MySQL 依赖。H2 控制台位于 `/h2-console`。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L18-L25), [application-h2.yml](data-agent-management/src/main/resources/application-h2.yml#L5-L23)

### 日志配置

项目默认对核心包开启 DEBUG 级别日志，便于开发调试。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `logging.level.com.alibaba.cloud.ai.dataagent.service` | 服务层日志级别 | `debug` |
| `logging.level.com.alibaba.cloud.ai.dataagent.workflow.node` | 工作流节点日志级别 | `debug` |
| `logging.level.com.alibaba.cloud.ai.dataagent.mapper` | MyBatis Mapper 日志级别 | `debug` |
| `logging.level.org.springframework.jdbc` | JDBC 日志级别 | `debug` |

生产环境建议将日志级别调整为 `info` 或 `warn`。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L74-L81)

### 文件上传限制

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `spring.webflux.multipart.max-file-size` | 单文件大小上限 | `10MB` |
| `spring.webflux.multipart.max-request-size` | 请求总大小上限 | `10MB` |

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L62-L66)

## DataAgent 业务配置详解

所有业务配置均位于 `spring.ai.alibaba.data-agent` 前缀下，绑定到 `DataAgentProperties` 类。以下按功能模块分组说明。

### 通用核心参数

| 配置项 | 类 | 说明 | 默认值 |
|--------|-----|------|--------|
| `llm-service-type` | `DataAgentProperties` | LLM 调用模式：`stream`（流式）/ `block`（阻塞） | `stream` |
| `max-sql-retry-count` | `DataAgentProperties` | SQL 执行失败后的最大重试次数 | `10` |
| `max-sql-optimize-count` | `DataAgentProperties` | SQL 语义优化最大迭代次数 | `10` |
| `sql-score-threshold` | `DataAgentProperties` | SQL 优化通过的语义一致性分数阈值 | `0.95` |
| `maxturnhistory` | `DataAgentProperties` | 多轮对话中保留的历史轮数 | `5` |
| `maxplanlength` | `DataAgentProperties` | 单次规划输出的最大 token 长度 | `2000` |
| `max-columns-per-table` | `DataAgentProperties` | Schema 召回时每张表的最大预估列数 | `50` |
| `enable-sql-result-chart` | `DataAgentProperties` | 是否启用 SQL 结果自动图表化判断 | `true` |
| `enrich-sql-result-timeout` | `DataAgentProperties` | SQL 结果图表化超时时间（毫秒） | `3000` |

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L26-L55), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L27-L81)

### 向量库配置

配置前缀：`spring.ai.alibaba.data-agent.vector-store`

项目默认使用 Spring AI 的**内存向量库**（`SimpleVectorStore`），适合开发和小规模场景。生产环境可通过引入对应的 Starter 切换为 Elasticsearch、PGVector、Milvus 等持久化方案。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `table-topk-limit` | 表结构召回返回的最大文档数 | `10` |
| `table-similarity-threshold` | 表结构召回的相似度阈值（低值保证不遗漏） | `0.2` |
| `default-topk-limit` | 业务知识/智能体知识召回的最大文档数 | `8` |
| `default-similarity-threshold` | 全局默认相似度阈值 | `0.4` |
| `batch-del-topk-limit` | 批量删除时单次最大文档数 | `5000` |
| `enable-hybrid-search` | 是否启用混合检索（向量 + 关键词） | `false` |
| `elasticsearch-min-score` | ES 关键词搜索最小分数阈值 | `0.5` |
| `file-path` | SimpleVectorStore 本地序列化路径 | `./vectorstore/vectorstore.json` |

全局向量库类型由 Spring AI 的 `spring.ai.vectorstore.type` 控制，在 `application.yml` 中默认设置为 `simple`。

切换持久化向量库的步骤：

1. **引入依赖**：在 `pom.xml` 中添加对应 Starter（如 `spring-ai-starter-vector-store-pgvector`）
2. **配置连接参数**：在 `application.yml` 中填写对应向量库的连接信息
3. **设置类型**：修改 `spring.ai.vectorstore.type` 为对应值
4. **建立索引**：参考项目提供的 ES Schema 结构为其他向量库建立等效索引

ES Schema 参考结构：

```json
{
  "mappings": {
    "properties": {
      "content": { "type": "text", "fields": { "keyword": { "type": "keyword", "ignore_above": 256 } } },
      "embedding": { "type": "dense_vector", "dims": 1024, "index": true, "similarity": "cosine" },
      "id": { "type": "text", "fields": { "keyword": { "type": "keyword", "ignore_above": 256 } } },
      "metadata": {
        "properties": {
          "agentId": { "type": "text", "fields": { "keyword": { "type": "keyword" } } },
          "agentKnowledgeId": { "type": "long" },
          "businessTermId": { "type": "long" },
          "concreteAgentKnowledgeType": { "type": "text", "fields": { "keyword": { "type": "keyword" } } },
          "vectorType": { "type": "text", "fields": { "keyword": { "type": "keyword" } } }
        }
      }
    }
  }
}
```

> `metadata` 中的字段类型至关重要，错误的类型会导致过滤条件失效。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L27-L35), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L257-L298)

### 嵌入模型批处理策略

配置前缀：`spring.ai.alibaba.data-agent.embedding-batch`

当向量化文本时，系统会将文本按 token 限制进行分批处理，避免超出 Embedding API 的调用限制。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `encoding-type` | 文本编码类型（对应 jtokkit EncodingType） | `cl100k_base` |
| `max-token-count` | 每批次最大 token 数 | `8000` |
| `reserve-percentage` | 预留缓冲百分比（0-1） | `0.2` |
| `max-text-count` | 每批次最大文本数量（DashScope 限制为 10） | `10` |

> DashScope API 每次最多处理 10 条文本，如使用其他 Embedding 服务可适当调大 `max-text-count`。

Sources: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L233-L255)

### 文本切分策略

配置前缀：`spring.ai.alibaba.data-agent.text-splitter`

系统支持五种文本切分策略，用于将长文档切分为适合向量化的片段。全局 `chunk-size` 为所有策略共享。

#### 全局配置

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `chunk-size` | 分块大小（基于 token 数量） | `1000` |

#### TokenTextSplitter（基于 Token 数量）

前缀：`text-splitter.token`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `min-chunk-size-chars` | 最小分块字符数 | `400` |
| `min-chunk-length-to-embed` | 嵌入最小分块长度 | `10` |
| `max-num-chunks` | 最大分块数量 | `5000` |
| `keep-separator` | 是否保留分隔符 | `true` |

#### RecursiveCharacterTextSplitter（递归字符分割）

前缀：`text-splitter.recursive`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `chunk-overlap` | 相邻分块的重叠字符数 | `200` |
| `separators` | 自定义分隔符列表（数组） | `null`（使用内置默认值） |

#### SentenceTextSplitter（基于句子边界）

前缀：`text-splitter.sentence`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `sentence-overlap` | 保留前一个分块的最后 N 个句子 | `1` |

#### SemanticTextSplitter（基于语义相似度）

前缀：`text-splitter.semantic`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `min-chunk-size` | 最小分块大小（字符数） | `200` |
| `max-chunk-size` | 最大分块大小（字符数） | `1000` |
| `similarity-threshold` | 语义相似度阈值（0-1，越低越容易分块） | `0.5` |

> 语义切分需要调用 Embedding 模型计算相似度，处理速度较慢但分块质量更高。

#### ParagraphTextSplitter（基于段落边界）

前缀：`text-splitter.paragraph`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `paragraph-overlap-chars` | 段落重叠字符数 | `200` |

Sources: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L96-L229)

### Python 代码执行器配置

配置前缀：`spring.ai.alibaba.data-agent.code-executor`

当 Agent 需要执行复杂的数据分析时，会自动生成 Python 代码并在隔离环境中运行。系统支持 **Docker 容器**和**本地进程**两种执行模式。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `code-pool-executor` | 执行器类型：`DOCKER` / `LOCAL` | `DOCKER`（yml 中默认 `local`） |
| `python-max-tries-count` | Python 代码执行最大重试次数 | `5` |
| `image-name` | Docker 镜像名称 | `continuumio/anaconda3:latest` |
| `container-name-prefix` | 容器名称前缀 | `nl2sql-python-exec-` |
| `host` | 服务主机地址（null 使用默认） | `null` |
| `task-queue-size` | 任务阻塞队列大小 | `5` |
| `core-container-num` | 核心容器最大数量 | `2` |
| `temp-container-num` | 临时容器最大数量 | `2` |
| `core-thread-size` | 线程池核心线程数 | `5` |
| `max-thread-size` | 线程池最大线程数 | `5` |
| `code-timeout` | Python 代码执行超时时间 | `60s` |
| `container-timeout` | 容器最大运行时长（毫秒） | `3000` |
| `limit-memory` | 容器内存限制（MB） | `500` |
| `cpu-core` | 容器 CPU 核数 | `1` |
| `network-mode` | 容器网络模式 | `none` |
| `temp-container-alive-time` | 临时容器存活时间（分钟） | `5` |

> **本地模式（`local`）**：开发环境便捷选择，无需 Docker，但缺少沙箱隔离。
> **Docker 模式（`docker`）**：生产环境推荐，提供完整的进程和资源隔离。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L37-L41), [CodeExecutorProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/CodeExecutorProperties.java#L32-L127)

### 文件存储配置

配置前缀：`spring.ai.alibaba.data-agent.file`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `type` | 存储类型：`LOCAL` / `OSS` | `local` |
| `path-prefix` | 对象存储路径前缀 | `data-agent` |
| `path` | 本地上传目录路径 | `uploads` |
| `url-prefix` | 对外暴露的访问 URL 前缀 | `/uploads` |
| `imageSize` | 头像图片大小上限（字节） | `2097152`（2MB） |

> **Windows 环境注意事项**：`path` 配置不要使用 `./` 前缀，Windows 路径拼接可能导致识别问题。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L42-L48), [FileStorageProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/FileStorageProperties.java#L33-L68)

### 阿里云 OSS 配置

配置前缀：`spring.ai.alibaba.data-agent.file.oss`

仅在 `file.type` 设置为 `oss` 时生效。所有参数支持通过环境变量注入。

| 配置项 | 环境变量 | 说明 |
|--------|----------|------|
| `access-key-id` | `OSS_ACCESS_KEY_ID` | 访问密钥 ID |
| `access-key-secret` | `OSS_ACCESS_KEY_SECRET` | 访问密钥 Secret |
| `endpoint` | `OSS_ENDPOINT` | OSS 端点地址 |
| `bucket-name` | `OSS_BUCKET_NAME` | 存储桶名称 |
| `custom-domain` | `OSS_CUSTOM_DOMAIN` | 自定义域名（可选） |

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L49-L54), [OssStorageProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/OssStorageProperties.java#L29-L56)

### 报告资源配置

配置前缀：`spring.ai.alibaba.data-agent.report-template`

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `marked-url` | Marked.js CDN 地址（Markdown 渲染） | `https://mirrors.sustech.edu.cn/cdnjs/ajax/libs/marked/12.0.0/marked.min.js` |
| `echarts-url` | ECharts CDN 地址（图表库） | `https://mirrors.sustech.edu.cn/cdnjs/ajax/libs/echarts/5.5.0/echarts.min.js` |

> 内网环境如无法访问外网 CDN，需替换为内部镜像地址。

Sources: [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java#L83-L93)

### Langfuse 可观测性配置

配置前缀：`spring.ai.alibaba.data-agent.langfuse`

Langfuse 提供 LLM 调用的全链路追踪能力，包括 token 消耗、延迟统计和调用链分析。项目通过 OpenTelemetry OTLP 协议将追踪数据发送到 Langfuse 服务端。

| 配置项 | 环境变量 | 说明 | 默认值 |
|--------|----------|------|--------|
| `enabled` | `LANGFUSE_ENABLED` | 是否启用 | `false` |
| `host` | `LANGFUSE_HOST` | Langfuse 服务地址 | 空 |
| `public-key` | `LANGFUSE_PUBLIC_KEY` | 项目 Public Key | 空 |
| `secret-key` | `LANGFUSE_SECRET_KEY` | 项目 Secret Key | 空 |

启用示例：

```yaml
spring:
  ai:
    alibaba:
      data-agent:
        langfuse:
          enabled: true
          host: https://cloud.langfuse.com
          public-key: pk-lf-...
          secret-key: sk-lf-...
```

或通过环境变量：`LANGFUSE_ENABLED=true LANGFUSE_HOST=https://cloud.langfuse.com ...`

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L56-L61), [OpenTelemetryConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenTelemetryConfig.java#L44-L107)

## 前端配置

前端基于 **Vue 3 + Vite + TypeScript** 构建，配置集中在 `data-agent-frontend/` 目录。

### Vite 构建配置

前端开发服务器默认监听 **3000** 端口，并配置了 API 代理将 `/api`、`/nl2sql`、`/uploads` 请求转发到后端 `http://localhost:8065`。

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `server.port` | 开发服务器端口 | `3000` |
| `server.proxy./api` | API 代理目标 | `http://localhost:8065` |
| `server.proxy./nl2sql` | NL2SQL 接口代理目标 | `http://localhost:8065` |
| `server.proxy./uploads` | 文件上传代理目标 | `http://localhost:8065` |
| `server.historyApiFallback` | SPA 路由回退 | `true` |
| `build.outDir` | 构建输出目录 | `dist` |
| `build.assetsDir` | 静态资源目录 | `assets` |

前端代码中使用 `@` 别名指向 `src/` 目录，在 `vite.config.js` 和 `tsconfig.json` 中均已配置。

Sources: [vite.config.js](data-agent-frontend/vite.config.js#L20-L49), [tsconfig.json](data-agent-frontend/tsconfig.json#L24-L27)

### 开发脚本命令

| 命令 | 说明 |
|------|------|
| `npm run dev` | 启动开发服务器（绑定 127.0.0.1） |
| `npm run build` | 生产构建 |
| `npm run preview` | 预览生产构建结果 |
| `npm run lint` | ESLint 检查并自动修复 |
| `npm run lint:check` | 仅检查不修复 |
| `npm run format` | Prettier 格式化 |
| `npm run format:check` | Prettier 格式检查 |
| `npm run type-check` | TypeScript 类型检查 |
| `npm run unused` | 检测未使用的依赖和代码 |

Sources: [package.json](data-agent-frontend/package.json#L5-L16)

### ESLint 代码检查规则

前端通过 `.eslintrc.js` 配置了 Vue 3 + TypeScript 的代码检查规则，核心规则包括：

| 规则 | 级别 | 说明 |
|------|------|------|
| `@typescript-eslint/no-unused-vars` | `error` | 禁止未使用的变量 |
| `@typescript-eslint/no-explicit-any` | `warn` | 避免使用 `any` 类型 |
| `vue/multi-word-component-names` | `off` | 允许单词组件名 |
| `vue/no-unused-components` | `error` | 禁止未使用的组件 |
| `prefer-const` | `error` | 优先使用 `const` |
| `no-var` | `error` | 禁止使用 `var` |

Sources: [.eslintrc.js](data-agent-frontend/.eslintrc.js#L1-L50)

### Prettier 格式化规则

| 配置项 | 值 | 说明 |
|--------|-----|------|
| `semi` | `true` | 使用分号 |
| `singleQuote` | `true` | 使用单引号 |
| `trailingComma` | `all` | 尾逗号 |
| `printWidth` | `100` | 行宽限制 |
| `tabWidth` | `2` | 缩进空格数 |
| `endOfLine` | `lf` | 换行符统一为 LF |

Sources: [.prettierrc](data-agent-frontend/.prettierrc#L1-L13)

### TypeScript 配置

| 配置项 | 值 | 说明 |
|--------|-----|------|
| `target` | `ES2020` | 编译目标 |
| `module` | `ESNext` | 模块系统 |
| `moduleResolution` | `bundler` | 模块解析策略 |
| `strict` | `true` | 严格模式 |
| `noUnusedLocals` | `true` | 禁止未使用的局部变量 |
| `noUnusedParameters` | `true` | 禁止未使用的参数 |

Sources: [tsconfig.json](data-agent-frontend/tsconfig.json#L2-L21)

## Docker 部署配置

### 整体架构

Docker Compose 编排了完整的服务栈，包含后端、前端、业务数据库和模拟数据源。

```mermaid
graph LR
    subgraph "Docker Compose 服务栈"
        FE["<b>frontend</b><br/>Nginx :3000"]
        BE["<b>backend</b><br/>Spring Boot :8065"]
        MYSQL["<b>mysql</b><br/>业务数据库 :3306"]
        MYSQLDATA["<b>mysql-data</b><br/>模拟数据源 :3306"]
        PGDATA["<b>postgres-data</b><br/>模拟数据源 :5432"]
    end
    
    FE -->|"proxy /api"| BE
    BE -->|"jdbc"| MYSQL
    BE -->|"jdbc"| MYSQLDATA
    BE -->|"jdbc"| PGDATA
```

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L15-L121)

### 后端 Dockerfile

后端采用**两阶段构建**：第一阶段使用 Maven 构建 JAR 包，第二阶段基于 JDK 17 运行时镜像运行。

| 构建阶段 | 基础镜像 | 说明 |
|----------|----------|------|
| `build` | `eclipse-temurin:17-jdk-jammy` | 安装 Maven 和 Git，执行 `mvn install -DskipTests` |
| 运行时 | `eclipse-temurin:17-jdk-jammy` | 安装 Python 3，复制 JAR 包并启动 |

启动命令支持外部配置文件覆盖：

```
ENTRYPOINT ["java", "-jar", "app.jar", "--spring.config.location=classpath:application.yml,optional:file:/app/config/application.yml"]
```

在 `docker-compose.yml` 中通过 `environment` 注入环境变量覆盖配置：

| 环境变量 | 说明 |
|----------|------|
| `DATA_AGENT_DATASOURCE_URL` | 数据库连接地址（指向 Docker 内部 MySQL） |
| `DATA_AGENT_DATASOURCE_USERNAME` | 数据库用户名 |
| `DATA_AGENT_DATASOURCE_PASSWORD` | 数据库密码 |
| `DATA_AGENT_DATASOURCE_SQL_INIT` | 初始化模式（设为 `always`） |
| `AI_DASHSCOPE_API_KEY` | DashScope API 密钥 |

Sources: [Dockerfile-backend](docker-file/Dockerfile-backend#L15-L68), [docker-compose.yml](docker-file/docker-compose.yml#L35-L59)

### 前端 Dockerfile

前端同样采用两阶段构建：

| 构建阶段 | 基础镜像 | 说明 |
|----------|----------|------|
| `builder` | `node:20-alpine` | 执行 `npm install` 和 `npm run build` |
| 运行时 | `nginx:alpine` | 复制 `dist/` 到 Nginx 静态目录 |

Sources: [Dockerfile-frontend](docker-file/Dockerfile-frontend#L15-L41)

### Nginx 配置

Nginx 作为前端静态资源服务器，同时反向代理 API 请求到后端。

| 路径规则 | 行为 | 目标 |
|----------|------|------|
| `/` | 提供静态文件 + SPA 回退 | `/usr/share/nginx/html` |
| `/api/*` | 反向代理到后端 | `http://backend:8065` |
| `/nl2sql/*` | 反向代理到后端 | `http://backend:8065` |

关键代理配置：

- `proxy_buffering off`：禁用缓冲，支持 SSE（Server-Sent Events）流式输出
- `proxy_read_timeout 24h`：长超时，适应 LLM 推理延迟
- SSE MIME 类型已注册：`text/event-stream sse`

Sources: [nginx.conf](docker-file/config/nginx.conf#L19-L63)

### 模拟数据源

独立的 `docker-compose-datasource.yml` 仅启动 MySQL 和 PostgreSQL 模拟数据源，用于本地开发测试。

| 数据源 | 镜像 | 端口映射 | 说明 |
|--------|------|----------|------|
| MySQL | `mysql:8.0` | `13306:3306` | 自动导入 `config/mysql/` 下的初始化 SQL |
| PostgreSQL | `postgres:15` | `15432:5432` | 自动导入 `config/postgres/` 下的初始化 SQL |

Sources: [docker-compose-datasource.yml](docker-file/docker-compose-datasource.yml#L15-L51)

## 工程化工具链配置

### Makefile 构建目标

项目通过 Makefile 聚合了所有构建、测试和代码质量检查命令。实际实现分布在 `CI/make/` 下的多个 `.mk` 文件中。

| 命令 | 说明 |
|------|------|
| `make build` | Maven 打包（跳过测试） |
| `make test` | 运行测试 |
| `make format-fix` | Spring Java Format 自动格式化 |
| `make format-check` | 格式检查 |
| `make spotless-apply` | Spotless 代码格式化 |
| `make checkstyle-check` | Checkstyle 静态检查 |
| `make lint` | 综合代码检查（YAML + 拼写 + 换行符） |
| `make codespell` | 拼写检查 |
| `make yaml-lint` | YAML 格式检查 |
| `make licenses-check` | License 头检查 |
| `make newline-check` | 文件末尾换行符检查 |
| `make secrets-check` | 密钥泄露检查 |

Sources: [CI/make/java.mk](CI/make/java.mk#L17-L47), [CI/make/linter.mk](CI/make/linter.mk#L17-L80)

### 代码质量工具链

| 工具 | 用途 | 配置文件 |
|------|------|----------|
| **Checkstyle** | Java 代码风格检查 | `CI/src/checkstyle/checkstyle.xml` |
| **Spotless** | License 头 + 代码格式化 | 根 `pom.xml` 中配置 |
| **Spring Java Format** | Spring 官方代码格式 | Maven 插件 |
| **ESLint** | 前端代码检查 | `data-agent-frontend/.eslintrc.js` |
| **Prettier** | 前端代码格式化 | `data-agent-frontend/.prettierrc` |
| **codespell** | 拼写检查 | `CI/linter/codespell/` |
| **yamllint** | YAML 格式检查 | `CI/linter/yamllint/.yamllint` |
| **markdownlint** | Markdown 格式检查 | `CI/linter/markdownlint/` |
| **gitleaks** | 密钥泄露检测 | CI 脚本 |
| **JaCoCo** | 代码覆盖率（≥80%） | Maven 插件配置 |

Sources: [pom.xml](pom.xml#L292-L376), [CI/make/tools.mk](CI/make/tools.mk#L21-L61)

## 环境变量速查表

以下汇总所有可通过环境变量覆盖的配置项，便于在 CI/CD 和容器化部署中使用：

| 环境变量 | 对应配置项 | 用途 |
|----------|-----------|------|
| `DATA_AGENT_DATASOURCE_URL` | `spring.datasource.url` | 业务数据库连接地址 |
| `DATA_AGENT_DATASOURCE_USERNAME` | `spring.datasource.username` | 数据库用户名 |
| `DATA_AGENT_DATASOURCE_PASSWORD` | `spring.datasource.password` | 数据库密码 |
| `DATA_AGENT_DATASOURCE_SQL_INIT` | `spring.sql.init.mode` | SQL 初始化模式 |
| `LANGFUSE_ENABLED` | `...langfuse.enabled` | Langfuse 启用开关 |
| `LANGFUSE_HOST` | `...langfuse.host` | Langfuse 服务地址 |
| `LANGFUSE_PUBLIC_KEY` | `...langfuse.public-key` | Langfuse Public Key |
| `LANGFUSE_SECRET_KEY` | `...langfuse.secret-key` | Langfuse Secret Key |
| `OSS_ACCESS_KEY_ID` | `...file.oss.access-key-id` | OSS 访问密钥 ID |
| `OSS_ACCESS_KEY_SECRET` | `...file.oss.access-key-secret` | OSS 访问密钥 Secret |
| `OSS_ENDPOINT` | `...file.oss.endpoint` | OSS 端点地址 |
| `OSS_BUCKET_NAME` | `...file.oss.bucket-name` | OSS 存储桶 |
| `OSS_CUSTOM_DOMAIN` | `...file.oss.custom-domain` | OSS 自定义域名 |
| `AI_DASHSCOPE_API_KEY` | - | DashScope API 密钥（Docker 部署用） |

> `...` 表示 `spring.ai.alibaba.data-agent` 前缀的简写。

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L10-L61)

## 推荐阅读

完成配置后，您可以按照以下路径继续深入了解项目：

- 若需要快速搭建开发环境，请参考 [快速开始](2-kuai-su-kai-shi)
- 若需要了解数据库表结构设计，请参考 [数据库设计与初始化](24-shu-ju-ku-she-ji-yu-chu-shi-hua)
- 若需要进行 Docker 容器化部署，请参考 [Docker 部署指南](25-docker-bu-shu-zhi-nan)
- 若需要配置向量库和混合检索，请参考 [向量库扩展与混合检索](21-xiang-liang-ku-kuo-zhan-yu-hun-he-jian-suo)
- 若需要接入 Langfuse 可观测性，请参考 [可观测性配置](22-ke-guan-ce-xing-pei-zhi)
- 若需要配置知识库和语义模型，请参考 [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian)
- 若需要了解编码规范和格式化，请参考 [编码规范与代码格式](26-bian-ma-gui-fan-yu-dai-ma-ge-shi)