DataAgent 采用**双数据库架构**设计：**业务管理数据库（MetaDB）** 存储系统配置和元数据，**数据源数据库（BizDB）** 作为智能体分析的目标数据源。本文档将详细说明数据库的表结构设计、初始化流程和配置方法。

## 双数据库架构概览

DataAgent 的数据库设计遵循关注点分离原则，将系统管理数据与业务分析数据分开存储。

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 40, "rankSpacing": 50}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TB
    subgraph MetaDB[业务管理数据库 MetaDB]
        Agent[(agent)]
        AgentKnowledge[(agent_knowledge)]
        BusinessKnowledge[(business_knowledge)]
        SemanticModel[(semantic_model)]
        Datasource[(datasource)]
        AgentDatasource[(agent_datasource)]
        LogicalRelation[(logical_relation)]
        ChatSession[(chat_session)]
        ChatMessage[(chat_message)]
        ModelConfig[(model_config)]
        UserPromptConfig[(user_prompt_config)]
        AgentPresetQuestion[(agent_preset_question)]
        AgentDatasourceTables[(agent_datasource_tables)]
    end
    
    subgraph BizDB[数据源数据库 BizDB]
        MySQL[(MySQL 数据源)]
        PostgreSQL[(PostgreSQL 数据源)]
    end
    
    subgraph Application[DataAgent 应用]
        Service[后端服务]
    end
    
    Service -->|读写配置| MetaDB
    Service -->|执行查询| BizDB
    Agent -->|关联| Datasource
    Datasource -->|连接信息| BizDB
```

**核心设计理念**：
- **MetaDB**：存储智能体配置、知识库、会话记录等系统元数据，默认使用 MySQL，测试环境可切换为 H2
- **BizDB**：存储用户实际需要分析的业务数据，支持 MySQL、PostgreSQL、Oracle、SQL Server 等多种数据源

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L1-L271), [application.yml](data-agent-management/src/main/resources/application.yml#L10-L17)

## 业务管理数据库表结构设计

业务管理数据库包含 14 张核心表，围绕**智能体生命周期**和**数据分析流程**进行组织。

### 核心实体表关系

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 45}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
erDiagram
    agent ||--o{ agent_knowledge : "拥有知识"
    agent ||--o{ business_knowledge : "业务术语"
    agent ||--o{ semantic_model : "语义映射"
    agent ||--o{ agent_datasource : "关联数据源"
    agent ||--o{ agent_preset_question : "预设问题"
    agent ||--o{ chat_session : "会话"
    agent ||--o{ user_prompt_config : "Prompt配置"
    
    datasource ||--o{ agent_datasource : "被关联"
    datasource ||--o{ semantic_model : "语义映射"
    datasource ||--o{ logical_relation : "逻辑外键"
    
    agent_datasource ||--o{ agent_datasource_tables : "选中表"
    
    chat_session ||--o{ chat_message : "消息"
    
    agent {
        int id PK
        varchar name
        text description
        varchar status
        varchar api_key
        text prompt
        varchar category
        bigint admin_id
    }
    
    datasource {
        int id PK
        varchar name
        varchar type
        varchar host
        int port
        varchar database_name
        varchar username
        varchar password
        varchar status
    }
    
    agent_datasource {
        int id PK
        int agent_id FK
        int datasource_id FK
        tinyint is_active
    }
```

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L4-L118), [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L139-L154)

### 表结构详细说明

下表列出业务管理数据库中所有表的用途和关键字段：

