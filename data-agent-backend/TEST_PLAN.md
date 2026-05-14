# DataAgent langchain-backend-rewrite 测试计划

## 模型配置

| 项目 | 值 |
|------|-----|
| Chat Model | mimo-v2.5pro |
| Chat Base URL | https://token-plan-cn.xiaomimimo.com/v1 |
| Embedding Model | text-embedding-v4 |
| Embedding Base URL | https://dashscope.aliyuncs.com/compatible-mode/v1 |
| MySQL | localhost:3306 / root / Qinchao@001010 |
| Agent ID | 5 |
| Datasource ID | 3 (scaimis 科研管理数据库) |

### scaimis 数据库概况

| 表名 | 说明 | 数据量 |
|------|------|--------|
| tb_teacher | 教师信息（工号zgh、姓名xm、性别xb、部门bm） | ~195 |
| tb_undergraduate | 本科生信息 | ~2102 |
| tb_postgraduate | 研究生信息 | ~1810 |
| tb_paper | 论文（题目lwtm、作者zz、发表日期fbrq） | ~450 |
| tb_patent | 专利 | ~104 |
| tb_competition | 竞赛（类型、级别、奖项、作品名） | ~396 |
| tb_course | 课程 | ~276 |
| sys_user | 系统用户 | ~4119 |
| sys_dept | 部门 | - |
| tb_thesis | 学位论文 | - |
| tb_project_declare | 项目申报 | - |
| tb_teach_award | 教学获奖 | - |
| tb_journalpaper | 期刊论文 | - |
| tb_conferencepaper | 会议论文 | - |
| tb_monograph | 专著 | - |
| tb_textbook | 教材 | - |

> 注意：scaimis 库字段使用拼音缩写（如 xm=姓名, xb=性别, bm=部门），NL2SQL 需要理解这种映射。

---

## 0. 环境准备

### 0.1 Conda 环境

```bash
cd data-agent-backend/python

# 创建 conda 环境
conda create -n dataagent python=3.11 -y
conda activate dataagent

# 安装依赖
pip install -e .
```

### 0.2 数据库准备

数据库 `scaimis` 已存在于本地 MySQL，包含完整的科研管理数据。

### 0.3 测试配置数据

数据已由用户自行准备完成：
- Agent ID=5，状态为 published
- Datasource ID=3，指向本地 MySQL scaimis 库
- model_config 已配置正确的 Chat 和 Embedding 模型

### 0.4 Python 配置

确认 `data-agent-backend/python/config/settings.yaml` 中数据库连接正确：

```yaml
database:
  url: "mysql+pymysql://root:Qinchao@001010@127.0.0.1:3306/saa_data_agent?charset=utf8mb4"
```

---

## 阶段 1：Python 独立验证

### 1.1 启动 Python 服务

```bash
conda activate dataagent
cd data-agent-backend/python
uvicorn api.main:app --host 0.0.0.0 --port 8000 --reload
```

**验证点**：
- [ ] 服务启动无报错
- [ ] model_registry 加载了 chat 和 embedding 模型
- [ ] 数据库连接成功

### 1.2 健康检查

```bash
curl -s http://localhost:8000/api/health | python -m json.tool
```

**预期**：`{"status": "ok"}`

### 1.3 NL2SQL 同步接口 — 简单查询

```bash
curl -s -X POST http://localhost:8000/agent/nl2sql \
  -H "Content-Type: application/json" \
  -d '{"query": "查询教师总人数", "agent_id": "5"}' | python -m json.tool
```

**预期**：
- [ ] 返回 200
- [ ] SQL 包含 `SELECT COUNT` 和 `tb_teacher` 表
- [ ] 无报错

### 1.4 SSE 流式分析 — 教师统计

```bash
curl -N -X POST http://localhost:8000/agent/stream \
  -H "Content-Type: application/json" \
  -d '{"query": "统计各部门的教师人数，按人数从多到少排列", "agent_id": "5", "thread_id": "test-stream-001"}' \
  2>&1 | head -100
```

