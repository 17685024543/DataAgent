本文档提供 DataAgent 项目的完整 Docker 部署方案，包括系统架构、快速部署、详细配置和故障排查指南。通过 Docker 容器化部署，您可以快速启动包含前后端服务、示例数据库的完整 DataAgent 环境。

## Docker 部署架构概览

DataAgent 采用多容器微服务架构，通过 Docker Compose 编排实现一键部署。系统包含五个核心服务：MySQL 内部数据库、MySQL 数据源、PostgreSQL 数据源、Spring Boot 后端和 Vue.js 前端。

```mermaid
graph TB
    subgraph "外部访问"
        User[用户浏览器]
        API[API客户端]
    end
    
    subgraph "Docker 网络 (data-agent-network)"
        Frontend[前端服务<br>Nginx + Vue.js<br>端口: 3000]
        Backend[后端服务<br>Spring Boot<br>端口: 8065]
        MySQL[MySQL 内部库<br>存储业务数据<br>端口: 3306]
        MySQLData[MySQL 数据源<br>存储分析数据<br>端口: 3306]
        PostgreSQL[PostgreSQL 数据源<br>存储分析数据<br>端口: 5432]
    end
    
    User --> Frontend
    API --> Backend
    Frontend -->|代理API请求| Backend
    Backend --> MySQL
    Backend --> MySQLData
    Backend --> PostgreSQL
```

