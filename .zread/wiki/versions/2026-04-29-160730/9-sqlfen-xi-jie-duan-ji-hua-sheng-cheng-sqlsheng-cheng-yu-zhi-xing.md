SQL分析阶段是DataAgent工作流的核心执行环节，负责将用户问题转化为可执行的数据库查询，并获取分析所需的数据。该阶段由三个关键节点组成：**计划生成（PlannerNode）**、**SQL生成（SqlGenerateNode）** 和 **SQL执行（SqlExecuteNode）**，通过状态图（StateGraph）实现精确的流程控制和错误恢复机制。

## 阶段概述与工作流定位

SQL分析阶段位于DataAgent工作流的中间执行层，承接Schema阶段的表结构召回结果，为后续的Python分析和报告生成提供数据基础。根据架构文档，该阶段在整体流程中的位置如下：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    A[Schema阶段输出] --> B[PlannerNode]
    B --> C[PlanExecutorNode]
    C --> D[SqlGenerateNode]
    D --> E[SemanticConsistencyNode]
    E --> F[SqlExecuteNode]
    F --> G[Python分析阶段]
    
    classDef stage fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    classDef node fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef check fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    
    class A,G stage;
    class B,C,D,F node;
    class E check;
```

该阶段的核心职责包括：
1. **智能计划生成**：基于用户问题和数据库Schema生成多步执行计划
2. **SQL代码生成**：根据计划中的具体步骤生成符合方言规范的SQL查询
3. **语义一致性验证**：确保生成的SQL与用户意图和业务逻辑一致
4. **SQL执行与结果处理**：执行SQL查询并获取结构化数据

## 计划生成节点（PlannerNode）

PlannerNode是SQL分析阶段的起点，负责将用户问题分解为可执行的步骤序列。该节点采用**大语言模型驱动**的计划生成策略，结合数据库Schema、业务知识和用户反馈生成结构化的执行计划。

### 核心架构与数据流

PlannerNode的执行流程遵循标准的LLM调用模式：

```java
// PlannerNode.java - 核心执行逻辑
@Override
public Map<String, Object> apply(OverAllState state) throws Exception {
    // 1. 检查是否为NL2SQL模式
    Boolean onlyNl2sql = state.value(IS_ONLY_NL2SQL, false);
    
    // 2. 根据模式选择处理逻辑
    Flux<ChatResponse> flux = onlyNl2sql ? handleNl2SqlOnly() : handlePlanGenerate(state);
    
    // 3. 包装为流式输出
    Flux<ChatResponse> chatResponseFlux = Flux.concat(
        Flux.just(ChatResponseUtil.createPureResponse(TextType.JSON.getStartSign())), 
        flux,
        Flux.just(ChatResponseUtil.createPureResponse(TextType.JSON.getEndSign())));
    
    // 4. 创建流式生成器
    Flux<GraphResponse<StreamingOutput>> generator = FluxUtil.createStreamingGeneratorWithMessages(
        this.getClass(), state, v -> Map.of(PLANNER_NODE_OUTPUT, ...), chatResponseFlux);
    
    return Map.of(PLANNER_NODE_OUTPUT, generator);
}
```

Sources: [PlannerNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PlannerNode.java#L52-L68)

### 计划生成策略

PlannerNode支持两种主要的计划生成模式：

**1. 完整分析模式**：生成包含SQL生成、Python分析和报告生成的多步计划
**2. NL2SQL模式**：仅生成SQL查询的简化计划

计划生成的关键输入包括：
- **规范化查询**（canonicalQuery）：经过查询增强节点处理后的用户问题
- **数据库Schema**：来自Schema阶段的表结构信息
- **业务知识**（evidence）：从知识库检索的相关业务术语和规则
- **语义模型**（semanticModel）：业务指标和维度的语义定义
- **用户反馈**（validationError）：人工复核时提供的修改建议

### 计划数据结构

生成的执行计划采用标准化的JSON格式，包含以下核心字段：

```json
{
  "thought_process": "简要描述分析思路，明确提到检查的表和字段",
  "execution_plan": [
    {
      "step": 1,
      "tool_to_use": "SQL_GENERATE_NODE",
      "tool_parameters": {
        "instruction": "详细的SQL需求描述"
      }
    },
    {
      "step": 2,
      "tool_to_use": "PYTHON_GENERATE_NODE",
      "tool_parameters": {
        "instruction": "详细的Python编程需求"
      }
    },
    {
      "step": 3,
      "tool_to_use": "REPORT_GENERATOR_NODE",
      "tool_parameters": {
        "summary_and_recommendations": "报告大纲和建议"
      }
    }
  ]
}
```

Sources: [Plan.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/planner/Plan.java#L30-L45)，[ExecutionStep.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/planner/ExecutionStep.java#L28-L68)

### 提示词工程

PlannerNode使用精心设计的提示词模板，指导LLM生成高质量的执行计划：

```java
// PromptHelper.java - 构建计划生成提示词
String plannerPrompt = PromptConstant.getPlannerPromptTemplate().render(params);
```

提示词包含以下关键部分：
1. **角色定义**：高级数据分析专家
2. **用户反馈处理**：最高优先级的反馈整合
3. **核心任务流程**：解构需求、Schema验证、策略制定、生成计划
4. **可用工具说明**：SQL_GENERATE_NODE、PYTHON_GENERATE_NODE、REPORT_GENERATOR_NODE
5. **输出格式要求**：严格的JSON格式规范

Sources: [PromptHelper.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/prompt/PromptHelper.java#L94-L104)，[planner.txt](data-agent-management/src/main/resources/prompts/planner.txt#L1-L154)

## SQL生成节点（SqlGenerateNode）

SqlGenerateNode负责根据计划步骤生成具体的SQL查询语句，支持**初始生成**和**错误修复**两种模式，具备智能重试和方言适配能力。

### 执行流程与重试机制

SqlGenerateNode实现了基于状态图的智能重试逻辑：

```java
// SqlGenerateNode.java - 重试控制逻辑
@Override
public Map<String, Object> apply(OverAllState state) throws Exception {
    // 1. 检查重试次数限制
    int count = state.value(SQL_GENERATE_COUNT, 0);
    if (count >= properties.getMaxSqlRetryCount()) {
        // 达到最大重试次数，结束流程
        return Map.of(SQL_GENERATE_OUTPUT, StateGraph.END, SQL_GENERATE_COUNT, 0);
    }
    
    // 2. 获取当前步骤的执行指令
    String promptForSql = getCurrentExecutionStepInstruction(state);
    
    // 3. 根据重试原因选择处理策略
    SqlRetryDto retryDto = StateUtil.getObjectValue(state, SQL_REGENERATE_REASON, SqlRetryDto.class);
    if (retryDto.sqlExecuteFail()) {
        // SQL执行失败，使用错误修复提示词
        return handleRetryGenerateSql(state, originalSql, errorMsg, promptForSql);
    } else if (retryDto.semanticFail()) {
        // 语义一致性校验失败，使用错误修复提示词
        return handleRetryGenerateSql(state, originalSql, errorMsg, promptForSql);
    } else {
        // 初始生成，使用标准SQL生成提示词
        return handleGenerateSql(state, promptForSql);
    }
}
```

Sources: [SqlGenerateNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlGenerateNode.java#L66-L129)

### SQL生成策略

SqlGenerateNode根据不同的场景采用不同的提示词策略：

**1. 初始SQL生成**：
```java
// 使用标准SQL生成提示词
String prompt = PromptHelper.buildNewSqlGeneratorPrompt(sqlGenerationDTO);
newSqlFlux = llmService.toStringFlux(llmService.callSystem(prompt));
```

**2. 错误修复生成**：
```java
// 使用SQL错误修复提示词
String errorFixerPrompt = PromptHelper.buildSqlErrorFixerPrompt(sqlGenerationDTO);
newSqlFlux = llmService.toStringFlux(llmService.callUser(errorFixerPrompt));
```

### SQL生成提示词设计

SQL生成提示词包含以下关键约束：

1. **方言兼容性**：严格遵循目标数据库的语法规范
2. **结果集控制**：避免SELECT *，只选择必要字段
3. **性能优化**：检查JOIN顺序，避免非必要子查询
4. **安全转义**：对所有表名和列名进行转义，避免保留字冲突
5. **格式规范**：仅输出SQL语句，不包含Markdown标记

```sql
-- 正确的输出示例（无额外标记）
select `id`, `name` from `user`;

