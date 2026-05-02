在 DataAgent 系统中，AI 的能力上限取决于它所掌握的"知识"质量。为了让智能体准确理解用户自然语言查询并转化为正确的 SQL 和分析报告，我们需要分层配置三类知识：**语义模型**、**业务知识**和**智能体知识库**。本文档将详细介绍这三类知识的配置方法、最佳实践以及它们在工作流中的协作机制。

## 一、知识体系架构概览

DataAgent 的知识体系采用三层架构设计，每层解决不同层面的问题，共同构建智能体的完整知识图谱。

```mermaid
graph TB
    subgraph "用户查询"
        Q[用户自然语言查询]
    end
    
    subgraph "知识层"
        SM[语义模型<br/>字段映射]
        BK[业务知识<br/>业务逻辑]
        AK[智能体知识库<br/>非结构化知识]
    end
    
    subgraph "处理节点"
        E[证据召回节点]
        S[Schema召回节点]
        P[规划节点]
        SQL[SQL生成节点]
        R[报告生成节点]
    end
    
    Q --> E
    E --> S
    S --> P
    P --> SQL
    SQL --> R
    
    SM -.-> S
    SM -.-> SQL
    BK -.-> E
    AK -.-> E
    AK -.-> R
```

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L1-L20)**

## 二、语义模型配置

语义模型是 NL2SQL 的**地基**，负责建立"人类语言"到"数据库物理表/字段"的硬映射。配置不准确会导致 SQL 生成错误。

### 2.1 核心字段配置技巧

| 字段名称 | 配置要点 | 示例 |
|---------|---------|------|
| **表名/字段名** | 保持与数据库物理名称一致 | `orders`, `price2` |
| **业务名称** | 使用业务人员口语中的标准名称 | `csat_score` → "客户满意度分数" |
| **同义词** | 枚举所有可能的叫法，用逗号分隔 | `订单金额, 成交价, 销售额, 支付金额, amount` |
| **业务描述** | 解释字段的特殊取值逻辑或业务含义 | `订单状态：0代表待支付，1代表已支付/已成交...` |
| **数据类型** | 确保准确（如 `int`, `varchar`） | 决定生成的 SQL 中是否给值加引号 |

**Sources: [SemanticModel.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/SemanticModel.java#L40-L70)**

### 2.2 同义词配置最佳实践

同义词是解决用户问法多样性的关键配置，建议：

1. **枚举所有常见叫法**：包括口语化表达、专业术语、英文缩写等
2. **避免过度泛化**：不要把不相关的词填进去，否则容易造成错误的知识召回
3. **考虑中英文混合**：如 `amount` 与 `金额` 混合配置

**示例配置**：
```
字段: price2 (订单价格)
同义词: 订单金额, 成交价, 销售额, 支付金额, amount, 成交金额
```

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L30-L40)**

### 2.3 业务描述配置技巧

对于枚举值或状态码，**必须**解释每个值的含义：

```sql
-- 反例（描述不清）
描述: 订单状态字段

-- 正例（清晰描述）
描述: 订单状态：0代表待支付，1代表已支付/已成交，2代表已取消，3代表退款中。计算GMV时通常只统计状态为1的订单。
```

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L45-L55)**

### 2.4 批量导入功能

系统支持两种批量导入方式：

1. **JSON格式批量导入**：通过 `/api/semantic-model/batch-import` 接口
2. **Excel文件导入**：通过 `/api/semantic-model/import/excel` 接口，支持模板下载

**API端点**：
- `POST /api/semantic-model/batch-import` - JSON批量导入
- `POST /api/semantic-model/import/excel` - Excel文件导入
- `GET /api/semantic-model/template/download` - 下载Excel模板

**Sources: [SemanticModelController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/SemanticModelController.java#L120-L197)**

## 三、业务知识配置

业务知识是 DataAgent 的**业务逻辑字典**，解决"什么是...？"的问题，用于定义计算公式、专有名词和业务指标。

### 3.1 适用场景

当用户问"上个月的 **GMV** 是多少？"或者"**高价值用户**占比多少？"时，LLM 不知道 GMV 的公式，也不知道高价值用户的定义，这时需要业务知识召回（Recall）。

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L60-L70)**