**架构设计要点**：
- **网络隔离**：所有服务运行在独立的 Docker 网络中，确保服务间通信安全
- **依赖管理**：后端服务依赖数据库健康检查，确保启动顺序正确
- **数据分离**：内部数据库与数据源数据库分离，便于数据源扩展
- **反向代理**：前端通过 Nginx 代理后端 API 请求，简化客户端配置

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L17-L122), [nginx.conf](docker-file/config/nginx.conf#L1-L64)

## 环境要求

### 系统要求

| 组件 | 最低版本 | 推荐版本 | 说明 |
|------|----------|----------|------|
| **Docker** | 20.10+ | 24.0+ | 容器运行时引擎 |
| **Docker Compose** | 2.0+ | 2.20+ | 容器编排工具 |
| **操作系统** | Windows 10/macOS 10.15/Linux Kernel 4.0+ | - | 需要支持 WSL2 (Windows) |
| **内存** | 4GB 可用内存 | 8GB+ | 数据库服务需要较多内存 |
| **磁盘空间** | 10GB 可用空间 | 20GB+ | 包含镜像和数据存储 |

### 端口要求

确保以下端口未被占用：

| 服务 | 端口 | 用途 |
|------|------|------|
| **前端服务** | 3000 | Web 用户界面访问 |
| **后端服务** | 8065 | API 服务端口 |
| **MySQL 内部库** | 3306 | 业务数据存储 |
| **MySQL 数据源** | 3306 | 分析数据源（容器内部） |
| **PostgreSQL 数据源** | 5432 | 分析数据源（容器内部） |

> **注意**：MySQL 数据源和 PostgreSQL 数据源在容器内部运行，不暴露到宿主机，只有前端和后端服务暴露端口供外部访问。

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L17-L50), [docker-compose.yml](docker-file/docker-compose.yml#L51-L122)

## 快速部署

### 第一步：准备环境变量

在项目根目录创建 `.env` 文件，配置必要的环境变量：

```bash
# 创建环境变量文件
echo "AI_DASHSCOPE_API_KEY=your_api_key_here" > .env
```

**必需的环境变量**：
- `AI_DASHSCOPE_API_KEY`：阿里云 DashScope API 密钥，用于 AI 模型调用

**可选的环境变量**：
- `LANGFUSE_ENABLED`：启用 Langfuse 可观测性（默认：false）
- `LANGFUSE_HOST`：Langfuse 服务地址
- `LANGFUSE_PUBLIC_KEY`：Langfuse 公钥
- `LANGFUSE_SECRET_KEY`：Langfuse 私钥

### 第二步：启动 Docker 服务

进入 `docker-file` 目录并启动所有服务：

```bash
# 进入 Docker 配置目录
cd docker-file

# 构建并启动所有服务
docker-compose up -d --build
```

**启动过程说明**：
1. **构建阶段**：Docker 会构建前端和后端镜像，首次构建可能需要 5-10 分钟
2. **数据库初始化**：MySQL 和 PostgreSQL 数据源会自动执行 SQL 初始化脚本
3. **健康检查**：后端服务会等待所有数据库健康检查通过后才启动
4. **服务启动**：所有服务启动后，系统即可访问

### 第三步：验证部署状态

检查所有服务是否正常运行：

```bash
# 查看所有容器状态
docker-compose ps

# 查看后端服务日志
docker-compose logs backend

# 查看前端服务日志
docker-compose logs frontend
```

**预期输出**：
- 所有容器状态为 `Up`
- 后端服务日志显示 `Started Application in X seconds`
- 前端服务日志显示 `nginx: [notice] 1#1: start worker processes`

### 第四步：访问系统

打开浏览器访问：`http://localhost:3000`

**系统访问信息**：
- **默认端口**：3000
- **API 端口**：8065（通过前端代理访问）
- **数据库连接**：自动配置，无需手动连接

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L17-L122), [Dockerfile-backend](docker-file/Dockerfile-backend#L1-L68), [Dockerfile-frontend](docker-file/Dockerfile-frontend#L1-L41)

## 详细配置说明

### 后端服务配置

后端服务基于 Spring Boot 构建，支持通过环境变量进行配置：

```yaml
# 环境变量配置示例
environment:
  - DATA_AGENT_DATASOURCE_URL=jdbc:mysql://mysql:3306/nl2sql_db?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true
  - DATA_AGENT_DATASOURCE_USERNAME=root
  - DATA_AGENT_DATASOURCE_PASSWORD=root
  - DATA_AGENT_DATASOURCE_SQL_INIT=always
  - AI_DASHSCOPE_API_KEY=${AI_DASHSCOPE_API_KEY}
```

**关键配置参数**：

| 环境变量 | 默认值 | 说明 |
|----------|--------|------|
| `DATA_AGENT_DATASOURCE_URL` | `jdbc:mysql://mysql:3306/nl2sql_db` | 内部数据库连接 URL |
| `DATA_AGENT_DATASOURCE_USERNAME` | `root` | 数据库用户名 |
| `DATA_AGENT_DATASOURCE_PASSWORD` | `root` | 数据库密码 |
| `DATA_AGENT_DATASOURCE_SQL_INIT` | `always` | SQL 初始化模式（always/never） |
| `AI_DASHSCOPE_API_KEY` | - | 阿里云 DashScope API 密钥 |

**数据库初始化行为**：
- `always`：每次启动都会执行 SQL 初始化脚本（适合开发环境）
- `never`：仅首次启动时执行（适合生产环境）

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L22-L35), [application.yml](data-agent-management/src/main/resources/application.yml#L1-L82)

### 前端服务配置

前端服务基于 Nginx 和 Vue.js 构建，主要配置为反向代理设置：

```nginx
# 代理配置示例
location ~ ^/(api|nl2sql)/ {
    proxy_pass http://backend:8065;
    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header Connection "";
    
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 24h;
    proxy_connect_timeout 75s;
    gzip off;
}
```

**代理配置说明**：
- **路由规则**：所有以 `/api` 或 `/nl2sql` 开头的请求都会代理到后端服务
- **超时设置**：`proxy_read_timeout` 设置为 24 小时，支持长时间运行的 AI 分析任务
- **缓冲设置**：关闭代理缓冲，支持流式输出（SSE）

Sources: [nginx.conf](docker-file/config/nginx.conf#L1-L64), [Dockerfile-frontend](docker-file/Dockerfile-frontend#L1-L41)

### 数据库配置

#### MySQL 内部数据库

存储 DataAgent 业务数据的数据库，包括智能体配置、API 密钥、会话记录等：

```yaml
# MySQL 内部数据库配置
mysql:
  image: mysql:8.0
  container_name: data-agent-mysql-inner
  environment:
    MYSQL_ROOT_PASSWORD: root
    MYSQL_DATABASE: nl2sql_db
  healthcheck:
    test: ["CMD", "mysqladmin", "ping", "-h", "localhost", "-u", "root", "-p$$MYSQL_ROOT_PASSWORD"]
    interval: 30s
    timeout: 10s
    retries: 3
```

#### MySQL 数据源数据库

用于存储分析数据的示例数据库，包含商品、用户、订单等业务数据：

```sql
-- 示例数据表结构
CREATE TABLE users (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(50) NOT NULL,
    email VARCHAR(100) NOT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE products (
    id INT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    stock INT NOT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);
```

#### PostgreSQL 数据源数据库

用于存储中国人口统计数据的示例数据库，支持复杂的数据分析场景：

```sql
-- 示例数据表结构
CREATE TABLE population_total (
    id SERIAL PRIMARY KEY,
    year INTEGER NOT NULL,
    total_population BIGINT NOT NULL,
    natural_growth_rate DECIMAL(5,2),
    birth_rate DECIMAL(5,2),
    death_rate DECIMAL(5,2),
    UNIQUE(year)
);
```

Sources: [product_db.sql](docker-file/config/mysql/product_db.sql#L1-L152), [china_population_db.sql](docker-file/config/postgres/china_population_db.sql#L1-L295), [docker-compose.yml](docker-file/docker-compose.yml#L17-L122)

## 高级配置

### 自定义数据源

如果需要连接现有的数据库，可以修改 `docker-compose-datasource.yml` 文件：

```yaml
# 连接外部 MySQL 数据源
services:
  mysql-data:
    image: mysql:8.0
    container_name: data-agent-mysql-datasource
    restart: always
    ports:
      - "13306:3306"  # 暴露端口供外部访问
    environment:
      MYSQL_ROOT_PASSWORD: root
    volumes:
      - ./config/mysql:/docker-entrypoint-initdb.d
    command: --default-authentication-plugin=mysql_native_password
    healthcheck:
      test: ["CMD", "mysqladmin", "ping", "-h", "localhost", "-u", "root", "-p$$MYSQL_ROOT_PASSWORD"]
      interval: 30s
      timeout: 10s
      retries: 3
```

### 环境变量文件配置

创建 `.env` 文件进行集中管理：

```bash
# .env 文件示例
# AI 模型配置
AI_DASHSCOPE_API_KEY=your_api_key_here

# 数据库配置
MYSQL_ROOT_PASSWORD=root
POSTGRES_USER=postgres
POSTGRES_PASSWORD=postgres

# 可观测性配置
LANGFUSE_ENABLED=false
LANGFUSE_HOST=https://langfuse.example.com
LANGFUSE_PUBLIC_KEY=your_public_key
LANGFUSE_SECRET_KEY=your_secret_key
```

### 持久化数据卷

默认情况下，数据库数据不会持久化存储。如需持久化，取消注释 `docker-compose.yml` 中的数据卷配置：

```yaml
# 启用数据持久化
mysql:
  image: mysql:8.0
  container_name: data-agent-mysql-inner
  volumes:
    - nl2sql-mysql-inner-data:/var/lib/mysql
  # ... 其他配置

volumes:
  data-agent-mysql-inner-data:
```

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L17-L122), [docker-compose-datasource.yml](docker-file/docker-compose-datasource.yml#L1-L51)

## 健康检查与监控

### 服务健康检查

Docker Compose 配置了自动健康检查，确保服务依赖关系正确：

```yaml
# MySQL 健康检查
healthcheck:
  test: ["CMD", "mysqladmin", "ping", "-h", "localhost", "-u", "root", "-p$$MYSQL_ROOT_PASSWORD"]
  interval: 30s
  timeout: 10s
  retries: 3

# PostgreSQL 健康检查
healthcheck:
  test: ["CMD-SHELL", "pg_isready -U postgres"]
  interval: 30s
  timeout: 10s
  retries: 3
```

### 服务依赖管理

后端服务依赖数据库健康检查通过后才启动：

```yaml
# 后端服务依赖配置
backend:
  depends_on:
    mysql:
      condition: service_healthy
    mysql-data:
      condition: service_healthy
    postgres-data:
      condition: service_healthy
```

### 日志查看

查看服务日志进行故障排查：

```bash
# 查看所有服务日志
docker-compose logs

# 查看特定服务日志
docker-compose logs backend
docker-compose logs frontend
docker-compose logs mysql

# 实时查看日志
docker-compose logs -f backend
```

Sources: [docker-compose.yml](docker-file/docker-compose.yml#L17-L122)

## 常见问题排查

### 问题 1：服务启动失败

**症状**：容器状态为 `Exit` 或 `Restarting`

**排查步骤**：
1. 查看容器日志：`docker-compose logs <service_name>`
2. 检查端口占用：`netstat -ano | findstr :3000`
3. 检查 Docker 资源：`docker system df`

**解决方案**：
```bash
# 停止并清理所有容器
docker-compose down

# 清理 Docker 缓存
docker system prune -a

# 重新构建并启动
docker-compose up -d --build
```

### 问题 2：数据库连接失败

**症状**：后端服务启动失败，日志显示数据库连接错误

**排查步骤**：
1. 检查数据库容器状态：`docker-compose ps`
2. 查看数据库日志：`docker-compose logs mysql`
3. 验证数据库健康检查：`docker-compose ps | grep healthy`

**解决方案**：
```bash
# 等待数据库完全启动
docker-compose up -d mysql mysql-data postgres-data
sleep 30

# 重新启动后端服务
docker-compose up -d backend
```

### 问题 3：前端无法访问后端 API

**症状**：前端页面加载正常，但 API 请求失败

**排查步骤**：
1. 检查 Nginx 配置：`docker-compose exec frontend cat /etc/nginx/nginx.conf`
2. 查看后端服务状态：`docker-compose ps backend`
3. 测试后端 API 直接访问：`curl http://localhost:8065/actuator/health`

**解决方案**：
```bash
# 重启前端服务
docker-compose restart frontend

# 检查网络连接
docker network inspect data-agent-network
```

### 问题 4：AI 模型调用失败

**症状**：日志显示 API 密钥错误或模型调用超时

**排查步骤**：
1. 检查环境变量：`docker-compose exec backend env | grep AI_DASHSCOPE`
2. 验证 API 密钥：使用阿里云控制台测试密钥
3. 检查网络连接：`docker-compose exec backend curl -I https://dashscope.aliyuncs.com`

**解决方案**：
```bash
# 更新环境变量
echo "AI_DASHSCOPE_API_KEY=your_new_api_key" > .env

# 重启后端服务
docker-compose restart backend
```

## 生产环境部署建议

### 安全配置

1. **修改默认密码**：修改所有数据库的默认密码
2. **环境变量管理**：使用 Docker Secrets 或外部密钥管理系统
3. **网络隔离**：为生产环境创建独立的 Docker 网络
4. **端口暴露**：仅暴露必要的端口，使用防火墙限制访问

### 性能优化

1. **资源限制**：为容器设置 CPU 和内存限制
2. **数据持久化**：启用数据卷持久化，定期备份数据库
3. **日志管理**：配置日志轮转，避免磁盘空间耗尽
4. **镜像优化**：使用多阶段构建减小镜像体积

### 监控与告警

1. **健康检查**：配置外部监控工具定期检查服务状态
2. **日志收集**：集成 ELK 或类似日志收集系统
3. **性能监控**：使用 Prometheus + Grafana 监控系统性能
4. **告警配置**：设置关键指标的告警阈值

## 下一步

部署完成后，建议按照以下顺序学习：

1. **快速开始**：[快速开始](2-kuai-su-kai-shi) - 了解系统基本使用
2. **系统架构**：[系统架构总览](4-xi-tong-jia-gou-zong-lan) - 深入理解系统设计
3. **开发配置**：[开发配置参考手册](23-kai-fa-pei-zhi-can-kao-shou-ce) - 自定义配置选项
4. **数据库设计**：[数据库设计与初始化](24-shu-ju-ku-she-ji-yu-chu-shi-hua) - 了解数据库结构

## 总结

DataAgent 的 Docker 部署方案提供了开箱即用的完整环境，通过容器化技术简化了部署流程。系统采用微服务架构，支持灵活配置和扩展。通过本指南，您应该能够成功部署并运行 DataAgent 系统，开始探索智能数据分析的强大功能。

**关键要点**：
- **一键部署**：通过 `docker-compose up -d --build` 启动完整系统
- **自动配置**：数据库自动初始化，服务自动发现
- **健康监控**：内置健康检查机制，确保服务稳定性
- **灵活扩展**：支持自定义数据源和配置选项