-- 错误的输出示例（包含Markdown标记）
```sql
select `id`, `name` from `user`;
```
```

Sources: [new-sql-generate.txt](data-agent-management/src/main/resources/prompts/new-sql-generate.txt#L1-L76)，[sql-error-fixer.txt](data-agent-management/src/main/resources/prompts/sql-error-fixer.txt#L1-L72)

### 语义一致性校验

在SQL生成后，系统会进行语义一致性校验，确保生成的SQL与用户意图一致：

```java
// SemanticConsistencyNode.java - 语义一致性校验逻辑
@Override
public Map<String, Object> apply(OverAllState state) throws Exception {
    // 1. 构建语义一致性检查DTO
    SemanticConsistencyDTO semanticConsistencyDTO = SemanticConsistencyDTO.builder()
        .dialect(dialect)
        .sql(sql)
        .executionDescription(getCurrentExecutionStepInstruction(state))
        .schemaInfo(buildMixMacSqlDbPrompt(schemaDTO, true))
        .userQuery(userQuery)
        .evidence(evidence)
        .build();
    
    // 2. 调用LLM进行语义一致性检查
    Flux<ChatResponse> validationResultFlux = nl2SqlService.performSemanticConsistency(semanticConsistencyDTO);
    
    // 3. 处理校验结果
    boolean isPassed = !validationResult.startsWith("不通过");
    if (!isPassed) {
        // 校验失败，触发SQL重新生成
        return Map.of(SEMANTIC_CONSISTENCY_NODE_OUTPUT, false, 
                     SQL_REGENERATE_REASON, SqlRetryDto.semantic(validationResult));
    }
    
    return Map.of(SEMANTIC_CONSISTENCY_NODE_OUTPUT, true);
}
```

Sources: [SemanticConsistencyNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SemanticConsistencyNode.java#L57-L101)

## SQL执行节点（SqlExecuteNode）

SqlExecuteNode负责执行生成的SQL查询，处理查询结果，并为后续分析阶段准备数据。该节点实现了**业务逻辑优先**的执行模式，确保数据查询的可靠性和性能。

### 执行架构与数据流

SqlExecuteNode的执行流程包含以下关键步骤：

```java
// SqlExecuteNode.java - 核心执行逻辑
@Override
public Map<String, Object> apply(OverAllState state) throws Exception {
    // 1. 获取当前步骤和SQL查询
    Integer currentStep = PlanProcessUtil.getCurrentStepNumber(state);
    String sqlQuery = StateUtil.getStringValue(state, SQL_GENERATE_OUTPUT);
    sqlQuery = nl2SqlService.sqlTrim(sqlQuery);
    
    // 2. 获取数据库配置
    String agentIdStr = StateUtil.getStringValue(state, Constant.AGENT_ID);
    Long agentId = Long.valueOf(agentIdStr);
    DbConfigBO dbConfig = databaseUtil.getAgentDbConfig(agentId);
    
    // 3. 执行SQL查询
    return executeSqlQuery(state, currentStep, sqlQuery, dbConfig, agentId);
}
```

Sources: [SqlExecuteNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlExecuteNode.java#L89-L110)

### 数据库访问抽象

系统通过Accessor接口实现数据库访问的抽象，支持多种数据库方言：

```java
// Accessor.java - 数据库访问接口
public interface Accessor {
    // 执行SQL查询并返回结果
    ResultSetBO executeSqlAndReturnObject(DbConfigBO dbConfig, DbQueryParameter param) throws Exception;
    
