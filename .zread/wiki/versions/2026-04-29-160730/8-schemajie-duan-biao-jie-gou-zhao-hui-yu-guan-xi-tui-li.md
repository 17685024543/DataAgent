Schema阶段是DataAgent工作流中的关键环节，负责从数据库中召回相关的表结构信息并推理表间关系。该阶段由两个核心节点组成：**SchemaRecallNode**（表结构召回）和 **TableRelationNode**（表关系推理），通过向量检索与LLM推理相结合，为后续的SQL生成提供精确的Schema上下文。

## 1. 架构概览与核心组件

Schema阶段位于[数据准备阶段](7-shu-ju-zhun-bei-jie-duan-yi-tu-shi-bie-zheng-ju-zhao-hui-yu-cha-xun-zeng-qiang)之后，接收经过意图识别、证据召回和查询增强处理后的用户问题。该阶段的核心目标是构建一个精简且相关的数据库Schema描述，供后续的[SQL分析阶段](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing)使用。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    subgraph Schema阶段
        A[SchemaRecallNode] --> B[TableRelationNode]
    end
    
    C[QueryEnhanceNode] --> A
    B --> D[FeasibilityAssessmentNode]
    
    E[向量存储] --> A
    F[逻辑外键] --> B
    G[LLM推理] --> B
    
    classDef node fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef storage fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    classDef llm fill:#E0F7FA,stroke:#06B6D4,stroke-width:1px,color:#1F2937;
    
    class A,B node
    class E,F storage
    class G llm
```

**核心组件职责**：

| 组件 | 主要职责 | 关键依赖 | 输入状态键 | 输出状态键 |
|------|---------|----------|------------|------------|
| **SchemaRecallNode** | 基于向量检索召回相关表和列文档 | `SchemaService`, `AgentDatasourceMapper` | `QUERY_ENHANCE_NODE_OUTPUT`, `AGENT_ID` | `TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT`, `COLUMN_DOCUMENTS__FOR_SCHEMA_OUTPUT` |
| **TableRelationNode** | 构建Schema、推理表关系、LLM精选择 | `SchemaService`, `Nl2SqlService`, `SemanticModelService` | `TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT`, `COLUMN_DOCUMENTS__FOR_SCHEMA_OUTPUT`, `EVIDENCE` | `TABLE_RELATION_OUTPUT`, `DB_DIALECT_TYPE`, `GENEGRATED_SEMANTIC_MODEL_PROMPT` |

Sources: [SchemaRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SchemaRecallNode.java#L1-L154), [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L1-L254)

## 2. SchemaRecallNode：向量驱动的表结构召回

SchemaRecallNode负责从向量存储中检索与用户问题相关的数据库表结构。该节点采用**两阶段召回策略**：首先召回表文档，然后根据召回的表名获取对应的列文档。

### 2.1 表结构召回流程

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A[开始] --> B[获取输入信息]
    B --> C[查询激活数据源]
    C --> D{数据源存在?}
    D -->|否| E[返回空结果]
    D -->|是| F[检索表文档]
    F --> G[提取表名列表]
    G --> H[检索列文档]
    H --> I[生成流式输出]
    I --> J[结束]
    
    classDef process fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    
    class A,B,C,F,G,H,I,J process
    class D decision
    class E data
```

**关键实现细节**：

1. **数据源验证**：首先通过`AgentDatasourceMapper`查询Agent的激活数据源ID，确保数据源存在且可用
2. **向量检索**：调用`SchemaService.getTableDocumentsByDatasource()`进行表文档检索，使用配置的`tableTopK`和`tableSimilarityThreshold`参数
3. **表名提取**：从召回的表文档元数据中提取`name`字段，构建表名列表
4. **列文档召回**：根据表名列表调用`SchemaService.getColumnDocumentsByTableName()`获取对应的列文档

**核心代码逻辑**：
```java
// 表文档召回
List<Document> tableDocuments = new ArrayList<>(
    schemaService.getTableDocumentsByDatasource(datasourceId, input));

// 提取表名
List<String> recalledTableNames = extractTableName(tableDocuments);

// 列文档召回
List<Document> columnDocuments = schemaService.getColumnDocumentsByTableName(datasourceId, recalledTableNames);
```

