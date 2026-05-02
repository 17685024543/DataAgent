逻辑外键配置是 DataAgent 知识体系中的一项关键功能，它允许用户为数据源中的表定义虚拟的外键关系，帮助 LLM 在生成 SQL 时正确理解表之间的关联关系。与数据库中物理存在的外键约束不同，逻辑外键仅作为语义层面的元数据存储，不会影响实际的数据库结构。

## 为什么需要逻辑外键

在真实业务场景中，数据库表之间的关联关系往往不会通过物理外键来定义，主要原因包括：性能优化考虑、遗留系统兼容性、跨库关联需求等。然而，LLM 在生成 SQL 时需要准确理解这些关联关系才能编写正确的 JOIN 语句。逻辑外键配置正是为解决这一问题而设计的。

**核心价值**：逻辑外键作为结构化知识注入到 Schema 信息中，在 SQL 生成阶段提供给 LLM，使其能够正确推断表之间的 JOIN 关系，避免生成错误的关联条件。

Sources: [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L150-L180)

## 数据模型

逻辑外键配置采用关系型存储模型，核心实体类为 `LogicalRelation`，对应数据库表 `logical_relation`。

| 字段名 | 类型 | 必填 | 说明 |
|--------|------|------|------|
| `id` | Integer | 自动生成 | 主键 ID |
| `datasourceId` | Integer | 是 | 关联的数据源 ID |
| `sourceTableName` | String | 是 | 主表名（如 `t_order`） |
| `sourceColumnName` | String | 是 | 主表关联字段名（如 `buyer_uid`） |
| `targetTableName` | String | 是 | 目标表名（如 `t_user`） |
| `targetColumnName` | String | 是 | 目标表关联字段名（如 `id`） |
| `relationType` | String | 否 | 关系类型：`1:1`、`1:N`、`N:1`，辅助 LLM 理解数据基数 |
| `description` | String | 否 | 业务描述，存入 Prompt 帮助 LLM 理解关联语义 |

**关系类型说明**：
- `1:1`：一对一关系，如用户与用户详情
- `1:N`：一对多关系，如用户与订单
- `N:1`：多对一关系，如订单与用户