    // 获取数据库Schema信息
    List<TableInfoBO> showTables(DbConfigBO dbConfig, DbQueryParameter param) throws Exception;
    List<ColumnInfoBO> showColumns(DbConfigBO dbConfig, DbQueryParameter param) throws Exception;
}
```

Sources: [Accessor.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/connector/accessor/Accessor.java#L37-L76)

### 结果处理与图表配置

SqlExecuteNode不仅执行SQL查询，还会智能地为结果集配置可视化方案：

```java
// SqlExecuteNode.java - 图表配置丰富化
private DisplayStyleBO enrichResultSetWithChartConfig(OverAllState state, ResultSetBO resultSetBO) {
    if (!this.properties.isEnableSqlResultChart()) {
        // 图表功能禁用，使用默认表格显示
        displayStyle.setType("table");
        return displayStyle;
    }
    
    try {
        // 1. 获取用户查询
        String userQuery = StateUtil.getCanonicalQuery(state);
        
        // 2. 将SQL结果转换为JSON字符串
        String sqlResultJson = JsonUtil.getObjectMapper()
            .writeValueAsString(resultSetBO.getData().stream().limit(20).toList());
        
        // 3. 构建LLM提示词
        String userPrompt = String.format("""
            # 正式任务
            <最新>用户输入: %s
            范例数据: %s
            # 输出
            """, userQuery, sqlResultJson);
        
        // 4. 调用LLM生成图表配置
        String chartConfigJson = llmService.toStringFlux(llmService.call(systemPrompt, userPrompt))
            .collect(StringBuilder::new, StringBuilder::append)
            .map(StringBuilder::toString)
            .block(Duration.ofMillis(properties.getEnrichSqlResultTimeout()));
        
        // 5. 解析图表配置
        if (chartConfigJson != null && !chartConfigJson.trim().isEmpty()) {
            String content = MarkdownParserUtil.extractText(chartConfigJson.trim());
            displayStyle = jsonParseUtil.tryConvertToObject(content, DisplayStyleBO.class);
        }
    } catch (Exception e) {
        // 图表配置生成失败，不影响主流程
        log.error("Failed to enrich ResultSetBO with chart config", e);
    }
    return displayStyle;
}
```

Sources: [SqlExecuteNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlExecuteNode.java#L208-L267)

### 错误处理与状态管理

SqlExecuteNode实现了完善的错误处理机制，包括：

1. **SQL执行失败**：触发SQL重新生成
2. **连接异常**：记录错误日志并提供用户反馈
3. **结果集处理**：支持大结果集的分页和采样

```java
// SqlExecuteNode.java - 错误处理
try {
    // 执行SQL查询
    ResultSetBO resultSetBO = dbAccessor.executeSqlAndReturnObject(dbConfig, dbQueryParameter);
    // 处理成功结果
    result.putAll(Map.of(SQL_EXECUTE_NODE_OUTPUT, updatedResults, ...));
} catch (Exception e) {
    String errorMessage = e.getMessage();
    log.error("SQL execution failed - SQL as follows: \n {} \n ", sqlQuery, e);
    // 记录重试原因，触发SQL重新生成
    result.put(SQL_REGENERATE_REASON, SqlRetryDto.sqlExecute(errorMessage));
}
```

Sources: [SqlExecuteNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlExecuteNode.java#L184-L193)

## 调度与流程控制

SQL分析阶段通过多个Dispatcher节点实现精确的流程控制，确保节点间的正确路由和错误恢复。

### SqlGenerateDispatcher

SqlGenerateDispatcher负责根据SQL生成结果决定下一步流程：

```java
// SqlGenerateDispatcher.java - SQL生成后调度
@Override
public String apply(OverAllState state) {
    Optional<Object> optional = state.value(SQL_GENERATE_OUTPUT);
    if (optional.isEmpty()) {
        int currentCount = state.value(SQL_GENERATE_COUNT, properties.getMaxSqlRetryCount());
        if (currentCount < properties.getMaxSqlRetryCount()) {
            // 生成失败，重新生成
            return SQL_GENERATE_NODE;
        }
        // 达到最大重试次数，结束流程
        return END;
    }
    
    String sqlGenerateOutput = (String) optional.get();
    if (END.equals(sqlGenerateOutput)) {
        // 检测到流程结束标志
        return END;
    } else {
        // SQL生成成功，进入语义一致性检查
        return SEMANTIC_CONSISTENCY_NODE;
    }
}
```

Sources: [SqlGenerateDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/SqlGenerateDispatcher.java#L40-L65)

### SQLExecutorDispatcher

SQLExecutorDispatcher根据SQL执行结果决定后续流程：

```java
// SQLExecutorDispatcher.java - SQL执行后调度
@Override
public String apply(OverAllState state) {
    SqlRetryDto retryDto = StateUtil.getObjectValue(state, SQL_REGENERATE_REASON, SqlRetryDto.class);
    if (retryDto.sqlExecuteFail()) {
        // SQL运行失败，需要重新生成
        return SQL_GENERATE_NODE;
    } else {
        // SQL运行成功，返回计划执行节点
        return PLAN_EXECUTOR_NODE;
    }
}
```

Sources: [SQLExecutorDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/SQLExecutorDispatcher.java#L33-L44)

## 配置参数与调优

SQL分析阶段的行为通过以下配置参数进行调优：

### 重试控制参数

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `spring.ai.alibaba.data-agent.max-sql-retry-count` | SQL执行失败最大重试次数 | 10 |
| `spring.ai.alibaba.data-agent.max-sql-optimize-count` | SQL优化最多次数 | 10 |
| `spring.ai.alibaba.data-agent.sql-score-threshold` | SQL优化分数阈值 | 0.95 |

### 图表配置参数

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `spring.ai.alibaba.data-agent.enable-sql-result-chart` | 是否启用SQL执行结果图表判断 | true |
| `spring.ai.alibaba.data-agent.enrich-sql-result-timeout` | 执行SQL结果图表化超时时间（毫秒） | 3000 |

### 性能调优建议

1. **重试次数设置**：根据数据库负载和网络稳定性调整`max-sql-retry-count`
2. **超时时间配置**：根据LLM响应时间和数据量调整`enrich-sql-result-timeout`
3. **图表功能控制**：对于简单查询场景，可禁用`enable-sql-result-chart`提升性能

## 错误恢复与自愈机制

SQL分析阶段实现了多层次的错误恢复机制：

### 1. SQL语法错误恢复
当SQL执行失败时，系统自动触发SQL错误修复流程：
```mermaid
flowchart TD
    A[SQL执行失败] --> B{错误类型判断}
    B -->|语法错误| C[使用sql-error-fixer提示词]
    B -->|语义错误| D[使用semantic-consistency校验]
    B -->|连接错误| E[记录错误并终止]
    C --> F[重新生成SQL]
    D --> F
    F --> G[重新执行SQL]
    G --> H{执行成功?}
    H -->|是| I[继续流程]
    H -->|否| J[检查重试次数]
    J -->|未超限| A
    J -->|已超限| K[终止流程]
    
    classDef process fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef decision fill:#FEF3C7,stroke:#F59E0B,stroke-width:1px,color:#1F2937;
    classDef error fill:#FFF1F2,stroke:#EF4444,stroke-width:1px,color:#1F2937;
    classDef success fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    
    class A,E,G,J,K process;
    class B,H decision;
    class C,D,F process;
    class I success;