| 表名 | 用途 | 关键字段 | 外键关系 |
|------|------|----------|----------|
| **agent** | 智能体配置表 | `name`, `status`, `api_key`, `prompt` | 主表 |
| **business_knowledge** | 业务知识表 | `business_term`, `synonyms`, `is_recall` | `agent_id → agent.id` |
| **semantic_model** | 语义模型映射表 | `table_name`, `column_name`, `business_name` | `agent_id → agent.id` |
| **agent_knowledge** | 智能体知识源表 | `title`, `type`, `content`, `embedding_status` | `agent_id → agent.id` |
| **datasource** | 数据源配置表 | `type`, `host`, `port`, `connection_url` | 主表 |
| **agent_datasource** | 智能体-数据源关联表 | `agent_id`, `datasource_id`, `is_active` | 双向外键 |
| **agent_datasource_tables** | 智能体选中的数据表 | `agent_datasource_id`, `table_name` | `agent_datasource_id → agent_datasource.id` |
| **logical_relation** | 逻辑外键配置表 | `source_table_name`, `target_table_name` | `datasource_id → datasource.id` |
| **chat_session** | 聊天会话表 | `id(UUID)`, `title`, `status`, `is_pinned` | `agent_id → agent.id` |
| **chat_message** | 聊天消息表 | `role`, `content`, `message_type`, `metadata` | `session_id → chat_session.id` |
| **agent_preset_question** | 预设问题表 | `question`, `sort_order`, `is_active` | `agent_id → agent.id` |
| **user_prompt_config** | Prompt 配置表 | `prompt_type`, `system_prompt`, `priority` | `agent_id → agent.id`(可空) |
| **model_config** | 模型配置表 | `provider`, `base_url`, `api_key`, `model_name` | 独立表 |

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L1-L271)

### 关键表设计详解

**1. 智能体表（agent）**

智能体是系统的核心实体，每个智能体对应一个数据分析场景。

```sql
CREATE TABLE IF NOT EXISTS agent (
    id INT NOT NULL AUTO_INCREMENT,
    name VARCHAR(255) NOT NULL COMMENT '智能体名称',
    description TEXT COMMENT '智能体描述',
    status VARCHAR(50) DEFAULT 'draft' COMMENT '状态：draft-待发布，published-已发布，offline-已下线',
    api_key VARCHAR(255) DEFAULT NULL COMMENT '访问 API Key，格式 sk-xxx',
    api_key_enabled TINYINT DEFAULT 0 COMMENT 'API Key 是否启用：0-禁用，1-启用',
    prompt TEXT COMMENT '自定义Prompt配置',
    category VARCHAR(100) COMMENT '分类',
    admin_id BIGINT COMMENT '管理员ID',
    tags TEXT COMMENT '标签，逗号分隔',
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT = '智能体表';
```

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L4-L23)

**2. 数据源表（datasource）**

数据源配置表存储外部数据库连接信息，支持 MySQL、PostgreSQL 等多种类型。

```sql
CREATE TABLE IF NOT EXISTS datasource (
    id INT NOT NULL AUTO_INCREMENT,
    name VARCHAR(255) NOT NULL COMMENT '数据源名称',
    type VARCHAR(50) NOT NULL COMMENT '数据源类型：mysql, postgresql',
    host VARCHAR(255) NOT NULL COMMENT '主机地址',
    port INT NOT NULL COMMENT '端口号',
    database_name VARCHAR(255) NOT NULL COMMENT '数据库名称',
    username VARCHAR(255) NOT NULL COMMENT '用户名',
    password VARCHAR(255) NOT NULL COMMENT '密码（加密存储）',
    connection_url VARCHAR(1000) COMMENT '完整连接URL',
    status VARCHAR(50) DEFAULT 'inactive' COMMENT '状态：active-启用，inactive-禁用',
    test_status VARCHAR(50) DEFAULT 'unknown' COMMENT '连接测试状态：success-成功，failed-失败，unknown-未知',
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT = '数据源表';
```

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L97-L118)

**3. 语义模型表（semantic_model）**

语义模型将数据库物理字段映射为业务含义，帮助 LLM 理解数据语义。

```sql
CREATE TABLE IF NOT EXISTS `semantic_model` (
    `id` int(11) NOT NULL AUTO_INCREMENT,
    `agent_id` int(11) NOT NULL COMMENT '关联的智能体ID',
    `datasource_id` int(11) NOT NULL COMMENT '关联的数据源ID',
    `table_name` varchar(255) NOT NULL COMMENT '关联的表名',
    `column_name` varchar(255) NOT NULL DEFAULT '' COMMENT '数据库中的物理字段名',
    `business_name` varchar(255) NOT NULL DEFAULT '' COMMENT '业务名/别名',
    `synonyms` text COMMENT '业务名的同义词',
    `business_description` text COMMENT '业务描述 (用于向LLM解释字段的业务含义)',
    `data_type` varchar(255) NOT NULL DEFAULT '' COMMENT '物理数据类型',
    PRIMARY KEY (`id`),
    CONSTRAINT `fk_semantic_model_agent` FOREIGN KEY (`agent_id`) REFERENCES `agent` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB COMMENT='语义模型表';
```

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L48-L67)