**预期 SSE 事件序列**：
```
data: {"nodeName":"IntentRecognitionNode","textType":"TEXT","text":"..."}
data: {"nodeName":"EvidenceRecallNode","textType":"TEXT","text":"..."}
data: {"nodeName":"QueryEnhanceNode","textType":"TEXT","text":"..."}
data: {"nodeName":"SchemaRecallNode","textType":"TEXT","text":"..."}
data: {"nodeName":"TableRelationNode","textType":"TEXT","text":"..."}
data: {"nodeName":"FeasibilityAssessmentNode","textType":"TEXT","text":"..."}
data: {"nodeName":"PlannerNode","textType":"TEXT","text":"..."}
data: {"nodeName":"SqlGenerateNode","textType":"SQL","text":"..."}
data: {"nodeName":"SemanticConsistencyNode","textType":"TEXT","text":"..."}
data: {"nodeName":"SqlExecuteNode","textType":"RESULT_SET","text":"..."}
data: {"nodeName":"ReportGeneratorNode","textType":"MARK_DOWN","text":"..."}
event: complete
data: {"nodeName":"AGENT_OUTPUT","complete":true}
```

**验证点**：
- [ ] SSE 事件格式正确（camelCase 字段名）
- [ ] nodeName 使用 Java 类名格式
- [ ] TextType 标记正确（SQL、RESULT_SET、MARK_DOWN 等）
- [ ] SQL 正确使用 tb_teacher 表和 bm 字段进行分组
- [ ] 最终有 complete 事件，无 error 事件
- [ ] 报告内容有意义

### 1.5 SSE 流式分析 — 论文统计

```bash
curl -N -X POST http://localhost:8000/agent/stream \
  -H "Content-Type: application/json" \
  -d '{"query": "统计每年发表的论文数量趋势", "agent_id": "5", "thread_id": "test-stream-002"}' \
  2>&1 | head -100
```

**验证点**：
- [ ] SQL 使用 tb_paper 表，按 fbrq（发表日期）分组
- [ ] 执行成功，报告包含趋势数据

### 1.6 SSE 流式分析 — 多表关联

```bash
curl -N -X POST http://localhost:8000/agent/stream \
  -H "Content-Type: application/json" \
  -d '{"query": "分析各学院的科研成果，包括论文数、专利数和竞赛获奖数", "agent_id": "5", "thread_id": "test-stream-003"}' \
  2>&1 | head -150
```

**验证点**：
- [ ] 涉及多表关联（tb_paper, tb_patent, tb_competition, tb_teacher）
- [ ] SQL 生成正确
- [ ] 执行成功，报告包含综合分析

### 1.7 NL2SQL-only 模式

```bash
curl -N -X POST http://localhost:8000/agent/stream \
  -H "Content-Type: application/json" \
  -d '{"query": "列出所有教师的姓名和工号", "agent_id": "5", "thread_id": "test-nl2sql-001", "nl2sql_only": true}' \
  2>&1 | head -50
```

**预期**：
- [ ] 跳过 Python 代码执行步骤
- [ ] 直接从 PlannerNode → SqlGenerateNode → SqlExecuteNode → 完成
- [ ] SQL 正确查询 tb_teacher 表的 xm 和 zgh 字段

### 1.8 知识 Embedding

```bash
# 1.8a QA 类型 embedding
curl -s -X POST http://localhost:8000/knowledge/embed \
  -H "Content-Type: application/json" \
  -d '{
    "knowledge_id": 1,
    "agent_id": 5,
    "knowledge_type": "AGENT_KNOWLEDGE",
    "content": "tb_teacher表存储教师基本信息，zgh为工号，xm为姓名，xb为性别，bm为部门编号。"
  }' | python -m json.tool
```

**预期**：`{"success": true}`

