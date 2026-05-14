## ADDED Requirements

### Requirement: 文本分割器工厂
系统 SHALL 提供 `TextSplitterFactory` 工厂类，根据 `splitter_type` 参数选择对应的分割策略。

#### Scenario: 工厂创建分割器
- **WHEN** 调用 `TextSplitterFactory.create(splitter_type="sentence")`
- **THEN** 返回 `SentenceSplitter` 实例

#### Scenario: 未知分割器类型
- **WHEN** 调用 `TextSplitterFactory.create(splitter_type="unknown")`
- **THEN** 抛出 `ValueError` 并说明不支持的类型

### Requirement: Token 文本分割器
系统 SHALL 实现基于 tiktoken 的 Token 文本分割器，按 token 数量分割文本。

#### Scenario: Token 分割
- **WHEN** `splitter_type=token` 且 `chunk_size=512`
- **THEN** 文本按 token 数量分割，每块不超过 512 tokens

#### Scenario: Token 重叠
- **WHEN** `chunk_overlap=50` 被配置
- **THEN** 相邻块之间有 50 tokens 的重叠区域

### Requirement: 递归字符文本分割器
系统 SHALL 实现递归字符文本分割器，按分隔符层级递归分割。

#### Scenario: 递归分割
- **WHEN** `splitter_type=recursive` 且文本超过 `chunk_size`
- **THEN** 按 `\n\n`, `\n`, ` `, `""` 的优先级递归分割

#### Scenario: 中文文本分割
- **WHEN** 输入包含中文标点（`。`, `！`, `？`）
- **THEN** 分隔符列表包含中文标点符号

### Requirement: 句子文本分割器
系统 SHALL 实现句子级分割器，支持中英混合文本、长句拆分、句子重叠。

#### Scenario: 中英混合句子分割
- **WHEN** 输入包含中英文混合的段落
- **THEN** 按句子边界（`.`, `。`, `!`, `！`, `?`, `？`）正确分割

#### Scenario: 长句拆分
- **WHEN** 单个句子超过 `chunk_size`
- **THEN** 按子句边界（`,`, `，`, `;`, `；`）进一步拆分

#### Scenario: 句子重叠
- **WHEN** `sentence_overlap=2` 被配置
- **THEN** 相邻块共享 2 个句子作为上下文

### Requirement: 语义文本分割器
系统 SHALL 实现基于 embedding 相似度的语义分割器，使用滑动窗口检测语义边界。

#### Scenario: 语义分割
- **WHEN** `splitter_type=semantic` 且配置了 embedding 模型
- **THEN** 文本按句子分组后计算相邻组的 embedding 相似度，在相似度低于阈值处切分

#### Scenario: 滑动窗口上下文
- **WHEN** 计算语义相似度
- **THEN** 使用滑动窗口（默认 3 句）包含上下文信息

#### Scenario: 无 embedding 模型降级
- **WHEN** 未配置 embedding 模型
- **THEN** 降级为 `RecursiveCharacterTextSplitter`

### Requirement: 段落文本分割器
系统 SHALL 实现段落级分割器，智能重叠提取。

#### Scenario: 段落分割
- **WHEN** `splitter_type=paragraph`
- **THEN** 按段落边界（双换行符 `\n\n`）分割

#### Scenario: 智能重叠
- **WHEN** `paragraph_overlap=1` 被配置
- **THEN** 相邻块共享 1 个段落作为上下文

### Requirement: 增强 Token 计数批处理策略
系统 SHALL 实现双重限制的批处理策略，同时约束 token 数量和文本数量。

#### Scenario: 双重限制
- **WHEN** embedding 批处理时
- **THEN** 每批不超过 `max_token_count`（默认 8000）且不超过 `max_text_count`（默认 10）

#### Scenario: 超长文本拆分
- **WHEN** 单个文本超过 `max_token_count`
- **THEN** 该文本被单独处理，不与其他文本合并

### Requirement: 分割器与向量存储集成
系统 SHALL 支持在文档写入向量存储前通过分割器进行分块。

#### Scenario: 文档分块后写入
- **WHEN** `add_documents()` 被调用且指定了 `splitter_type`
- **THEN** 文档先通过对应分割器分块，再写入向量存储