Sources: [SchemaRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SchemaRecallNode.java#L80-L110)

### 2.2 向量检索策略

SchemaServiceImpl中的`getTableDocumentsByDatasource()`方法实现了具体的检索逻辑：

| 参数 | 说明 | 默认值 | 配置位置 |
|------|------|--------|----------|
| `tableTopK` | 返回的最大表文档数量 | 可配置 | `dataAgentProperties.getVectorStore().getTableTopkLimit()` |
| `tableSimilarityThreshold` | 相似度阈值 | 可配置 | `dataAgentProperties.getVectorStore().getTableSimilarityThreshold()` |
| `filterExpression` | 过滤表达式 | `datasourceId` + `vectorType=TABLE` | 动态构建 |

**过滤表达式构建**：
```java
FilterExpressionBuilder b = new FilterExpressionBuilder();
List<Filter.Expression> conditions = new ArrayList<>();
conditions.add(b.eq(Constant.DATASOURCE_ID, datasourceId.toString()).build());
conditions.add(b.eq(DocumentMetadataConstant.VECTOR_TYPE, DocumentMetadataConstant.TABLE).build());
Filter.Expression filterExpression = DynamicFilterService.combineWithAnd(conditions);
```

Sources: [SchemaServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/schema/SchemaServiceImpl.java#L250-L290)

## 3. TableRelationNode：LLM驱动的Schema构建与选择

TableRelationNode是Schema阶段的核心，负责将召回的表文档构建为结构化的SchemaDTO，并通过LLM进行智能选择，保留与用户问题最相关的表。

### 3.1 Schema构建流程

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A[开始] --> B[获取输入参数]
    B --> C[获取数据库配置]
    C --> D[获取逻辑外键]
    D --> E[构建初始Schema]
    E --> F[处理Schema选择]
    F --> G[获取语义模型]
    G --> H[构建语义模型提示]
    H --> I[生成流式输出]
    I --> J[结束]
    
    classDef process fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef data fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    
    class A,B,C,D,E,F,G,H,I,J process
```

**关键步骤解析**：

1. **数据库配置获取**：通过`DatabaseUtil.getAgentDbConfig()`获取数据库方言、连接信息等
2. **逻辑外键处理**：调用`getLogicalForeignKeys()`获取与召回表相关的逻辑外键关系
3. **初始Schema构建**：调用`SchemaService.buildSchemaFromDocuments()`构建包含表、列、外键的SchemaDTO
4. **Schema选择**：调用`Nl2SqlService.fineSelect()`进行LLM驱动的Schema精选择

Sources: [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L80-L130)

### 3.2 逻辑外键处理机制

TableRelationNode引入了**逻辑外键**概念，用于补充数据库物理外键之外的表关系定义。逻辑外键存储在`LogicalRelation`实体中，格式为`表名.列名=关联表名.关联列名`。

**逻辑外键获取与过滤**：
```java
private List<String> getLogicalForeignKeys(Long agentId, List<Document> tableDocuments) {
    // 1. 获取当前agent激活的数据源
    AgentDatasource agentDatasource = agentDatasourceService.getCurrentAgentDatasource(agentId);
    
    // 2. 从tableDocuments提取表名列表
    Set<String> recalledTableNames = tableDocuments.stream()
        .map(doc -> (String) doc.getMetadata().get("name"))
        .filter(name -> name != null && !name.isEmpty())
        .collect(Collectors.toSet());
    
    // 3. 查询该数据源的所有逻辑外键
    List<LogicalRelation> allLogicalRelations = datasourceService.getLogicalRelations(datasourceId);
    
    // 4. 过滤只保留与召回表相关的外键
    return allLogicalRelations.stream()
        .filter(lr -> recalledTableNames.contains(lr.getSourceTableName())
                || recalledTableNames.contains(lr.getTargetTableName()))
        .map(lr -> String.format("%s.%s=%s.%s", lr.getSourceTableName(), lr.getSourceColumnName(),
                lr.getTargetTableName(), lr.getTargetColumnName()))
        .distinct()
        .collect(Collectors.toList());
}
```

**外键合并策略**：逻辑外键与数据库物理外键合并时，采用**追加去重**策略，确保不产生重复关系。

Sources: [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L200-L254), [LogicalRelation.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/LogicalRelation.java)

### 3.3 LLM驱动的Schema选择

Schema选择是TableRelationNode的核心功能，通过`Nl2SqlService.fineSelect()`实现。该方法使用**混合选择器提示词**（`mix-selector.txt`）指导LLM进行表选择。

**选择流程**：
1. 构建混合选择器提示词，包含Schema信息、用户问题和参考证据
2. 调用LLM进行表选择，输出JSON数组格式的表名列表
3. 解析LLM输出，过滤掉未选中的表
4. 如果存在`sqlGenerateSchemaMissingAdvice`，执行补充选择

**提示词模板结构**：
```
你现在是一位数据分析师，你的任务是分析用户的问题和数据库schema...

【问题】
{question}

【参考信息】
{evidence}

【Answer】
```

**LLM输出解析**：
```java
// 解析JSON数组格式的表名列表
List<String> tableList = JsonUtil.getObjectMapper()
    .readValue(jsonContent, new TypeReference<List<String>>() {});

// 转换为小写并收集到Set
Set<String> selectedTables = tableList.stream()
    .map(String::toLowerCase)
    .collect(Collectors.toSet());

// 过滤SchemaDTO中的表
schemaDTO.getTable().removeIf(table -> !selectedTables.contains(table.getName().toLowerCase()));
```

Sources: [Nl2SqlServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/nl2sql/Nl2SqlServiceImpl.java#L100-L180), [mix-selector.txt](data-agent-management/src/main/resources/prompts/mix-selector.txt)

## 4. 数据结构与模型

### 4.1 SchemaDTO结构

SchemaDTO是Schema阶段的核心数据结构，包含完整的数据库Schema信息：

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | String | 数据库名称 |
| `description` | String | 数据库描述 |
| `tableCount` | Integer | 表数量 |
| `table` | List\<TableDTO\> | 表列表 |
| `foreignKeys` | List\<String\> | 外键关系列表 |

### 4.2 TableDTO结构

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | String | 表名 |
| `description` | String | 表描述 |
| `column` | List\<ColumnDTO\> | 列列表 |
| `primaryKeys` | List\<String\> | 主键列名列表 |

### 4.3 ColumnDTO结构

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | String | 列名 |
| `description` | String | 列描述 |
| `type` | String | 数据类型 |
| `data` | List\<String\> | 示例数据 |
| `enumeration` | int | 枚举值数量 |
| `range` | String | 值范围 |
| `mapping` | Map\<String, String\> | 值映射 |

**外键关系格式**：`表名.列名=关联表名.关联列名`，例如：`orders.customer_id=customers.id`

Sources: [SchemaDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/schema/SchemaDTO.java), [TableDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/schema/TableDTO.java), [ColumnDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/schema/ColumnDTO.java)

## 5. 工作流集成与调度

### 5.1 工作流位置

Schema阶段在工作流中的位置如下：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart LR
    A[QueryEnhanceNode] --> B[SchemaRecallNode]
    B --> C[TableRelationNode]
    C --> D[FeasibilityAssessmentNode]
    D --> E[PlannerNode]
    
    classDef schema fill:#E0F2FE,stroke:#0284C7,stroke-width:2px,color:#1F2937;
    classDef other fill:#F3F4F6,stroke:#6B7280,stroke-width:1px,color:#1F2937;
    
    class B,C schema
    class A,D,E other
```

### 5.2 调度器与条件路由

Schema阶段使用两个调度器控制流程：

1. **SchemaRecallDispatcher**：检查表文档是否召回成功
   - 成功：路由到`TABLE_RELATION_NODE`
   - 失败：路由到`END`

2. **TableRelationDispatcher**：控制Schema推理的流程和重试
   - 成功：路由到`FEASIBILITY_ASSESSMENT_NODE`
   - 可重试错误：路由到`TABLE_RELATION_NODE`（最多3次）
   - 不可重试错误：路由到`END`

**重试机制配置**：
- 最大重试次数：`MAX_RETRY_COUNT = 3`
- 可重试错误标识：错误信息以`RETRYABLE:`开头
- 重试计数存储：`TABLE_RELATION_RETRY_COUNT`状态键

Sources: [SchemaRecallDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/SchemaRecallDispatcher.java), [TableRelationDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/TableRelationDispatcher.java), [DataAgentConfiguration.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/config/DataAgentConfiguration.java#L200-L250)

## 6. 状态键与数据流

Schema阶段涉及的状态键定义在`Constant`类中，确保工作流各节点间的数据传递：

| 状态键 | 类型 | 说明 | 生产者 | 消费者 |
|--------|------|------|--------|--------|
| `QUERY_ENHANCE_NODE_OUTPUT` | QueryEnhanceOutputDTO | 查询增强输出 | QueryEnhanceNode | SchemaRecallNode |
| `AGENT_ID` | String | 代理ID | GraphRequest | SchemaRecallNode, TableRelationNode |
| `TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT` | List\<Document\> | 表文档列表 | SchemaRecallNode | TableRelationNode |
| `COLUMN_DOCUMENTS__FOR_SCHEMA_OUTPUT` | List\<Document\> | 列文档列表 | SchemaRecallNode | TableRelationNode |
| `EVIDENCE` | String | 证据信息 | EvidenceRecallNode | TableRelationNode |
| `TABLE_RELATION_OUTPUT` | SchemaDTO | 最终Schema | TableRelationNode | PlannerNode, SqlGenerateNode等 |
| `DB_DIALECT_TYPE` | String | 数据库方言 | TableRelationNode | SqlGenerateNode等 |
| `GENEGRATED_SEMANTIC_MODEL_PROMPT` | String | 语义模型提示 | TableRelationNode | PlannerNode |
| `TABLE_RELATION_EXCEPTION_OUTPUT` | String | 异常信息 | TableRelationNode | TableRelationDispatcher |
| `TABLE_RELATION_RETRY_COUNT` | Integer | 重试计数 | TableRelationNode | TableRelationDispatcher |

**数据流示例**：
1. `QueryEnhanceNode` → `QUERY_ENHANCE_NODE_OUTPUT` → `SchemaRecallNode`
2. `SchemaRecallNode` → `TABLE_DOCUMENTS_FOR_SCHEMA_OUTPUT`, `COLUMN_DOCUMENTS__FOR_SCHEMA_OUTPUT` → `TableRelationNode`
3. `TableRelationNode` → `TABLE_RELATION_OUTPUT`, `DB_DIALECT_TYPE` → 后续节点

Sources: [Constant.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/constant/Constant.java)

## 7. 配置与调优

### 7.1 向量检索配置

Schema阶段的向量检索性能可通过以下参数调优：

| 参数 | 配置路径 | 说明 | 建议值 |
|------|----------|------|--------|
| `tableTopkLimit` | `spring.ai.alibaba.data-agent.vector-store.table-topk-limit` | 表文档最大召回数 | 10-20 |
| `tableSimilarityThreshold` | `spring.ai.alibaba.data-agent.vector-store.table-similarity-threshold` | 表文档相似度阈值 | 0.6-0.8 |
| `maxColumnsPerTable` | `spring.ai.alibaba.data-agent.max-columns-per-table` | 每表最大列数 | 50-100 |

### 7.2 LLM推理配置

Schema选择的LLM推理可通过以下方式优化：

1. **提示词优化**：修改`mix-selector.txt`模板，调整选择指令和示例
2. **模型选择**：通过`AiModelRegistry`配置合适的Chat模型
3. **证据注入**：确保`EvidenceRecallNode`提供高质量的证据信息

### 7.3 性能优化策略

1. **并行处理**：对于大量表的Schema初始化，`SchemaServiceImpl`使用并行处理提高性能
2. **批处理**：向量存储采用批处理策略，减少API调用次数
3. **缓存机制**：`AgentDatasourceService`缓存数据源配置，减少数据库查询

Sources: [SchemaServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/schema/SchemaServiceImpl.java#L150-L250), [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java)

## 8. 错误处理与边界情况

### 8.1 错误处理机制

| 错误场景 | 处理方式 | 恢复策略 |
|----------|----------|----------|
| 数据源不存在 | 返回空结果，流式提示用户 | 终止流程 |
| 向量检索失败 | 记录日志，返回空文档 | 依赖重试机制 |
| LLM推理异常 | 检查是否可重试，最多3次 | 重试或终止 |
| JSON解析失败 | 抛出IllegalStateException | 上层捕获处理 |

### 8.2 边界情况处理

1. **空表文档**：`SchemaRecallDispatcher`检测到空表文档时，直接路由到`END`
2. **外键引用缺失表**：`buildSchemaFromDocuments()`自动加载外键引用的缺失表文档
3. **重复文档**：通过Document ID去重，避免重复添加
4. **大量表处理**：使用并行处理和批处理策略，避免单点瓶颈

**错误流式输出示例**：
```java
String failMessage = """
    \n 未检索到相关数据表

    这可能是因为：
    1. 数据源尚未初始化。
    2. 您的提问与当前数据库中的表结构无关。
    3. 请尝试点击"初始化数据源"或换一个与业务相关的问题。
    4. 如果你用A嵌入模型初始化数据源，却更换为B嵌入模型，请重新初始化数据源
    流程已终止。
    """;
```

Sources: [SchemaRecallNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SchemaRecallNode.java#L90-L110), [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L60-L80)

## 9. 扩展与定制

### 9.1 自定义表召回策略

可通过以下方式定制表召回行为：

1. **修改向量检索参数**：调整TopK和相似度阈值
2. **自定义过滤表达式**：扩展`DynamicFilterService`支持更复杂的过滤条件
3. **混合检索策略**：结合向量检索和关键词检索，提高召回准确率

### 9.2 逻辑外键管理

逻辑外键可通过以下方式管理：

1. **管理界面**：通过`LogicalRelation`实体进行CRUD操作
2. **导入导出**：支持批量导入逻辑外键配置
3. **自动发现**：基于数据特征自动推断潜在的表关系

### 9.3 Schema选择优化

Schema选择的优化方向：

1. **提示词工程**：优化`mix-selector.txt`模板，提高选择准确率
2. **少样本学习**：在提示词中添加更多领域特定的示例
3. **反馈机制**：记录用户对Schema选择的反馈，持续优化

Sources: [LogicalRelation.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/LogicalRelation.java), [mix-selector.txt](data-agent-management/src/main/resources/prompts/mix-selector.txt)

## 10. 最佳实践与建议

### 10.1 数据源初始化

1. **完整初始化**：确保数据源初始化时包含所有相关表和列
2. **外键配置**：配置完整的物理外键和逻辑外键关系
3. **语义模型**：为常用表配置语义模型，提高后续推理质量

### 10.2 问题设计

1. **明确具体**：避免过于宽泛的问题，提高Schema召回的精确度
2. **业务术语**：使用业务领域术语，与证据召回中的业务知识匹配
3. **上下文相关**：在多轮对话中保持问题的连贯性

### 10.3 监控与调优

1. **日志分析**：关注Schema阶段的日志输出，分析召回和选择效果
2. **性能监控**：监控向量检索和LLM推理的耗时
3. **A/B测试**：对比不同配置下的Schema阶段效果

## Next Steps

完成Schema阶段后，工作流将进入[SQL分析阶段：计划生成、SQL生成与执行](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing)。建议深入阅读以下相关文档：

- [逻辑外键配置](18-luo-ji-wai-jian-pei-zhi)：了解逻辑外键的详细配置方法
- [RAG 检索增强](16-rag-jian-suo-zeng-qiang)：深入理解向量检索机制
- [多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)：了解LLM模型配置
- [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian)：优化证据召回质量