```bash
# 1.8b 第二条知识
curl -s -X POST http://localhost:8000/knowledge/embed \
  -H "Content-Type: application/json" \
  -d '{
    "knowledge_id": 2,
    "agent_id": 5,
    "knowledge_type": "AGENT_KNOWLEDGE",
    "content": "tb_paper表存储论文信息，lwtm为论文题目，zz为作者，fbrq为发表日期，qkmlfl为期刊目录分类。"
  }' | python -m json.tool
```

**预期**：`{"success": true}`

```bash
# 1.8c 向量删除
curl -s -X POST http://localhost:8000/knowledge/delete-vector \
  -H "Content-Type: application/json" \
  -d '{"knowledge_id": 1, "agent_id": 5, "knowledge_type": "AGENT_KNOWLEDGE"}' \
  | python -m json.tool
```

**预期**：`{"success": true}`

**验证点**：
- [ ] QA 类型 embedding 成功
- [ ] 向量写入成功（无报错）
- [ ] 向量删除成功

### 1.9 数据源端点

```bash
# 1.9a 测试连接（scaimis 数据源 id=3）
curl -s -X POST http://localhost:8000/datasource/test \
  -H "Content-Type: application/json" \
  -d '{"datasource_id": 3}' | python -m json.tool
```

**预期**：`{"success": true}`

```bash
# 1.9b 获取表列表
curl -s -X POST http://localhost:8000/datasource/3/tables \
  -H "Content-Type: application/json" | python -m json.tool
```

**预期**：返回 scaimis 库中的表列表（tb_teacher, tb_paper, tb_patent 等）

**验证点**：
- [ ] 数据源连接成功
- [ ] 表列表正确返回

---

## 阶段 2：Java + Python 联调

### 2.1 启动 Python（同 1.1）

```bash
conda activate dataagent
cd data-agent-backend/python
uvicorn api.main:app --host 0.0.0.0 --port 8000
```

### 2.2 启动 Java

```bash
cd data-agent-backend
mvn spring-boot:run -Dspring-boot.run.profiles=h2 -Dcheckstyle.skip=true
```

**验证点**：
- [ ] Java 启动无报错
- [ ] Java 能连接 Python 服务

### 2.3 Java SSE 代理

```bash
curl -N "http://localhost:8065/api/graph/stream-search?agentId=5&query=查询教师总数&nl2sqlOnly=true" \
  2>&1 | head -30
```

**预期**：
- [ ] Java 透传 Python SSE 事件
- [ ] 事件格式与直接打 Python 一致
- [ ] camelCase 字段名

### 2.4 知识管理联调

```bash
curl -s -X POST http://localhost:8065/api/agent-knowledge \
  -H "Content-Type: application/json" \
  -d '{
    "agentId": 5,
    "title": "scaimis字段映射说明",
    "content": "tb_teacher表中zgh代表工号，xm代表姓名，xb代表性别（1男2女），bm为部门编号关联sys_dept表。",
    "type": "QA",
    "isRecall": true
  }' | python -m json.tool
```

**验证点**：
- [ ] Java 创建 DB 记录成功
- [ ] Java 调用 Python /knowledge/embed
- [ ] embedding_status 更新为 COMPLETED

### 2.5 数据源管理联调

```bash
curl -s -X POST http://localhost:8065/api/datasource/3/test-connection \
  | python -m json.tool
```

**验证点**：
- [ ] Java 代理到 Python /datasource/test
- [ ] 返回连接成功

---

## 阶段 3：前端全链路

### 3.1 启动所有服务

```bash
# 终端 1: Python
conda activate dataagent
cd data-agent-backend/python
uvicorn api.main:app --host 0.0.0.0 --port 8000

# 终端 2: Java
cd data-agent-backend
mvn spring-boot:run -Dspring-boot.run.profiles=h2 -Dcheckstyle.skip=true

# 终端 3: 前端
cd data-agent-frontend
npm run dev
```

### 3.2 Agent 管理

浏览器打开 http://localhost:3000

