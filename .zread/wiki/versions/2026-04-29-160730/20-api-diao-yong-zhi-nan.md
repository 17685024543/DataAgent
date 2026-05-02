本文档全面介绍 DataAgent 后端提供的 REST API 和 SSE 流式接口，帮助开发者在前端 UI 之外通过编程方式集成和使用 DataAgent 的全部能力。所有接口统一以 `/api` 为根路径前缀，返回标准 JSON 格式（SSE 接口除外）。

## API 架构概览

DataAgent 后端基于 Spring Boot 构建，通过 **14 个控制器**对外暴露接口，覆盖智能体管理、聊天会话、智能分析工作流、数据源、模型配置、知识管理等领域。通信模式分为两种：**REST API**（请求-响应式）和 **SSE**（Server-Sent Events 流式推送）。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
    subgraph Client[客户端]
        FE[前端 UI]
        EXT[第三方应用]
        MCP[MCP Client]
    end

    subgraph Gateway[访问层]
        REST[REST API<br>/api/**]
        SSE_EP[SSE Endpoint<br>/api/stream/search]
        SSE_SES[Session SSE<br>/api/agent/…/sessions/stream]
    end

    subgraph Controllers[控制器层]
        AC[AgentController<br>智能体管理]
        CC[ChatController<br>会话与消息]
        GC[GraphController<br>流式智能分析]
        DC[DatasourceController<br>数据源管理]
        ADC[AgentDatasourceController<br>智能体-数据源绑定]
        MC[ModelConfigController<br>模型配置]
        SC[SemanticModelController<br>语义模型]
        BC[BusinessKnowledgeController<br>业务知识]
        AKC[AgentKnowledgeController<br>智能体知识]
        PC[PresetQuestionController<br>预设问题]
        PCfg[PromptConfigController<br>提示词配置]
        SEC[SessionEventController<br>会话事件流]
        FU[FileUploadController<br>文件上传]
        EC[EchoController<br>健康检查]
    end

    Client --> REST
    Client --> SSE_EP
    Client --> SSE_SES
    REST --> AC & CC & DC & ADC & MC & SC & BC & AKC & PC & PCfg & FU & EC
    SSE_EP --> GC
    SSE_SES --> SEC

    classDef client fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;
    classDef gateway fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef ctrl fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;

    class Client client
    class Gateway gateway
    class Controllers ctrl
```

所有 REST 接口统一返回 `ApiResponse<T>` 结构体：

```json
{
  "success": true,
  "message": "操作成功",
  "data": { ... }
}
```

分页接口额外返回 `PageResponse<T>`，扩展了 `total`、`pageNum`、`pageSize`、`totalPages` 字段。

Sources: [ApiResponse.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/vo/ApiResponse.java#L1-L62), [PageResponse.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/vo/PageResponse.java#L1-L88), [OpenApiConfig.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/OpenApiConfig.java#L1-L46)

## 认证与 API Key

DataAgent 支持通过 API Key 进行外部访问控制。API Key 的生命周期完全通过 API 管理——生成、重置、启用/禁用和删除。

**重要提示**：当前版本仅提供 API Key 的管理能力，后端尚未默认对 `X-API-Key` 请求头做拦截校验。生产环境需要自行添加拦截器实现鉴权逻辑。

### API Key 管理接口

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent/{id}/api-key` | 获取脱敏的 API Key 状态 |
| `POST` | `/api/agent/{id}/api-key/generate` | 生成新的 API Key |
| `POST` | `/api/agent/{id}/api-key/reset` | 重置 API Key（旧 Key 立即失效） |
| `DELETE` | `/api/agent/{id}/api-key` | 删除 API Key |
| `POST` | `/api/agent/{id}/api-key/enable?enabled={bool}` | 启用/禁用 API Key |

### 调用时传递 API Key

在请求头中添加 `X-API-Key` 字段：

```bash
curl -H "X-API-Key: sk-xxxxxxxxxxxx" http://localhost:8065/api/agent/1/sessions
```

### 自定义鉴权拦截器示例

```java
@Component
public class ApiKeyAuthInterceptor implements HandlerInterceptor {
    @Autowired
    private AgentService agentService;

    @Override
    public boolean preHandle(HttpServletRequest request,
                            HttpServletResponse response,
                            Object handler) throws Exception {
        String apiKey = request.getHeader("X-API-Key");
        if (apiKey == null || apiKey.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        if (!agentService.validateApiKey(apiKey)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }
        return true;
    }
}
```

Sources: [AgentController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentController.java#L120-L167), [ADVANCED_FEATURES.md](docs/ADVANCED_FEATURES.md#L24-L64)

## 核心工作流接口（SSE 流式）

这是 DataAgent 最核心的接口——通过 SSE 长连接驱动完整的智能分析工作流（意图识别 → Schema 召回 → SQL/Python 分析 → 报告生成），实时推送每个工作流节点的执行状态和结果。

### 发起智能分析请求

**端点**：`GET /api/stream/search`（`Content-Type: text/event-stream`）

**查询参数**：

| 参数 | 类型 | 必填 | 说明 |
|:---|:---|:---|:---|
| `agentId` | String | ✅ | 智能体 ID |
| `query` | String | ✅ | 用户的自然语言查询 |
| `threadId` | String | ❌ | 会话线程 ID，用于多轮对话上下文续接 |
| `humanFeedback` | boolean | ❌ | 是否启用人工反馈模式（默认 `false`） |
| `humanFeedbackContent` | String | ❌ | 人工反馈内容（当 `humanFeedback=true` 时传入） |
| `rejectedPlan` | boolean | ❌ | 是否拒绝当前计划并要求重新规划 |
| `nl2sqlOnly` | boolean | ❌ | 是否仅执行 NL2SQL 转换（不做 Python 分析和报告生成） |

**SSE 事件格式**：

每个事件的 `data` 字段为 `GraphNodeResponse` 的 JSON 序列化：

```json
{
  "agentId": "1",
  "threadId": "uuid-string",
  "nodeName": "SQL_GENERATE_NODE",
  "textType": "SQL",
  "text": "SELECT department, COUNT(*) FROM employees GROUP BY department",
  "error": false,
  "complete": false
}
```

**TextType 枚举值**：

| 值 | 说明 | 典型来源节点 |
|:---|:---|:---|
| `JSON` | JSON 结构化数据 | 意图识别、计划生成 |
| `SQL` | SQL 语句 | SQL 生成节点 |
| `PYTHON` | Python 代码 | Python 代码生成节点 |
| `MARK_DOWN` | Markdown 报告 | 报告生成节点 |
| `RESULT_SET` | SQL 查询结果集 | SQL 执行节点 |
| `TEXT` | 纯文本 / 流式文本 | 各节点的中间过程 |

**特殊事件**：

- `event: complete` — 工作流执行完成
- `event: error` — 工作流执行出错（`error=true`）

**JavaScript 调用示例**：

```javascript
const params = new URLSearchParams({
  agentId: '1',
  query: '各部门的员工数量分布情况如何？',
  threadId: '',
  humanFeedback: 'false',
  rejectedPlan: 'false',
  nl2sqlOnly: 'false'
});

const eventSource = new EventSource(`/api/stream/search?${params}`);

eventSource.onmessage = (event) => {
  const node = JSON.parse(event.data);
  console.log(`[${node.nodeName}] ${node.textType}: ${node.text}`);
};

eventSource.addEventListener('complete', () => {
  console.log('分析完成');
  eventSource.close();
});
```

**cURL 示例**（用于调试）：

```bash
curl -N "http://localhost:8065/api/stream/search?agentId=1&query=查询各部门人数&humanFeedback=false&rejectedPlan=false&nl2sqlOnly=false"
```

### 人工反馈流程

当 `humanFeedback=true` 时，工作流会在计划生成阶段暂停，等待用户反馈。用户通过同一个 SSE 连接，在下一次请求中传入反馈：

```bash
# 第一次请求：提交查询，工作流暂停于人工审核阶段
GET /api/stream/search?agentId=1&query=分析销售趋势&humanFeedback=true

# 收到包含计划的 SSE 事件后，用户审核计划

# 第二次请求：同意计划，继续执行（传入 threadId 续接会话）
GET /api/stream/search?agentId=1&query=分析销售趋势&threadId=<上一步返回的threadId>&humanFeedback=true&humanFeedbackContent=同意

# 或者：拒绝计划，要求重新规划
GET /api/stream/search?agentId=1&query=分析销售趋势&threadId=<threadId>&humanFeedback=true&rejectedPlan=true
```

**会话事件流（SSE）**

额外提供一个独立的 SSE 端点用于接收会话级别的更新事件（如自动生成的会话标题）：

```bash
GET /api/agent/{agentId}/sessions/stream
```

返回 `SessionUpdateEvent`，当系统自动为会话生成标题时，会推送 `type: "title-updated"` 事件：

```json
{
  "type": "title-updated",
  "sessionId": "uuid-string",
  "title": "自动生成的会话标题"
}
```

Sources: [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L42-L96), [GraphRequest.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/GraphRequest.java#L1-L44), [GraphNodeResponse.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/vo/GraphNodeResponse.java#L1-L67), [TextType.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/TextType.java#L1-L68), [SessionEventController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/SessionEventController.java#L1-L51), [SessionUpdateEvent.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/vo/SessionUpdateEvent.java#L1-L38)

## 智能体管理

管理智能体的完整生命周期：创建、配置、发布、下线。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent/list` | 获取智能体列表（支持 `status`、`keyword` 筛选） |
| `GET` | `/api/agent/{id}` | 获取智能体详情 |
| `POST` | `/api/agent` | 创建智能体 |
| `PUT` | `/api/agent/{id}` | 更新智能体 |
| `DELETE` | `/api/agent/{id}` | 删除智能体 |
| `POST` | `/api/agent/{id}/publish` | 发布智能体 |
| `POST` | `/api/agent/{id}/offline` | 下线智能体 |

**智能体状态流转**：`draft`（草稿）→ `published`（已发布）→ `offline`（已下线）

**创建智能体示例**：

```bash
curl -X POST "http://localhost:8065/api/agent" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "销售数据分析",
    "description": "分析销售数据并生成报告",
    "category": "数据分析",
    "tags": "销售,分析"
  }'
```

**列表查询示例**：

```bash
# 获取所有已发布智能体
curl "http://localhost:8065/api/agent/list?status=published"

# 按关键词搜索
curl "http://localhost:8065/api/agent/list?keyword=销售"
```

### 预设问题管理

为智能体配置预置问题，用户可在聊天界面快速选择。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent/{agentId}/preset-questions` | 获取预设问题列表 |
| `POST` | `/api/agent/{agentId}/preset-questions` | 批量保存预设问题 |
| `DELETE` | `/api/agent/{agentId}/preset-questions/{questionId}` | 删除单个预设问题 |

Sources: [AgentController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentController.java#L31-L167), [AgentPresetQuestionController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentPresetQuestionController.java#L1-L102)

## 会话与消息管理

管理聊天会话和消息的 CRUD 操作。会话是智能体与用户之间的对话上下文容器。

### 会话接口

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent/{id}/sessions` | 获取智能体的会话列表 |
| `POST` | `/api/agent/{id}/sessions` | 创建新会话 |
| `DELETE` | `/api/agent/{id}/sessions` | 清空智能体的所有会话 |
| `PUT` | `/api/sessions/{sessionId}/pin?isPinned={bool}` | 置顶/取消置顶 |
| `PUT` | `/api/sessions/{sessionId}/rename?title={title}` | 重命名会话 |
| `DELETE` | `/api/sessions/{sessionId}` | 删除单个会话 |

### 消息接口

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/sessions/{sessionId}/messages` | 获取会话消息列表 |
| `POST` | `/api/sessions/{sessionId}/messages` | 保存消息到会话 |

**创建会话**：

```bash
curl -X POST "http://localhost:8065/api/agent/1/sessions" \
  -H "Content-Type: application/json" \
  -d '{"title": "第一季度分析", "userId": 1}'
```

**保存消息**（请求体为 `ChatMessageDTO`）：

```bash
curl -X POST "http://localhost:8065/api/sessions/<sessionId>/messages" \
  -H "Content-Type: application/json" \
  -d '{
    "role": "user",
    "content": "请分析各部门的销售业绩",
    "messageType": "text",
    "titleNeeded": true
  }'
```

`ChatMessageDTO` 字段说明：

| 字段 | 类型 | 说明 |
|:---|:---|:---|
| `role` | String | 消息角色：`user`、`assistant`、`system` |
| `content` | String | 消息内容 |
| `messageType` | String | 消息类型：`text`、`sql`、`result`、`error` |
| `metadata` | String | JSON 格式的元数据（可选） |
| `titleNeeded` | boolean | 是否触发异步标题生成（首次用户消息时设为 `true`） |

### 报告下载

将分析结果转换为 HTML 报告并下载：

```bash
curl -X POST "http://localhost:8065/api/sessions/<sessionId>/reports/html" \
  -H "Content-Type: text/plain;charset=utf-8" \
  -d "<h1>分析报告</h1><p>...</p>" \
  -o report.html
```

Sources: [ChatController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ChatController.java#L39-L214), [ChatMessageDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/ChatMessageDTO.java#L1-L40)

## 数据源管理

管理数据库连接配置和逻辑外键关系。

### 数据源基础接口

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/datasource/types` | 获取支持的数据源类型列表 |
| `GET` | `/api/datasource` | 获取所有数据源（支持 `status`、`type` 筛选） |
| `GET` | `/api/datasource/{id}` | 获取数据源详情 |
| `GET` | `/api/datasource/{id}/tables` | 获取数据源的表列表 |
| `GET` | `/api/datasource/{id}/tables/{tableName}/columns` | 获取表的字段列表 |
| `POST` | `/api/datasource` | 创建数据源 |
| `PUT` | `/api/datasource/{id}` | 更新数据源 |
| `DELETE` | `/api/datasource/{id}` | 删除数据源 |
| `POST` | `/api/datasource/{id}/test` | 测试数据源连接 |

**支持的数据源类型**：MySQL、PostgreSQL、达梦（DM）、SQL Server、Oracle、Hive

**创建数据源示例**：

```bash
curl -X POST "http://localhost:8065/api/datasource" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "生产数据库",
    "type": "mysql",
    "host": "127.0.0.1",
    "port": 3306,
    "databaseName": "sales_db",
    "username": "readonly",
    "password": "xxx"
  }'
```

### 逻辑外键接口

为无物理外键关系的表定义业务关联关系，提升 SQL 生成准确率（详见 [逻辑外键配置](18-luo-ji-wai-jian-pei-zhi)）。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/datasource/{id}/logical-relations` | 获取逻辑外键列表 |
| `POST` | `/api/datasource/{id}/logical-relations` | 添加逻辑外键 |
| `PUT` | `/api/datasource/{id}/logical-relations/{relationId}` | 更新逻辑外键 |
| `DELETE` | `/api/datasource/{id}/logical-relations/{relationId}` | 删除逻辑外键 |
| `PUT` | `/api/datasource/{id}/logical-relations` | 批量保存（替换全部） |

### 智能体-数据源绑定接口

将数据源绑定到智能体，并选择需要分析的数据表。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent/{agentId}/datasources` | 获取智能体的数据源列表 |
| `GET` | `/api/agent/{agentId}/datasources/active` | 获取当前激活的数据源 |
| `POST` | `/api/agent/{agentId}/datasources/{datasourceId}` | 绑定数据源到智能体 |
| `DELETE` | `/api/agent/{agentId}/datasources/{datasourceId}` | 解绑数据源 |
| `POST` | `/api/agent/{agentId}/datasources/tables` | 更新选定的数据表 |
| `PUT` | `/api/agent/{agentId}/datasources/toggle` | 启用/禁用数据源 |
| `POST` | `/api/agent/{agentId}/datasources/init` | 初始化 Schema 到向量存储 |

Schema 初始化是将选定表的元数据（表结构、字段信息）提取后向量化存储的关键步骤，是智能分析能正常工作的前提。

Sources: [DatasourceController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/DatasourceController.java#L44-L302), [AgentDatasourceController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentDatasourceController.java#L38-L179)

## 模型配置管理

管理 LLM 对话模型和 Embedding 嵌入模型的配置，支持运行时热切换（详见 [多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)）。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/model-config/list` | 获取模型配置列表 |
| `POST` | `/api/model-config/add` | 新增模型配置 |
| `PUT` | `/api/model-config/update` | 更新模型配置 |
| `DELETE` | `/api/model-config/{id}` | 删除模型配置 |
| `POST` | `/api/model-config/activate/{id}` | 启用/切换模型 |
| `POST` | `/api/model-config/test` | 测试模型连通性 |
| `GET` | `/api/model-config/check-ready` | 检查模型配置就绪状态 |

**`ModelConfigDTO` 核心字段**：

| 字段 | 类型 | 说明 |
|:---|:---|:---|
| `provider` | String | 模型供应商（如 `openai`、`deepseek`） |
| `baseUrl` | String | API 基础地址 |
| `apiKey` | String | API 密钥 |
| `modelName` | String | 模型名称（如 `gpt-4o`、`deepseek-chat`） |
| `modelType` | String | 模型类型：`CHAT`（对话）或 `EMBEDDING`（嵌入） |
| `completionsPath` | String | 自定义对话端点路径（可选） |
| `embeddingsPath` | String | 自定义嵌入端点路径（可选） |
| `temperature` | Double | 温度参数（默认 0.0） |
| `maxTokens` | Integer | 最大 token 数（默认 2000） |
| `isActive` | Boolean | 是否启用 |
| `proxyEnabled` | Boolean | 是否使用代理 |

**系统要求**：至少配置并启用一个 `CHAT` 类型和一个 `EMBEDDING` 类型的模型，`check-ready` 接口用于检查此状态。

**新增模型配置示例**：

```bash
curl -X POST "http://localhost:8065/api/model-config/add" \
  -H "Content-Type: application/json" \
  -d '{
    "provider": "openai",
    "baseUrl": "https://api.openai.com/v1",
    "apiKey": "sk-xxx",
    "modelName": "gpt-4o",
    "modelType": "CHAT",
    "temperature": 0.0,
    "maxTokens": 4000
  }'
```

Sources: [ModelConfigController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ModelConfigController.java#L35-L136), [ModelConfigDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/ModelConfigDTO.java#L1-L73)

## 知识管理

DataAgent 的知识体系分为两层：**业务知识**（全局共享）和**智能体知识**（私有），两者都通过向量化后参与 RAG 检索增强（详见 [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian)）。

### 业务知识接口

业务知识在整个系统范围内共享，支持文本、QA 问答对和 FAQ 三种类型。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/business-knowledge?agentId={id}` | 获取业务知识列表（支持 `keyword` 搜索） |
| `GET` | `/api/business-knowledge/{id}` | 获取单条知识详情 |
| `POST` | `/api/business-knowledge` | 创建业务知识 |
| `PUT` | `/api/business-knowledge/{id}` | 更新业务知识 |
| `DELETE` | `/api/business-knowledge/{id}` | 删除业务知识 |
| `POST` | `/api/business-knowledge/recall/{id}?isRecall={bool}` | 启用/禁用知识召回 |
| `POST` | `/api/business-knowledge/refresh-vector-store?agentId={id}` | 刷新向量存储 |
| `POST` | `/api/business-knowledge/retry-embedding/{id}` | 重试向量化 |

### 智能体知识接口

智能体知识为特定智能体私有，支持文件上传（文档类型）和文本输入。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/agent-knowledge/{id}` | 获取知识详情 |
| `POST` | `/api/agent-knowledge/create` | 创建知识（`multipart/form-data`） |
| `PUT` | `/api/agent-knowledge/{id}` | 更新知识 |
| `DELETE` | `/api/agent-knowledge/{id}` | 删除知识 |
| `PUT` | `/api/agent-knowledge/recall/{id}?isRecall={bool}` | 启用/禁用召回 |
| `POST` | `/api/agent-knowledge/query/page` | 分页查询知识 |
| `POST` | `/api/agent-knowledge/retry-embedding/{id}` | 重试向量化 |

**知识类型（`KnowledgeType`）**：`DOCUMENT`（文档）、`QA`（问答对）、`FAQ`（常见问题）

**创建智能体知识示例**（文件上传）：

```bash
curl -X POST "http://localhost:8065/api/agent-knowledge/create" \
  -F "agentId=1" \
  -F "title=产品手册" \
  -F "type=DOCUMENT" \
  -F "splitterType=recursive" \
  -F "file=@/path/to/manual.pdf"
```

**创建 QA 类型知识示例**：

```bash
curl -X POST "http://localhost:8065/api/agent-knowledge/create" \
  -F "agentId=1" \
  -F "title=退款政策" \
  -F "type=QA" \
  -F "question=如何申请退款？" \
  -F "content=请联系客服提交退款申请，3个工作日内处理。"
```

Sources: [BusinessKnowledgeController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/BusinessKnowledgeController.java#L35-L118), [AgentKnowledgeController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentKnowledgeController.java#L38-L172), [KnowledgeType.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/enums/KnowledgeType.java#L1-L64)

## 语义模型管理

语义模型为数据库表和字段提供业务语义描述，帮助 LLM 更准确地理解数据含义并生成 SQL（详见 [Schema阶段：表结构召回与关系推理](8-schemajie-duan-biao-jie-gou-zhao-hui-yu-guan-xi-tui-li)）。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/semantic-model` | 获取语义模型列表（支持 `keyword`、`agentId` 筛选） |
| `GET` | `/api/semantic-model/{id}` | 获取详情 |
| `POST` | `/api/semantic-model` | 创建语义模型 |
| `PUT` | `/api/semantic-model/{id}` | 更新 |
| `DELETE` | `/api/semantic-model/{id}` | 删除 |
| `DELETE` | `/api/semantic-model/batch` | 批量删除（请求体为 ID 数组） |
| `PUT` | `/api/semantic-model/enable` | 批量启用（请求体为 ID 数组） |
| `PUT` | `/api/semantic-model/disable` | 批量禁用（请求体为 ID 数组） |
| `POST` | `/api/semantic-model/batch-import` | JSON 批量导入 |
| `GET` | `/api/semantic-model/template/download` | 下载 Excel 模板 |
| `POST` | `/api/semantic-model/import/excel` | Excel 文件导入（`multipart/form-data`） |

Sources: [SemanticModelController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/SemanticModelController.java#L42-L197)

## 提示词配置

管理各工作流节点使用的自定义提示词模板，支持按类型和智能体维度管理（可选功能）。

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `GET` | `/api/prompt-config/list` | 获取所有配置 |
| `GET` | `/api/prompt-config/{id}` | 获取单个配置 |
| `GET` | `/api/prompt-config/list-by-type/{promptType}?agentId={id}` | 按类型获取配置 |
| `GET` | `/api/prompt-config/active/{promptType}?agentId={id}` | 获取当前启用的配置 |
| `GET` | `/api/prompt-config/active-all/{promptType}?agentId={id}` | 获取所有启用的配置 |
| `POST` | `/api/prompt-config/save` | 创建或更新配置 |
| `DELETE` | `/api/prompt-config/{id}` | 删除配置 |
| `POST` | `/api/prompt-config/{id}/enable` | 启用配置 |

Sources: [PromptConfigController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/PromptConfigController.java#L38-L340)

## 文件上传与工具接口

### 文件上传

| 方法 | 路径 | 说明 |
|:---|:---|:---|
| `POST` | `/api/upload/avatar` | 上传头像图片（`multipart/form-data`） |
| `GET` | `/api/upload/files/**` | 获取已上传的文件 |

### 健康检查

```bash
curl http://localhost:8065/echo/ok
# 返回: ok
```

Sources: [FileUploadController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/FileUploadController.java#L42-L127), [EchoController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/EchoController.java#L1-L39)

## 完整 API 速查表

以下表格汇总了所有 API 端点，按功能域分组：

| 功能域 | 基础路径 | 控制器 |
|:---|:---|:---|
| 智能体管理 | `/api/agent` | `AgentController` |
| 预设问题 | `/api/agent/{agentId}/preset-questions` | `AgentPresetQuestionController` |
| API Key 管理 | `/api/agent/{id}/api-key/**` | `AgentController` |
| 会话管理 | `/api/agent/{id}/sessions`, `/api/sessions/{sessionId}` | `ChatController` |
| 消息管理 | `/api/sessions/{sessionId}/messages` | `ChatController` |
| 报告下载 | `/api/sessions/{sessionId}/reports/html` | `ChatController` |
| 智能分析（SSE） | `/api/stream/search` | `GraphController` |
| 会话事件流（SSE） | `/api/agent/{agentId}/sessions/stream` | `SessionEventController` |
| 数据源管理 | `/api/datasource` | `DatasourceController` |
| 智能体数据源 | `/api/agent/{agentId}/datasources` | `AgentDatasourceController` |
| 模型配置 | `/api/model-config` | `ModelConfigController` |
| 语义模型 | `/api/semantic-model` | `SemanticModelController` |
| 业务知识 | `/api/business-knowledge` | `BusinessKnowledgeController` |
| 智能体知识 | `/api/agent-knowledge` | `AgentKnowledgeController` |
| 提示词配置 | `/api/prompt-config` | `PromptConfigController` |
| 文件上传 | `/api/upload` | `FileUploadController` |
| 健康检查 | `/echo/ok` | `EchoController` |

## 典型集成流程

以下是通过 API 完成一次完整智能分析的端到端流程：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 25, "rankSpacing": 35}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A[1. 创建智能体<br>POST /api/agent] --> B[2. 配置数据源<br>POST /api/datasource]
    B --> C[3. 绑定数据源到智能体<br>POST /api/agent/{id}/datasources/{dsId}]
    C --> D[4. 选择分析表<br>POST /api/agent/{id}/datasources/tables]
    D --> E[5. 初始化 Schema<br>POST /api/agent/{id}/datasources/init]
    E --> F[6. 配置模型<br>POST /api/model-config/add]
    F --> G[7. 发布智能体<br>POST /api/agent/{id}/publish]
    G --> H[8. 创建会话<br>POST /api/agent/{id}/sessions]
    H --> I[9. 发起智能分析<br>GET /api/stream/search]
    I --> J[10. 监听 SSE 事件流]
    J --> K{收到 complete 事件?}
    K -->|否| J
    K -->|是| L[11. 下载报告<br>POST /api/sessions/{sid}/reports/html]

    classDef setup fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    classDef analyze fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef output fill:#FFF4E6,stroke:#D97706,stroke-width:1px,color:#1F2937;

    class A,B,C,D,E,F,G setup
    class H,I,J,K analyze
    class L output
```

Sources: [AgentController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentController.java#L31-L167), [DatasourceController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/DatasourceController.java#L44-L302), [AgentDatasourceController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentDatasourceController.java#L38-L179), [ModelConfigController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/ModelConfigController.java#L35-L136), [GraphController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/GraphController.java#L42-L96)

## 下一步

- 了解工作流内部的执行逻辑：[状态图工作流设计](6-zhuang-tai-tu-gong-zuo-liu-she-ji)
- 深入理解流式输出机制：[流式输出与多轮对话](13-liu-shi-shu-chu-yu-duo-lun-dui-hua)
- 探索 MCP 协议集成：[MCP 服务器集成](19-mcp-fu-wu-qi-ji-cheng)
- 查看完整配置手册：[开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce)
- 系统通过 Swagger UI 自动生成接口文档，启动后端后访问 `http://localhost:8065/swagger-ui.html` 即可查看交互式 API 文档