Sources: [LogicalRelation.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/entity/LogicalRelation.java#L30-L96), [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L200-L220)

## API 接口

逻辑外键配置通过数据源相关的 REST API 进行管理，所有接口都以 `/api/datasource/{datasourceId}/logical-relations` 为基础路径。

### 接口列表

| 方法 | 路径 | 说明 |
|------|------|------|
| `GET` | `/{id}/logical-relations` | 获取指定数据源的所有逻辑外键 |
| `POST` | `/{id}/logical-relations` | 添加单个逻辑外键 |
| `PUT` | `/{id}/logical-relations/{relationId}` | 更新指定逻辑外键 |
| `DELETE` | `/{id}/logical-relations/{relationId}` | 删除指定逻辑外键 |
| `PUT` | `/{id}/logical-relations` | 批量保存逻辑外键（替换模式） |

### 请求参数

**添加逻辑外键** (`POST`):

```json
{
  "sourceTableName": "t_order",
  "sourceColumnName": "buyer_uid",
  "targetTableName": "t_user",
  "targetColumnName": "id",
  "relationType": "N:1",
  "description": "订单表通过buyer_uid关联用户表id"
}
```

**更新逻辑外键** (`PUT`):

更新接口支持部分更新，只需传递需要修改的字段，未传递的字段保持原值。

**批量保存** (`PUT`):

批量保存接口采用"替换模式"：传入的列表将替换该数据源下的所有逻辑外键。系统会自动处理去重和差异对比，只执行必要的增删改操作。

Sources: [DatasourceController.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/controller/DatasourceController.java#L180-L302), [CreateLogicalRelationDTO.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/dto/schema/CreateLogicalRelationDTO.java#L30-L63)

## 工作流集成

逻辑外键配置在 DataAgent 的工作流中通过 `TableRelationNode` 节点发挥作用。该节点负责表关系推理，是 Schema 阶段的核心组件之一。

### 执行流程

```mermaid
graph TD
    A[用户查询] --> B[意图识别]
    B --> C[证据召回]
    C --> D[Schema 召回]
    D --> E[表关系推理]
    E --> F[逻辑外键过滤]
    F --> G[构建初始 Schema]
    G --> H[Schema 选择]
    H --> I[SQL 生成]
    
    subgraph "TableRelationNode 处理逻辑"
        E --> F
        F --> G
    end
```

### 过滤机制

`TableRelationNode` 在处理逻辑外键时采用了智能过滤策略：

1. **获取当前激活的数据源**：根据 Agent ID 查询关联的激活数据源
2. **提取召回的表名**：从向量召回的表文档中提取所有表名
3. **查询逻辑外键**：获取该数据源下配置的所有逻辑外键
4. **相关性过滤**：只保留与召回表相关的外键（源表或目标表在召回列表中）
5. **格式转换**：将过滤后的外键转换为 `sourceTable.sourceColumn=targetTable.targetColumn` 格式

**过滤示例**：

假设用户查询"查询订单详情和用户信息"，系统召回了 `t_order` 和 `t_user` 两张表，配置了以下逻辑外键：

| 源表 | 源字段 | 目标表 | 目标字段 | 是否保留 |
|------|--------|--------|----------|----------|
| t_order | buyer_uid | t_user | id | ✓ 保留 |
| t_order | product_id | t_product | id | ✗ 过滤 |
| t_user | dept_id | t_dept | id | ✓ 保留 |

过滤后的外键信息将被合并到 SchemaDTO 的 `foreignKeys` 字段中，随后在 `buildMixMacSqlDbPrompt` 方法中作为 `【Foreign keys】` 部分注入到 SQL 生成的 Prompt 中。

Sources: [TableRelationNode.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/workflow/node/TableRelationNode.java#L200-L254), [PromptHelper.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/prompt/PromptHelper.java#L40-L55)

## 配置最佳实践

### 1. 优先配置高频关联

对于业务中频繁使用的表关联关系，应优先配置逻辑外键。例如：

- 订单表与用户表的关联（最常见）
- 商品表与分类表的关联
- 支付表与订单表的关联

### 2. 填写清晰的业务描述

`description` 字段的内容会被直接注入到 LLM 的 Prompt 中，因此描述的质量直接影响 SQL 生成的准确性。

**推荐写法**：
```
"订单表通过buyer_uid字段关联用户表id字段，获取下单用户信息"
```

**避免写法**：
```
"外键关系"
```

### 3. 合理使用关系类型

虽然 `relationType` 字段是可选的，但在某些场景下填写可以帮助 LLM 生成更优化的 SQL：

- 使用 `1:N` 提示 LLM 在聚合查询时注意去重
- 使用 `N:1` 提示 LLM 可以安全地使用 LEFT JOIN

### 4. 避免冗余配置

如果数据库中已经存在物理外键，系统会自动从数据库元数据中提取，无需重复配置逻辑外键。逻辑外键主要用于补充物理外键缺失的场景。

### 5. 跨库关联场景

对于分布式数据库或数据仓库场景，逻辑外键可以跨越不同的物理数据库定义关联关系，这是物理外键无法实现的。

## 前端配置入口

逻辑外键配置通过前端的"数据源配置"页面进行管理。用户可以在智能体详情页面进入数据源配置，选择目标数据源后进行逻辑外键的增删改查操作。

**前端服务层**提供了以下功能：
- 获取指定数据源的逻辑外键列表
- 添加、更新、删除单个逻辑外键
- 批量保存逻辑外键（支持前端批量编辑后一次性提交）
- 获取数据源表的字段列表（用于字段选择下拉框）

Sources: [logicalRelation.ts](data-agent-frontend/src/services/logicalRelation.ts#L30-L128)

## 技术实现细节

### 存储层

- **实体类**：`LogicalRelation.java` 使用 Lombok 注解简化代码
- **Mapper**：`LogicalRelationMapper.java` 使用 MyBatis 注解方式定义 SQL，支持逻辑删除
- **数据库表**：`logical_relation` 表包含索引优化，支持按数据源和表名快速查询

### 服务层

- **重复检查**：添加时自动检查是否已存在相同的外键关系
- **批量保存**：支持差异对比，只执行必要的数据库操作
- **事务管理**：批量操作使用 `@Transactional` 注解保证数据一致性
- **逻辑删除**：所有删除操作采用逻辑删除，保留历史数据

### 安全性

- **归属验证**：更新和删除操作会验证外键是否属于指定的数据源
- **输入校验**：使用 Jakarta Validation 注解验证必填字段
- **异常处理**：统一的异常处理机制，提供清晰的错误信息

Sources: [LogicalRelationMapper.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/mapper/LogicalRelationMapper.java#L30-L103), [DatasourceServiceImpl.java](data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/service/datasource/impl/DatasourceServiceImpl.java#L270-L350)

## 相关页面

- [Schema 阶段：表结构召回与关系推理](8-schemajie-duan-biao-jie-gou-zhao-hui-yu-guan-xi-tui-li) - 了解逻辑外键在 Schema 阶段的具体应用
- [SQL 分析阶段：计划生成、SQL 生成与执行](9-sqlfen-xi-jie-duan-ji-hua-sheng-cheng-sqlsheng-cheng-yu-zhi-xing) - 了解外键信息如何影响 SQL 生成
- [知识配置最佳实践](17-zhi-shi-pei-zhi-zui-jia-shi-jian) - 了解更多知识配置的最佳实践
- [语义模型配置](17-zhi-shi-pei-zhi-zui-jia-shi-jian#语义模型配置) - 配置字段级别的语义映射