## ADDED Requirements

### Requirement: Base64 文件内容传递
系统 SHALL 在 Java 调用 Python embedding 服务时，将文件内容以 Base64 编码传递到 HTTP 请求体中。

#### Scenario: Java 端文件读取与编码
- **WHEN** Java 端 `AgentKnowledgeService` 触发 embedding
- **THEN** 通过 `FileStorageService.readFile()` 读取文件字节 → `Base64.getEncoder().encodeToString()` 编码 → 作为 `file_content` 字段传递给 Python

#### Scenario: 文件路径来源
- **WHEN** Java 端读取文件
- **THEN** 使用 `AgentKnowledge.filePath` 字段（在创建知识时由 FileStorageService 生成）

#### Scenario: 文件不存在
- **WHEN** Java 端读取的文件路径不存在
- **THEN** Java 端捕获异常，将 embedding_status 设为 FAILED，记录 error_msg="文件不存在"

### Requirement: 文件类型映射
系统 SHALL 根据文件扩展名确定 file_type 参数。

#### Scenario: 支持的文件类型
- **WHEN** 上传的文件扩展名为 `.txt`, `.md`, `.pdf`, `.docx`
- **THEN** 分别映射为 `txt`, `md`, `pdf`, `docx`

#### Scenario: 不支持的文件类型
- **WHEN** 上传的文件扩展名不在支持列表中
- **THEN** Java 端在创建知识时拒绝，返回错误提示

### Requirement: QA/FAQ 和 BusinessKnowledge 无文件传递
系统 SHALL 对于文本类型的知识（QA/FAQ/BusinessKnowledge），不传递 file_content，直接传递 content 文本。

#### Scenario: QA/FAQ 知识
- **WHEN** knowledge_type 为 QA 或 FAQ
- **THEN** Java 端将 `content` 字段直接传递给 Python，不涉及文件读取

#### Scenario: BusinessKnowledge
- **WHEN** 创建 BusinessKnowledge
- **THEN** Java 端将 `description + synonyms` 拼接为 content 传递给 Python

### Requirement: FileStorageService readFile 方法
Java 端的 `FileStorageService` SHALL 提供 `readFile(filePath)` 方法返回文件字节数组。

#### Scenario: Local 存储读取
- **WHEN** 存储类型为 LOCAL
- **THEN** 通过 `java.nio.file.Files.readAllBytes()` 读取文件

#### Scenario: OSS 存储读取
- **WHEN** 存储类型为 OSS
- **THEN** 通过 OSS SDK 的 `getObject()` 读取文件内容

### Requirement: Embedding 重试时文件重新读取
系统 SHALL 在用户触发 embedding 重试时重新读取文件内容。

#### Scenario: 重试 Embedding
- **WHEN** Java 端调用 `POST /api/agent-knowledge/retry-embedding/{id}`
- **THEN** 重新从 FileStorageService 读取文件 → 重新调用 Python embedding API

#### Scenario: 文件已删除的重试
- **WHEN** 重试时文件已被清理（isResourceCleaned=1）
- **THEN** Java 端返回错误，提示文件已删除无法重试
