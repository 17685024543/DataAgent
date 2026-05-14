package com.alibaba.cloud.ai.dataagent.service.nl2sql;

import com.alibaba.cloud.ai.dataagent.util.MarkdownParserUtil;
import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.dto.prompt.SemanticConsistencyDTO;
import com.alibaba.cloud.ai.dataagent.dto.prompt.SqlGenerationDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.SchemaDTO;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;

import java.util.function.Consumer;

/**
 * 自然语言转SQL服务接口（NL2SQL Service）
 *
 * 模块职责：将自然语言查询转换为SQL语句，包括SQL生成、语义一致性校验和表粒度筛选
 * 依赖关系：由Nl2SqlServiceImpl实现，被SqlGenerateNode和SemanticConsistencyNode调用
 * 实现思路：调用LLM进行文本到SQL的转换，支持生成和修复两种模式
 */
public interface Nl2SqlService {

	/**
	 * 执行语义一致性校验
	 *
	 * @param semanticConsistencyDTO 语义一致性校验请求参数
	 * @return 包含校验结果的聊天响应Flux流
	 */
	Flux<ChatResponse> performSemanticConsistency(SemanticConsistencyDTO semanticConsistencyDTO);

	/**
	 * 根据用户查询生成SQL语句
	 *
	 * @param sqlGenerationDTO SQL生成请求参数
	 * @return 生成的SQL文本内容Flux流
	 */
	Flux<String> generateSql(SqlGenerationDTO sqlGenerationDTO);

	/**
	 * 根据LLM建议进行表的粒度筛选
	 *
	 * @param schemaDTO Schema信息
	 * @param query 用户原始查询
	 * @param evidence 证据/上下文信息
	 * @param sqlGenerateSchemaMissingAdvice LLM给出的需要补充的Schema建议
	 * @param specificDbConfig 特定数据库配置
	 * @param dtoConsumer 筛选结果回调消费者
	 * @return 筛选过程的聊天响应Flux流
	 */
	Flux<ChatResponse> fineSelect(SchemaDTO schemaDTO, String query, String evidence,
			String sqlGenerateSchemaMissingAdvice, DbConfigBO specificDbConfig, Consumer<SchemaDTO> dtoConsumer);

	/**
	 * 清理和裁剪SQL字符串
	 *
	 * @param sql 原始SQL字符串（可能包含Markdown格式）
	 * @return 清理后的SQL字符串
	 */
	default String sqlTrim(String sql) {
		return MarkdownParserUtil.extractRawText(sql).trim();
	}

}