```

### 2. 语义一致性校验失败恢复
当语义一致性校验失败时，系统会：
1. 记录具体的失败原因
2. 将原因反馈给SqlGenerateNode
3. 使用修正后的提示词重新生成SQL

### 3. 计划验证失败恢复
当PlanExecutorNode验证计划失败时，系统会：
1. 记录验证错误信息
2. 将错误信息反馈给PlannerNode
3. 重新生成包含修正建议的执行计划

## 相关节点依赖关系

SQL分析阶段与其他工作流节点存在紧密的依赖关系：

| 节点 | 输入依赖 | 输出依赖 |
|------|----------|----------|
| **PlannerNode** | TABLE_RELATION_OUTPUT, EVIDENCE, GENEGRATED_SEMANTIC_MODEL_PROMPT, PLAN_VALIDATION_ERROR | PLANNER_NODE_OUTPUT |
| **SqlGenerateNode** | TABLE_RELATION_OUTPUT, EVIDENCE, DB_DIALECT_TYPE, PLANNER_NODE_OUTPUT, PLAN_CURRENT_STEP, SQL_GENERATE_COUNT, SQL_REGENERATE_REASON | SQL_GENERATE_OUTPUT, SQL_GENERATE_COUNT, SQL_REGENERATE_REASON |
| **SqlExecuteNode** | SQL_GENERATE_OUTPUT, AGENT_ID, PLANNER_NODE_OUTPUT, PLAN_CURRENT_STEP | SQL_EXECUTE_NODE_OUTPUT, SQL_REGENERATE_REASON, SQL_RESULT_LIST_MEMORY, PLAN_CURRENT_STEP, SQL_GENERATE_COUNT |
| **SemanticConsistencyNode** | EVIDENCE, TABLE_RELATION_OUTPUT, DB_DIALECT_TYPE, SQL_GENERATE_OUTPUT | SEMANTIC_CONSISTENCY_NODE_OUTPUT, SQL_REGENERATE_REASON |

Sources: [nodes-dependency-analysis.md](docs/superpowers/nodes-dependency-analysis.md#L10-L27)

## 最佳实践与扩展指南

### 1. 自定义SQL生成策略
要扩展SQL生成能力，可以：
1. 修改`new-sql-generate.txt`提示词模板
2. 在`PromptHelper.java`中添加新的提示词构建方法
3. 在`Nl2SqlServiceImpl.java`中实现新的SQL生成逻辑

### 2. 添加新的数据库方言支持
系统通过`Accessor`接口和`DatabaseDialectEnum`枚举支持多数据库方言，扩展步骤：
1. 在`DatabaseDialectEnum`中添加新的方言类型
2. 实现对应的`Accessor`实现类
3. 在`AccessorFactory`中注册新的访问器

### 3. 性能监控与优化
建议监控以下指标：
1. **SQL生成成功率**：衡量LLM的SQL生成质量
2. **SQL执行成功率**：衡量生成SQL的语法正确性
3. **平均执行时间**：识别性能瓶颈
4. **重试次数分布**：评估错误恢复效果

## 下一步阅读

SQL分析阶段为后续分析提供了结构化数据，建议继续阅读：

1. **[Python分析阶段：代码生成、执行与分析](10-pythonfen-xi-jie-duan-dai-ma-sheng-cheng-zhi-xing-yu-fen-xi)** - 了解如何对SQL查询结果进行深度分析
2. **[报告生成阶段：报告合成与输出](11-bao-gao-sheng-cheng-jie-duan-bao-gao-he-cheng-yu-shu-chu)** - 了解如何将分析结果转化为业务报告
3. **[多模型调度与热切换](12-duo-mo-xing-diao-du-yu-re-qie-huan)** - 了解LLM模型的管理和切换机制
4. **[人类反馈机制](14-ren-lei-fan-kui-ji-zhi)** - 了解人工复核如何影响SQL生成流程

## 附录：关键代码文件索引

### 核心节点实现
- [PlannerNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PlannerNode.java) - 计划生成节点
- [SqlGenerateNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlGenerateNode.java) - SQL生成节点
- [SqlExecuteNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SqlExecuteNode.java) - SQL执行节点
- [SemanticConsistencyNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/SemanticConsistencyNode.java) - 语义一致性校验节点

### 调度与控制
- [SqlGenerateDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/SqlGenerateDispatcher.java) - SQL生成后调度
- [SQLExecutorDispatcher.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/dispatcher/SQLExecutorDispatcher.java) - SQL执行后调度
- [PlanExecutorNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/PlanExecutorNode.java) - 计划执行与验证

### 数据结构与工具
- [Plan.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/planner/Plan.java) - 计划数据结构
- [ExecutionStep.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/planner/ExecutionStep.java) - 执行步骤数据结构
- [SqlRetryDto.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/datasource/SqlRetryDto.java) - SQL重试数据结构
- [PlanProcessUtil.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/util/PlanProcessUtil.java) - 计划处理工具类

### 提示词模板
- [planner.txt](data-agent-management/src/main/resources/prompts/planner.txt) - 计划生成提示词
- [new-sql-generate.txt](data-agent-management/src/main/resources/prompts/new-sql-generate.txt) - SQL生成提示词
- [sql-error-fixer.txt](data-agent-management/src/main/resources/prompts/sql-error-fixer.txt) - SQL错误修复提示词
- [semantic-consistency.txt](data-agent-management/src/main/resources/prompts/semantic-consistency.txt) - 语义一致性校验提示词

### 服务层
- [Nl2SqlServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/nl2sql/Nl2SqlServiceImpl.java) - NL2SQL服务实现
- [DatabaseUtil.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/util/DatabaseUtil.java) - 数据库工具类
- [Accessor.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/connector/accessor/Accessor.java) - 数据库访问接口

### 配置与常量
- [Constant.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/constant/Constant.java) - 系统常量定义
- [DataAgentProperties.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/properties/DataAgentProperties.java) - 配置属性类