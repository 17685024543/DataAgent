package com.alibaba.cloud.ai.dataagent.service.vectorstore;

import com.alibaba.cloud.ai.dataagent.dto.search.AgentSearchRequest;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;

import java.util.List;
import java.util.Map;

/**
 * 向量存储服务接口，定义知识库向量检索的标准操作
 *
 * 模块职责：提供文档检索、增删管理等向量存储操作
 * 依赖关系：被AgentVectorStoreServiceImpl实现，被Workflow节点调用
 * 实现思路：对底层向量数据库的抽象封装，支持多种后端
 */
public interface AgentVectorStoreService {

	/**
	 * 查询Agent关联的文档
	 *
	 * @param searchRequest 搜索请求对象，包含Agent ID、向量类型、查询文本、TopK等
	 * @return 检索到的文档列表
	 */
	List<Document> search(AgentSearchRequest searchRequest);

	/**
	 * 根据向量类型删除文档
	 *
	 * @param agentId Agent唯一标识
	 * @param vectorType 向量类型（如TABLE、COLUMN、AGENT_KNOWLEDGE、BUSINESS_TERM）
	 * @return 删除是否成功
	 */
	Boolean deleteDocumentsByVectorType(String agentId, String vectorType) throws Exception;

	/**
	 * 根据元数据删除指定Agent下的文档
	 *
	 * @param agentId Agent唯一标识
	 * @param metadata 过滤条件元数据
	 * @return 删除是否成功
	 */
	Boolean deleteDocumentsByMetedata(String agentId, Map<String, Object> metadata);

	/**
	 * 根据元数据删除文档（不指定Agent）
	 *
	 * @param metadata 过滤条件元数据
	 * @return 删除是否成功
	 */
	Boolean deleteDocumentsByMetadata(Map<String, Object> metadata);

	/**
	 * 获取指定Agent的文档列表（默认TopK和阈值）
	 *
	 * @param agentId Agent唯一标识
	 * @param query 查询文本
	 * @param vectorType 向量类型
	 * @return 检索到的文档列表
	 */
	List<Document> getDocumentsForAgent(String agentId, String query, String vectorType);

	/**
	 * 获取指定Agent的文档列表（自定义TopK和阈值）
	 *
	 * @param agentId Agent唯一标识
	 * @param query 查询文本
	 * @param vectorType 向量类型
	 * @param topK 返回结果数量上限
	 * @param threshold 相似度阈值
	 * @return 检索到的文档列表
	 */
	List<Document> getDocumentsForAgent(String agentId, String query, String vectorType, int topK, double threshold);

	/**
	 * 通过元数据过滤条件精确查找
	 *
	 * @param filterExpression 元数据过滤表达式
	 * @param topK 返回结果数量上限
	 * @return 匹配的文档列表
	 */
	List<Document> getDocumentsOnlyByFilter(Filter.Expression filterExpression, Integer topK);

	/**
	 * 检查指定Agent是否存在文档
	 *
	 * @param agentId Agent唯一标识
	 * @return true表示存在文档，false表示不存在
	 */
	boolean hasDocuments(String agentId);

	/**
	 * 添加文档到向量存储
	 *
	 * @param agentId Agent唯一标识
	 * @param documents 要添加的文档列表
	 */
	void addDocuments(String agentId, List<Document> documents);

}