- [ ] Agent 列表页面能加载
- [ ] 能看到 Agent ID=5（status=published）
- [ ] Agent 详情页能打开

### 3.3 数据源管理

- [ ] 数据源列表能加载
- [ ] 数据源 id=3 (scaimis) 显示为已连接
- [ ] 能查看表列表

### 3.4 知识管理

- [ ] 知识列表能加载
- [ ] 能查看已有知识文档
- [ ] embedding 状态显示正确

### 3.5 对话分析 — 场景 A：简单统计

在对话页面输入：
```
查询教师总人数
```

**预期**：
- [ ] 意图识别为"数据分析"
- [ ] SQL 生成正确（SELECT COUNT(*) FROM tb_teacher）
- [ ] 执行成功，返回结果
- [ ] 报告页面展示结果

### 3.6 对话分析 — 场景 B：分组统计

输入：
```
统计各部门的教师人数分布
```

**预期**：
- [ ] SQL 使用 tb_teacher 表按 bm 字段分组
- [ ] 执行成功
- [ ] 报告包含统计表格

### 3.7 对话分析 — 场景 C：多表关联分析

输入：
```
分析各学院的科研成果，包括论文数、专利数和竞赛获奖数
```

**预期**：
- [ ] 涉及多表关联（tb_paper, tb_patent, tb_competition, tb_teacher）
- [ ] SQL 生成正确
- [ ] 执行成功
- [ ] 报告包含综合分析数据

### 3.8 对话分析 — 场景 D：闲聊

输入：
```
你好
```

**预期**：
- [ ] 意图识别为"闲聊"
- [ ] 直接返回友好的回复
- [ ] 不执行 SQL 分析

### 3.9 对话分析 — 场景 E：NL2SQL-only

设置 `nl2sqlOnly=true`，输入：
```
列出所有教师的姓名和工号
```

**预期**：
- [ ] 跳过 Python 分析步骤
- [ ] 直接返回 SQL 和执行结果

### 3.10 人工反馈流程

输入一个复杂查询，等待计划生成后：
- [ ] 点击"通过" → 继续执行
- [ ] 点击"拒绝" + 输入反馈 → 重新规划
- [ ] 连续拒绝 3 次 → 自动结束

### 3.11 多轮对话

第一轮：
```
统计每年发表的论文数量
```

第二轮（在同一会话中）：
```
按学院维度细分看看
```

**预期**：
- [ ] 第二轮理解上下文
- [ ] 生成带学院维度的 SQL
- [ ] 上下文正确传递到 Python

---

## 问题排查

### Python 启动失败

```bash
# 检查数据库连接
python -c "from db.connection import engine; print(engine.connect())"

# 检查模型配置
python -c "
from db.connection import SessionLocal
from db.repositories import ModelConfigRepository
with SessionLocal() as s:
    chat = ModelConfigRepository.get_active_chat_config(s)
    emb = ModelConfigRepository.get_active_embedding_config(s)
    print(f'Chat: {chat.model_name if chat else None}')
    print(f'Embedding: {emb.model_name if emb else None}')
"
```

### Java 连接 Python 失败

```bash
curl http://localhost:8000/health
grep "agent-service" data-agent-backend/src/main/resources/application.yml
```

### LLM 调用失败

```bash
curl -s https://token-plan-cn.xiaomimimo.com/v1/chat/completions \
  -H "Authorization: Bearer tp-cnppuuph8f7nowrisdbjvbcb12o53fw8nfvfb20thc7ht8wj" \
  -H "Content-Type: application/json" \
  -d '{"model": "mimo-v2.5pro", "messages": [{"role": "user", "content": "hello"}], "max_tokens": 10}'

curl -s https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings \
  -H "Authorization: Bearer sk-7b28385e73d24c9793c673be59e24a96" \
  -H "Content-Type: application/json" \
  -d '{"model": "text-embedding-v4", "input": "test"}'
```