**4. 逻辑外键配置表（logical_relation）**

逻辑外键用于定义表之间的业务关联关系，辅助 LLM 生成正确的 JOIN 语句。

```sql
CREATE TABLE IF NOT EXISTS logical_relation (
    id INT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    datasource_id INT NOT NULL COMMENT '关联的数据源ID',
    source_table_name VARCHAR(100) NOT NULL COMMENT '主表名',
    source_column_name VARCHAR(100) NOT NULL COMMENT '主表字段名',
    target_table_name VARCHAR(100) NOT NULL COMMENT '关联表名',
    target_column_name VARCHAR(100) NOT NULL COMMENT '关联表字段名',
    relation_type VARCHAR(20) DEFAULT NULL COMMENT '关系类型: 1:1, 1:N, N:1',
    description VARCHAR(500) DEFAULT NULL COMMENT '业务描述',
    PRIMARY KEY (id),
    FOREIGN KEY (datasource_id) REFERENCES datasource(id) ON DELETE CASCADE
) ENGINE = InnoDB COMMENT = '逻辑外键配置表';
```

Sources: [schema.sql](data-agent-management/src/main/resources/sql/schema.sql#L121-L137)

## 数据源数据库示例

系统提供两个示例数据源数据库，用于快速体验和开发测试。

### MySQL 示例数据库（product_db）

电商场景示例数据库，包含用户、商品、订单等核心业务表。

| 表名 | 用途 | 核心字段 |
|------|------|----------|
| `users` | 用户表 | `id`, `username`, `email` |
| `products` | 商品表 | `id`, `name`, `price`, `stock` |
| `orders` | 订单表 | `id`, `user_id`, `total_amount`, `status` |
| `order_items` | 订单明细表 | `order_id`, `product_id`, `quantity`, `unit_price` |
| `categories` | 商品分类表 | `id`, `name` |
| `product_categories` | 商品-分类关联表 | `product_id`, `category_id` |

**表关系图**：
```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 35, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
erDiagram
    users ||--o{ orders : "下单"
    orders ||--o{ order_items : "包含"
    products ||--o{ order_items : "被购买"
    products ||--o{ product_categories : "属于"
    categories ||--o{ product_categories : "包含"
    
    users {
        int id PK
        varchar username
        varchar email
    }
    
    products {
        int id PK
        varchar name
        decimal price
        int stock
    }
    
    orders {
        int id PK
        int user_id FK
        decimal total_amount
        varchar status
    }
```

Sources: [product_db.sql](docker-file/config/mysql/product_db.sql#L17-L72)

### PostgreSQL 示例数据库（china_population_db）

中国人口统计数据示例数据库，包含人口总量、性别比例、年龄结构等维度。

| 表名 | 用途 | 核心字段 |
|------|------|----------|
| `population_total` | 人口总数统计表 | `year`, `total_population`, `birth_rate` |
| `gender_ratio` | 性别比例统计表 | `year`, `male_population`, `female_population` |
| `age_structure` | 年龄结构统计表 | `year`, `age_group`, `population`, `percentage` |
| `urban_rural_distribution` | 城乡分布统计表 | `year`, `urban_population`, `rural_population` |
| `province_population` | 省份人口统计表 | `year`, `province_name`, `province_code` |

**数据库特性**：
- 使用 PostgreSQL 的 `SERIAL` 主键自增
- 配置了自动更新 `updated_at` 的触发器
- 创建了 `population_overview` 和 `population_structure_analysis` 视图
- 包含 2010-2022 年真实人口数据

Sources: [china_population_db.sql](docker-file/config/postgres/china_population_db.sql#L17-L85)

## 数据库初始化方式

DataAgent 支持三种数据库初始化方式，适用于不同的部署场景。

### 方式一：Spring Boot 自动初始化（推荐开发环境）

Spring Boot 内置的 SQL 初始化机制，通过配置 `spring.sql.init` 实现自动建表和数据填充。

**配置参数**：

| 配置项 | 说明 | 默认值 | 备注 |
|--------|------|--------|------|
| `spring.sql.init.mode` | 初始化模式 | `never` | `always` 每次启动执行，`never` 不执行 |
| `spring.sql.init.schema-locations` | 表结构脚本路径 | `classpath:sql/schema.sql` | 支持多文件 |
| `spring.sql.init.data-locations` | 数据脚本路径 | `classpath:sql/data.sql` | 支持多文件 |
| `spring.sql.init.continue-on-error` | 是否继续执行错误 | `true` | 建议保持 `true` |
| `spring.sql.init.separator` | SQL 分隔符 | `;` | 默认分号 |
| `spring.sql.init.encoding` | 文件编码 | `utf-8` | 建议保持 UTF-8 |

**SQL 脚本文件清单**：

| 文件路径 | 用途 | 使用场景 |
|----------|------|----------|
| `sql/schema.sql` | 业务管理表结构 | 生产环境 MySQL |
| `sql/data.sql` | 示例数据 | 生产环境 MySQL |
| `sql/product_schema.sql` | 示例数据源表结构 | 生产环境 MySQL |
| `sql/product_data.sql` | 示例数据源数据 | 生产环境 MySQL |
| `sql/h2/schema-h2.sql` | H2 兼容表结构 | 测试环境 H2 |
| `sql/h2/data-h2.sql` | H2 兼容示例数据 | 测试环境 H2 |
| `sql/h2/product_schema-h2.sql` | H2 兼容示例数据源表 | 测试环境 H2 |
| `sql/h2/product_data-h2.sql` | H2 兼容示例数据源数据 | 测试环境 H2 |

**application.yml 配置示例**：

```yaml
spring:
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/saa_data_agent?useUnicode=true&characterEncoding=utf-8&zeroDateTimeBehavior=convertToNull&transformedBitIsBoolean=true&allowMultiQueries=true&allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai
    username: root
    password: root
    driver-class-name: com.mysql.cj.jdbc.Driver
    type: com.alibaba.druid.pool.DruidDataSource
  sql:
    init:
      mode: always
      schema-locations: classpath:sql/schema.sql
      data-locations: classpath:sql/data.sql
      continue-on-error: true
      separator: ;
      encoding: utf-8
```

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L18-L25), [DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md#L395-L403)

### 方式二：Docker 自动初始化（推荐生产环境）

通过 Docker Compose 部署时，数据库容器会在首次启动时自动执行挂载目录中的初始化脚本。

**Docker 初始化流程**：

```mermaid
%%{init: {"theme": "base", "flowchart": {"curve": "basis", "nodeSpacing": 30, "rankSpacing": 40}, "themeVariables": {"lineColor": "#475569", "primaryTextColor": "#1F2937"}}}%%
flowchart TD
    Start([Docker 启动]) --> MySQL[MySQL 容器]
    Start --> Postgres[PostgreSQL 容器]
    
    MySQL --> Mount1[挂载 /docker-entrypoint-initdb.d]
    Postgres --> Mount2[挂载 /docker-entrypoint-initdb.d]
    
    Mount1 --> Exec1[执行 product_db.sql]
    Mount2 --> Exec2[执行 china_population_db.sql]
    
    Exec1 --> Ready1[(MySQL 数据源就绪)]
    Exec2 --> Ready2[(PostgreSQL 数据源就绪)]
    
    Ready1 --> Backend[后端服务启动]
    Ready2 --> Backend
    
    Backend --> Init[执行 Spring SQL Init]
    Init --> App[应用就绪]
    
    classDef container fill:#E0F2FE,stroke:#0284C7,stroke-width:1px,color:#1F2937;
    classDef script fill:#FEF3C7,stroke:#D97706,stroke-width:1px,color:#1F2937;
    classDef ready fill:#ECFDF3,stroke:#16A34A,stroke-width:1px,color:#1F2937;
    
    class MySQL,Postgres container
    class Exec1,Exec2 script
    class Ready1,Ready2,App ready
```

**docker-compose.yml 关键配置**：

```yaml
services:
  # MySQL 模拟数据源
  mysql-data:
    image: mysql:8.0
    container_name: data-agent-mysql-datasource
    environment:
      MYSQL_ROOT_PASSWORD: root
    volumes:
      - ./config/mysql:/docker-entrypoint-initdb.d
    command: --default-authentication-plugin=mysql_native_password

  # PostgreSQL 模拟数据源
  postgres-data:
    image: postgres:15
    container_name: data-agent-postgres-datasource
    environment:
      POSTGRES_USER: postgres
      POSTGRES_PASSWORD: postgres
    volumes:
      - ./config/postgres:/docker-entrypoint-initdb.d

  # 后端服务
  backend:
    build:
      context: ..
      dockerfile: ./docker-file/Dockerfile-backend
    environment:
      - DATA_AGENT_DATASOURCE_URL=jdbc:mysql://mysql:3306/nl2sql_db?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true
      - DATA_AGENT_DATASOURCE_USERNAME=root
      - DATA_AGENT_DATASOURCE_PASSWORD=root
      - DATA_AGENT_DATASOURCE_SQL_INIT=always
    depends_on:
      mysql:
        condition: service_healthy
      mysql-data:
        condition: service_healthy
      postgres-data:
        condition: service_healthy
```

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L79-L113), [docker-compose.yml](docker-file/docker-compose.yml#L34-L59)

### 方式三：手动初始化

适用于需要精确控制初始化过程的场景，通过命令行手动导入 SQL 脚本。

**MySQL 手动初始化命令**：

```bash
# 1. 创建数据库
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS saa_data_agent CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;"

# 2. 导入表结构
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/schema.sql

# 3. 导入示例数据（可选）
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/data.sql

# 4. 导入示例数据源（可选，用于快速体验）
mysql -u root -p < data-agent-management/src/main/resources/sql/product_schema.sql
mysql -u root -p < data-agent-management/src/main/resources/sql/product_data.sql
```

**PostgreSQL 手动初始化命令**：

```bash
# 创建并初始化中国人口数据库
psql -U postgres -f docker-file/config/postgres/china_population_db.sql
```

Sources: [QUICK_START.md](docs/QUICK_START.md#L15-L33)

## 多环境配置

DataAgent 支持开发、测试、生产三种环境的数据库配置切换。

### 环境配置对比

| 环境 | 数据库类型 | 初始化方式 | 配置文件 | 说明 |
|------|------------|------------|----------|------|
| **开发环境** | MySQL | Spring Boot 自动初始化 | `application.yml` | `mode: always` |
| **测试环境** | H2 内存数据库 | Spring Boot 自动初始化 | `application-h2.yml` | `mode: always`，零配置启动 |
| **生产环境** | MySQL | Docker 自动初始化或手动 | 环境变量覆盖 | `mode: never` |

### H2 测试环境配置

H2 内存数据库适用于单元测试和快速开发，无需外部数据库依赖。

**application-h2.yml 关键配置**：

```yaml
spring:
  datasource:
    url: jdbc:h2:mem:nl2sql_database;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=true;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE
    username: root
    password: root
    driver-class-name: org.h2.Driver
    type: com.alibaba.druid.pool.DruidDataSource
  sql:
    init:
      mode: always
      schema-locations:
        - classpath:sql/h2/schema-h2.sql
        - classpath:sql/h2/product_schema-h2.sql
      data-locations:
        - classpath:sql/h2/data-h2.sql
        - classpath:sql/h2/product_data-h2.sql
  h2:
    console:
      enabled: true
      path: /h2-console
```

**H2 配置要点**：
- `MODE=MySQL`：启用 MySQL 兼容模式，支持 MySQL 特有语法
- `DB_CLOSE_DELAY=-1`：防止数据库在空闲时自动关闭
- `DATABASE_TO_LOWER=true`：表名和字段名转为小写，提高兼容性
- H2 控制台可通过 `http://localhost:8065/h2-console` 访问

Sources: [application-h2.yml](data-agent-management/src/main/resources/application-h2.yml#L1-L24)

### 环境变量覆盖

生产环境建议通过环境变量覆盖默认配置，避免敏感信息硬编码。

| 环境变量 | 说明 | 默认值 |
|----------|------|--------|
| `DATA_AGENT_DATASOURCE_URL` | 业务数据库连接 URL | `jdbc:mysql://127.0.0.1:3306/saa_data_agent?...` |
| `DATA_AGENT_DATASOURCE_USERNAME` | 数据库用户名 | `root` |
| `DATA_AGENT_DATASOURCE_PASSWORD` | 数据库密码 | `root` |
| `DATA_AGENT_DATASOURCE_SQL_INIT` | SQL 初始化模式 | `never` |

Sources: [application.yml](data-agent-management/src/main/resources/application.yml#L12-L20)

## 生产环境初始化建议

### 1. 关闭自动初始化

生产环境应将 `spring.sql.init.mode` 设置为 `never`，避免每次启动时重复执行初始化脚本：

```yaml
spring:
  sql:
    init:
      mode: never
```

### 2. 仅导入表结构

生产环境只需导入 `schema.sql`，不需要导入 `data.sql` 中的示例数据：

```bash
mysql -u root -p saa_data_agent < data-agent-management/src/main/resources/sql/schema.sql
```

### 3. 数据库字符集配置

建议使用 `utf8mb4` 字符集以支持完整的 Unicode 字符（包括 emoji）：

```sql
CREATE DATABASE saa_data_agent 
CHARACTER SET utf8mb4 
COLLATE utf8mb4_bin;
```

### 4. 索引优化

表结构中已包含必要的索引定义，生产环境可根据实际查询模式补充索引：

```sql
-- 示例：为高频查询字段添加索引
CREATE INDEX idx_agent_name_status ON agent(name, status);
CREATE INDEX idx_chat_session_user_agent ON chat_session(user_id, agent_id);
```

## 数据库依赖配置

DataAgent 支持多种数据库驱动，通过 Maven 依赖管理。

**支持的数据库驱动**：

| 数据库 | 驱动依赖 | 用途 |
|--------|----------|------|
| MySQL | `com.mysql:mysql-connector-j` | 业务管理数据库默认 |
| PostgreSQL | `org.postgresql:postgresql` | 数据源支持 |
| H2 | `com.h2database:h2` | 测试环境 |
| Oracle | `com.oracle.database.jdbc:ojdbc8` | 数据源扩展 |
| SQL Server | `com.microsoft.sqlserver:mssql-jdbc` | 数据源扩展 |
| Hive | `org.apache.hive:hive-jdbc` | 数据源扩展 |

**连接池配置**：

系统使用阿里巴巴 Druid 连接池，提供高性能的数据库连接管理：

```xml
<dependency>
    <groupId>com.alibaba</groupId>
    <artifactId>druid</artifactId>
    <version>1.2.22</version>
</dependency>
```

**ORM 框架配置**：

系统使用 MyBatis 作为 ORM 框架，配置如下：

```yaml
mybatis:
  configuration:
    map-underscore-to-camel-case: true  # 开启驼峰命名映射
    log-impl: org.apache.ibatis.logging.slf4j.Slf4jImpl  # 日志实现
```

Sources: [pom.xml](pom.xml#L54-L55), [data-agent-management/pom.xml](data-agent-management/pom.xml#L79-L108), [application.yml](data-agent-management/src/main/resources/application.yml#L68-L72)

## 下一步

数据库配置完成后，您可以：

1. **配置 AI 模型**：参考 [开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) 配置 LLM 和 Embedding 模型
2. **创建智能体**：通过前端界面创建智能体并关联数据源
3. **配置语义模型**：为数据库字段添加业务语义描述，提升 LLM 理解能力
4. **配置逻辑外键**：参考 [逻辑外键配置](18-luo-ji-wai-jian-pei-zhi) 定义表之间的业务关联关系
5. **Docker 部署**：参考 [Docker 部署指南](25-docker-bu-shu-zhi-nan) 进行容器化部署