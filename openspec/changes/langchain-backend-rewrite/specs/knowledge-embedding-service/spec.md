## ADDED Requirements

### Requirement: 知识文档 Embedding API
系统 SHALL 提供 HTTP API 接受 Java 后端的知识 embedding 请求，执行文本分割 + 向量化 + 写入向量存储。

#### Scenario: 文档类型知识 Embedding
- **WHEN** Java 端调用 `POST /knowledge/embed` 传递 `knowledge_type=AGENT_KNOWLEDGE`, `file_content`(Base64), `file_type`, `splitter_type`
- **THEN** Python 端解码文件内容 → 选择文本分割器 → 分割 → 向量化 → 写入向量存储（元数据: agent_id, vector_type=AGENT_KNOWLEDGE, knowledge_id）

#### Scenario: QA/FAQ 类型知识 Embedding
- **WHEN** Java 端调用 `POST /knowledge/embed` 传递 `knowledge_type=AGENT_KNOWLEDGE`, `content`(文本), 无 file_content
- **THEN** Python 端直接将 content 作为文档 → 向量化 → 写入向量存储

#### Scenario: 业务术语 Embedding
- **WHEN** Java 端调用 `POST /knowledge/embed` 传递 `knowledge_type=BUSINESS_TERM`, `content`(拼接的 description + synonyms)
- **THEN** Python 端将 content 作为文档 → 向量化 → 写入向量存储（元数据: agent_id, vector_type=BUSINESS_TERM, knowledge_id）

#### Scenario: Embedding 成功响应
- **WHEN** embedding 全流程成功
- **THEN** 返回 `{ "success": true, "error": null }`

#### Scenario: Embedding 失败响应
- **WHEN** embedding 过程中发生异常（模型不可用、分割失败等）
- **THEN** 返回 `{ "success": false, "error": "错误描述" }`，不抛出 HTTP 500

### Requirement: 知识向量删除 API
系统 SHALL 提供 HTTP API 接受 Java 后端的知识向量删除请求。

#### Scenario: 删除单条知识向量
- **WHEN** Java 端调用 `POST /knowledge/delete-vector` 传递 `knowledge_id`, `agent_id`, `knowledge_type`
- **THEN** Python 端按 knowledge_id 元数据过滤并删除对应向量文档

#### Scenario: 删除不存在的向量
- **WHEN** 向量存储中无匹配 knowledge_id 的文档
- **THEN** 返回 `{ "success": true }`（幂等删除，不报错）

### Requirement: 批量 Embedding API
系统 SHALL 提供批量 embedding 接口，用于 BusinessKnowledge 的全量刷新。

#### Scenario: 批量 Embedding
- **WHEN** Java 端调用 `POST /knowledge/batch-embed` 传递多个 items
- **THEN** Python 端逐条处理，每条独立成功/失败，返回汇总结果

#### Scenario: 部分失败
- **WHEN** 批量 embedding 中部分条目失败
- **THEN** 返回每个条目的独立结果，成功的条目不受失败条目影响

### Requirement: 文件内容解码
系统 SHALL 支持 Base64 编码的文件内容解码，并根据文件类型提取文本。

#### Scenario: 文本文件解码
- **WHEN** 接收 `file_type=txt` 或 `file_type=md` 的 Base64 内容
- **THEN** Base64 解码 → UTF-8 解码 → 得到纯文本

#### Scenario: PDF 文件解码
- **WHEN** 接收 `file_type=pdf` 的 Base64 内容
- **THEN** Base64 解码 → PDF 文本提取（PyPDF2 或类似库）

#### Scenario: Word 文件解码
- **WHEN** 接收 `file_type=docx` 的 Base64 内容
- **THEN** Base64 解码 → DOCX 文本提取（python-docx）

#### Scenario: 不支持的文件类型
- **WHEN** 接收不支持的 file_type
- **THEN** 返回失败响应，提示不支持的文件类型

### Requirement: 与 TextSplitter 集成
系统 SHALL 使用 `python-text-splitter` 的 TextSplitterFactory 根据 splitter_type 选择分割策略。

#### Scenario: 指定分割策略
- **WHEN** 请求包含 `splitter_type=recursive`
- **THEN** 使用 RecursiveCharacterTextSplitter 分割文本

#### Scenario: 默认分割策略
- **WHEN** 请求未指定 splitter_type
- **THEN** 使用默认分割策略（token）

#### Scenario: QA/FAQ 不分割
- **WHEN** knowledge_type=AGENT_KNOWLEDGE 且 content 为 QA/FAQ 类型（非文件上传）
- **THEN** 不执行文本分割，直接将整条 content 作为单个文档向量化

### Requirement: 与 VectorStore 集成
系统 SHALL 使用 `python-vector-store` 的向量存储写入文档。

#### Scenario: 向量写入元数据
- **WHEN** embedding 完成后写入向量存储
- **THEN** 每个文档包含元数据: `agent_id`, `vector_type`(AGENT_KNOWLEDGE/BUSINESS_TERM), `knowledge_id`

#### Scenario: 代理 Embedding Model
- **WHEN** 向量化文档
- **THEN** 通过 ModelRegistry 的 embedding proxy 获取最新模型，确保模型热替换后无需重建索引