### 3.2 配置最佳实践

| 配置项 | 配置要求 | 示例 |
|-------|---------|------|
| **业务名称** | 填写指标或术语的标准名称 | `GMV`, `复购率`, `高潜客户` |
| **描述** | 用自然语言清晰描述计算公式、过滤条件或业务定义 | `GMV（商品交易总额）= 订单表中所有状态为'已支付'或'已发货'的订单金额总和` |
| **同义词** | 填写相关同义词 | `GMV` 的同义词：`流水, 交易额, 全站销售额` |
| **是否召回** | 务必开启 | 开启后，当用户的提问涉及这些词汇时，系统会通过向量检索将这段"描述"作为上下文注入给 Prompt |

**Sources: [BusinessKnowledge.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/BusinessKnowledge.java#L30-L50)**

### 3.3 向量化状态管理

业务知识需要向量化才能被检索，系统提供以下状态：

- **PENDING**：待处理
- **PROCESSING**：处理中
- **COMPLETED**：已完成
- **FAILED**：失败（可重试）

**API端点**：
- `POST /api/business-knowledge/recall/{id}` - 设置召回状态
- `POST /api/business-knowledge/retry-embedding/{id}` - 重试向量化
- `POST /api/business-knowledge/refresh-vector-store` - 刷新所有知识到向量库

**Sources: [BusinessKnowledgeController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/BusinessKnowledgeController.java#L80-L118)**

## 四、智能体知识库配置

智能体知识库是 DataAgent 的**外脑扩充**（RAG），支持非结构化文档上传，用于提供背景信息、行业知识、SOP 或历史案例。

### 4.1 知识类型与用途

| 知识类型 | 用途 | 配置要点 |
|---------|------|---------|
| **文档 (DOCUMENT)** | 数据库Schema说明书、业务流程SOP、行业报告 | 支持 PDF, DOCX, MD 格式，可选择分块策略 |
| **问答对 (Q&A)** | 修正 Agent 错误行为的最高效方式（Few-Shot Learning） | 问题模拟用户提问，答案提供标准 SQL 或思维链 |
| **常见问题 (FAQ)** | 常见问题的标准解答 | 问题描述问题，内容提供标准答案 |

**Sources: [AgentKnowledge.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/AgentKnowledge.java#L40-L60)**

### 4.2 Q&A 配置最佳实践（⭐ 调优神器）

Q&A 是修正 Agent 错误行为最高效的方式。当发现 Agent 对某类问题 SQL 生成总是错误时，不要反复改 Prompt，直接加一个 Q&A。

**配置示例**：
```
问题 (Q): 查询去年的活跃用户数
答案 (A): 活跃用户的定义是登录次数>3次。SQL逻辑应该是：
SELECT count(distinct user_id) FROM login_logs 
WHERE login_time >= '2023-01-01' AND login_time <= '2023-12-31' 
GROUP BY user_id HAVING count(*) > 3
```

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L90-L100)**

### 4.3 分块策略选择

文档上传时支持不同的分块策略：

- **token**：基于 token 数量分块（默认）
- **recursive**：递归分块

选择建议：
- 对于结构化文档（如数据库设计文档）：使用 `recursive` 分块
- 对于一般文本文档：使用 `token` 分块

**Sources: [AgentKnowledge.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/AgentKnowledge.java#L70-L80)**

## 五、知识联动工作流

在 DataAgent 的一次完整运行中，三层知识是如何协作的？以下是一个完整的场景示例。

### 5.1 场景示例

**用户提问**："请分析上个月华东地区的 GMV 趋势，并生成报告。"

```mermaid
sequenceDiagram
    participant U as 用户查询
    participant E as 证据召回节点
    participant Q as 查询增强节点
    participant S as Schema召回节点
    participant T as 表关系推理节点
    participant P as 规划节点
    participant SQL as SQL生成节点
    participant R as 报告生成节点
    
    U->>E: 原始查询
    E->>E: 检索业务知识：GMV定义
    E->>E: 检索智能体知识库：区域划分标准
    E->>Q: 证据信息
    Q->>Q: 查询改写：翻译业务术语
    Q->>S: 改写后的查询
    S->>S: 召回表和列
    T->>T: 精选相关表，通过外键找到缺失表
    T->>T: 召回对应的语义模型
    T->>P: Schema和语义模型
    P->>P: 结合证据和Schema制定计划
    P->>SQL: 执行计划
    SQL->>SQL: 利用语义模型映射字段
    SQL->>SQL: 结合GMV定义生成WHERE条件
    SQL->>R: SQL执行结果
    R->>R: 结合知识库行业背景进行解读
    R->>U: 最终HTML报告
```

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L105-L130)**

### 5.2 各节点知识使用详情

| 工作流节点 | 使用的知识类型 | 具体作用 |
|-----------|--------------|---------|
| **证据召回节点 (EvidenceNode)** | 业务知识、智能体知识库 | 检索业务术语定义、行业背景信息 |
| **查询增强节点 (QueryEnhanceNode)** | 证据信息 | 根据证据翻译业务术语，改写用户查询 |
| **Schema召回节点 (SchemaRecallNode)** | 语义模型 | 用重写后的查询召回表和列 |
| **表关系推理节点 (TableRelationNode)** | 语义模型 | 精选相关表，通过外键找到缺失表，召回语义模型 |
| **规划节点 (PlannerNode)** | 证据、Schema、语义模型 | 制定完整的分析计划 |
| **SQL生成节点 (SQLGenerateNode)** | 语义模型 | 将业务术语映射到数据库字段，生成正确SQL |
| **报告生成节点 (ReportGeneratorNode)** | 智能体知识库 | 结合行业背景知识解读数据趋势 |

**Sources: [EvidenceRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/EvidenceRecallNode.java#L50-L80)**

## 六、避坑指南

### 6.1 语义模型配置避坑

| 问题 | 错误示例 | 正确做法 |
|-----|---------|---------|
| 在语义模型里写复杂的计算逻辑 | 在 `businessDescription` 中写 `A/B*C` | 在"业务知识"里定义复杂公式 |
| 同义词过度泛化 | 把不相关的词填入同义词 | 只填真正相关的同义词 |
| 描述使用内部黑话 | 使用公司内部术语而不解释 | 用最直白的语言解释字段含义 |

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L140-L150)**

### 6.2 业务知识配置避坑

| 问题 | 错误示例 | 正确做法 |
|-----|---------|---------|
| 描述不清 | `GMV = 订单总额` | `GMV（商品交易总额）= 订单表中所有状态为'已支付'或'已发货'的订单金额总和，不扣除退款金额` |
| 忘记开启召回 | `isRecall = false` | 确保重要业务知识的 `isRecall = true` |
| 不更新向量库 | 修改知识后不同步 | 修改后调用 `/api/business-knowledge/refresh-vector-store` 接口 |

### 6.3 智能体知识库配置避坑

| 问题 | 错误示例 | 正确做法 |
|-----|---------|---------|
| Q&A 答案不完整 | 只提供SQL，不解释逻辑 | 提供完整的思维链或SQL解释 |
| 文档分块策略不当 | 使用默认分块处理复杂文档 | 根据文档结构选择合适的分块策略 |
| 不检查向量化状态 | 上传后不检查状态 | 确保 `embeddingStatus` 为 `COMPLETED` |

## 七、配置管理API参考

### 7.1 语义模型API

| 端点 | 方法 | 功能 |
|-----|------|------|
| `/api/semantic-model` | GET | 获取语义模型列表 |
| `/api/semantic-model/{id}` | GET | 获取语义模型详情 |
| `/api/semantic-model` | POST | 创建语义模型 |
| `/api/semantic-model/{id}` | PUT | 更新语义模型 |
| `/api/semantic-model/{id}` | DELETE | 删除语义模型 |
| `/api/semantic-model/batch` | DELETE | 批量删除 |
| `/api/semantic-model/enable` | PUT | 批量启用 |
| `/api/semantic-model/disable` | PUT | 批量禁用 |
| `/api/semantic-model/batch-import` | POST | JSON批量导入 |
| `/api/semantic-model/import/excel` | POST | Excel文件导入 |

**Sources: [SemanticModelController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/SemanticModelController.java#L50-L100)**

### 7.2 业务知识API

| 端点 | 方法 | 功能 |
|-----|------|------|
| `/api/business-knowledge` | GET | 获取业务知识列表 |
| `/api/business-knowledge/{id}` | GET | 获取业务知识详情 |
| `/api/business-knowledge` | POST | 创建业务知识 |
| `/api/business-knowledge/{id}` | PUT | 更新业务知识 |
| `/api/business-knowledge/{id}` | DELETE | 删除业务知识 |
| `/api/business-knowledge/recall/{id}` | POST | 设置召回状态 |
| `/api/business-knowledge/retry-embedding/{id}` | POST | 重试向量化 |
| `/api/business-knowledge/refresh-vector-store` | POST | 刷新所有知识到向量库 |

**Sources: [BusinessKnowledgeController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/BusinessKnowledgeController.java#L50-L118)**

### 7.3 智能体知识库API

| 端点 | 方法 | 功能 |
|-----|------|------|
| `/api/agent-knowledge/{id}` | GET | 获取知识详情 |
| `/api/agent-knowledge/create` | POST | 创建知识（支持文件上传） |
| `/api/agent-knowledge/{id}` | PUT | 更新知识 |
| `/api/agent-knowledge/recall/{id}` | PUT | 更新召回状态 |
| `/api/agent-knowledge/{id}` | DELETE | 删除知识 |
| `/api/agent-knowledge/query/page` | POST | 分页查询 |
| `/api/agent-knowledge/retry-embedding/{id}` | POST | 重试向量化 |

**Sources: [AgentKnowledgeController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/AgentKnowledgeController.java#L50-L100)**

## 八、配置检查清单

### 8.1 语义模型配置检查清单

- [ ] 所有业务常用字段已配置业务名称
- [ ] 同义词覆盖了用户的常见问法
- [ ] 枚举字段的每个值都有清晰的业务描述
- [ ] 数据类型配置准确
- [ ] 状态字段已启用

### 8.2 业务知识配置检查清单

- [ ] 所有核心业务指标（如GMV、复购率等）已配置
- [ ] 描述中包含完整的计算公式或业务定义
- [ ] 同义词配置完整
- [ ] 重要知识的 `isRecall` 设置为 `true`
- [ ] 向量化状态为 `COMPLETED`

### 8.3 智能体知识库配置检查清单

- [ ] 数据库设计文档已上传（对于复杂数据库）
- [ ] 业务流程SOP已上传（如有特殊分析流程）
- [ ] 常见错误SQL的Q&A已配置
- [ ] 行业报告已上传（如需行业洞察）
- [ ] 所有知识的向量化状态为 `COMPLETED`

## 九、总结

DataAgent 的知识配置体系通过三层架构解决了 NL2SQL 系统中的核心问题：

1. **语义模型**：解决"字段在哪里"的问题，建立自然语言到数据库字段的精确映射
2. **业务知识**：解决"业务逻辑是什么"的问题，定义计算公式和业务规则
3. **智能体知识库**：解决"背景知识从哪里来"的问题，提供非结构化知识和行业洞察

通过合理配置这三层知识，并遵循本文档中的最佳实践，可以显著提升 DataAgent 的理解准确性和分析质量。记住，知识配置是一个持续优化的过程，建议定期检查和更新配置，以适应业务变化和用户需求演进。

**Sources: [KNOWLEDGE_USAGE.md](docs/KNOWLEDGE_USAGE.md#L1-L120)**

## 相关文档

- [逻辑外键配置](18-luo-ji-wai-jian-pei-zhi) - 了解如何配置表之间的逻辑关系
- [RAG 检索增强](16-rag-jian-suo-zeng-qiang) - 了解向量检索的底层机制
- [Schema阶段：表结构召回与关系推理](8-schemajie-duan-biao-jie-gou-zhao-hui-yu-guan-xi-tui-li) - 了解Schema召回的工作原理
- [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) - 了解系统配置参数