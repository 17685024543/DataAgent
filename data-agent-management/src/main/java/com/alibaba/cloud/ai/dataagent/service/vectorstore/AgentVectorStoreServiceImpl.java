package com.alibaba.cloud.ai.dataagent.service.vectorstore;

import com.alibaba.cloud.ai.dataagent.constant.Constant;
import com.alibaba.cloud.ai.dataagent.constant.DocumentMetadataConstant;
import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import com.alibaba.cloud.ai.dataagent.dto.search.AgentSearchRequest;
import com.alibaba.cloud.ai.dataagent.dto.search.HybridSearchRequest;
import com.alibaba.cloud.ai.dataagent.service.hybrid.retrieval.HybridRetrievalStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.*;

import static com.alibaba.cloud.ai.dataagent.service.vectorstore.DynamicFilterService.buildFilterExpressionString;

/**
 * 向量存储服务实现类
 *
 * 模块职责：实现向量数据库的增删查操作，是AI应用中检索知识库的核心组件。
 *          支持向量检索和混合检索（向量+关键词）两种模式。
 *
 * 核心功能：
 * - 文档检索：根据Agent ID和向量类型查找相关文档
 * - 文档添加：将文档存入向量数据库，包含元数据校验
 * - 文档删除：支持按条件批量删除，适配不同向量数据库
 * - 混合检索：结合向量相似度和关键词匹配的检索策略
 *
 * 依赖关系：
 * - VectorStore：底层向量数据库接口（如Milvus、SimpleVectorStore等）
 * - HybridRetrievalStrategy：可选的混合检索策略
 * - DataAgentProperties：系统配置属性
 * - DynamicFilterService：动态过滤条件构造服务
 *
 * 实现思路：
 * 1. 使用策略模式支持不同的检索策略（纯向量/混合）
 * 2. 通过动态过滤条件限制检索范围，只返回指定Agent的文档
 * 3. 针对SimpleVectorStore不支持元数据删除的问题，采用分批检索+ID删除策略
 *
 * 在项目中的位置：被Workflow中的召回节点(EvidenceRecallNode)调用，为AI问答提供知识支持
 */
@Slf4j
@Service
public class AgentVectorStoreServiceImpl implements AgentVectorStoreService {

	/**
	 * 默认查询标识符，用于不需要语义匹配的纯元数据过滤场景。
	 * 由于部分嵌入模型不支持空字符串查询，使用 "default" 作为占位查询文本。
	 */
	private static final String DEFAULT = "default";

	/**
	 * 底层向量数据库接口，可以是 SimpleVectorStore、Milvus 等实现。
	 * 通过该接口执行向量检索、文档增删等操作。
	 */
	private final VectorStore vectorStore;

	/**
	 * 可选的混合检索策略，用于同时执行向量检索和关键词检索。
	 * 使用 Optional 包装以支持无混合检索配置的场景。
	 */
	private final Optional<HybridRetrievalStrategy> hybridRetrievalStrategy;

	/**
	 * DataAgent 系统配置属性，包含向量检索的默认参数（如 TopK、阈值等）。
	 */
	private final DataAgentProperties dataAgentProperties;

	/**
	 * 动态过滤条件构造服务，用于根据 Agent ID 和向量类型构建过滤表达式。
	 */
	private final DynamicFilterService dynamicFilterService;

	/**
	 * 构造函数，初始化向量存储服务实现。
	 * <p>
	 * 记录底层向量存储类型，用于日志追踪和后续适配不同数据库的操作策略。
	 *
	 * @param vectorStore             底层向量数据库
	 * @param hybridRetrievalStrategy 可选的混合检索策略
	 * @param dataAgentProperties     系统配置属性
	 * @param dynamicFilterService    动态过滤条件构造服务
	 */
	public AgentVectorStoreServiceImpl(VectorStore vectorStore,
			Optional<HybridRetrievalStrategy> hybridRetrievalStrategy, DataAgentProperties dataAgentProperties,
			DynamicFilterService dynamicFilterService) {
		this.vectorStore = vectorStore;
		this.hybridRetrievalStrategy = hybridRetrievalStrategy;
		this.dataAgentProperties = dataAgentProperties;
		this.dynamicFilterService = dynamicFilterService;
		// 记录向量数据库类型，便于问题排查
		log.info("VectorStore type: {}", vectorStore.getClass().getSimpleName());
	}

	/**
	 * 执行文档检索的总入口方法。
	 * <p>
	 * 检索流程：
	 * <ol>
	 *   <li>校验 Agent ID 和向量类型不为空</li>
	 *   <li>构建动态过滤条件（根据 Agent ID + 向量类型查询数据库 ID 列表）</li>
	 *   <li>如果过滤条件为空（无有效知识），直接返回空列表</li>
	 *   <li>如果启用混合检索，交由混合检索策略处理</li>
	 *   <li>否则使用纯向量相似度检索</li>
	 * </ol>
	 *
	 * @param searchRequest 搜索请求对象
	 * @return 检索到的文档列表
	 * @throws IllegalArgumentException 如果 Agent ID 或向量类型为空
	 */
	@Override
	public List<Document> search(AgentSearchRequest searchRequest) {
		Assert.hasText(searchRequest.getAgentId(), "AgentId cannot be empty");
		Assert.hasText(searchRequest.getDocVectorType(), "DocVectorType cannot be empty");

		// 根据 Agent ID 和向量类型构建动态过滤条件
		Filter.Expression filter = dynamicFilterService.buildDynamicFilter(searchRequest.getAgentId(),
				searchRequest.getDocVectorType());
		// 根据 agentId + vectorType 找不到要召回的业务知识或智能体知识
		if (filter == null) {
			// 无有效知识文档，直接返回空列表避免无效检索
			log.warn(
					"Dynamic filter returned null (no valid ids), returning empty result directly.AgentId: {}, VectorType: {}",
					searchRequest.getAgentId(), searchRequest.getDocVectorType());
			return Collections.emptyList();
		}

		// 构建混合检索请求
		HybridSearchRequest hybridRequest = HybridSearchRequest.builder()
			.query(searchRequest.getQuery())
			.topK(searchRequest.getTopK())
			.similarityThreshold(searchRequest.getSimilarityThreshold())
			.filterExpression(filter)
			.build();

		// 根据配置选择是否启用混合检索
		if (dataAgentProperties.getVectorStore().isEnableHybridSearch() && hybridRetrievalStrategy.isPresent()) {
			return hybridRetrievalStrategy.get().retrieve(hybridRequest);
		}
		// 未启用混合检索时，使用纯向量相似度检索
		log.debug("Hybrid search is not enabled. use vector-search only");
		List<Document> results = vectorStore.similaritySearch(hybridRequest.toVectorSearchRequest());
		log.debug("Search completed with vectorType: {}, found {} documents for SearchRequest: {}",
				searchRequest.getDocVectorType(), results.size(), searchRequest);
		return results;

	}

	/**
	 * 根据 Agent ID 和向量类型删除文档。
	 * <p>
	 * 构建包含 Agent ID 和向量类型的元数据过滤条件，调用通用删除方法执行删除。
	 *
	 * @param agentId   Agent 唯一标识
	 * @param vectorType 向量类型
	 * @return 删除是否成功
	 * @throws IllegalArgumentException 如果 Agent ID 或向量类型为 null
	 */
	@Override
	public Boolean deleteDocumentsByVectorType(String agentId, String vectorType) throws Exception {
		Assert.notNull(agentId, "AgentId cannot be null.");
		Assert.notNull(vectorType, "VectorType cannot be null.");

		// 构建包含 agentId 和 vectorType 的组合过滤条件
		Map<String, Object> metadata = new HashMap<>(Map.ofEntries(Map.entry(Constant.AGENT_ID, agentId),
				Map.entry(DocumentMetadataConstant.VECTOR_TYPE, vectorType)));

		// 委托给通用元数据删除方法
		return this.deleteDocumentsByMetedata(agentId, metadata);
	}

	/**
	 * 添加文档到向量存储。
	 * <p>
	 * 在添加前会校验文档元数据的一致性：
	 * <ul>
	 *   <li>表/列类型必须包含 datasourceId</li>
	 *   <li>知识库/业务术语必须包含与请求 Agent ID 一致的 agentId</li>
	 * </ul>
	 *
	 * @param agentId   Agent 唯一标识
	 * @param documents 要添加的文档列表
	 * @throws IllegalArgumentException 如果文档元数据校验失败
	 */
	@Override
	public void addDocuments(String agentId, List<Document> documents) {
		Assert.notNull(agentId, "AgentId cannot be null.");
		Assert.notEmpty(documents, "Documents cannot be empty.");

		// 验证文档中 metadata 的一致性
		for (Document document : documents) {
			Assert.notNull(document.getMetadata(), "Document metadata cannot be null.");

			String vectorType = (String) document.getMetadata().get(DocumentMetadataConstant.VECTOR_TYPE);

			// 根据 vectorType 验证不同的元数据字段
			if (DocumentMetadataConstant.TABLE.equals(vectorType)
					|| DocumentMetadataConstant.COLUMN.equals(vectorType)) {
				// 表和列类型必须关联一个数据源
				Assert.isTrue(document.getMetadata().containsKey(Constant.DATASOURCE_ID),
						"Document metadata must contain datasourceId for TABLE/COLUMN type.");
			}
			else {
				// 知识库和业务术语必须属于当前 Agent
				Assert.isTrue(document.getMetadata().containsKey(Constant.AGENT_ID),
						"Document metadata must contain agentId.");
				Assert.isTrue(document.getMetadata().get(Constant.AGENT_ID).equals(agentId),
						"Document metadata agentId does not match.");
			}
		}
		// 元数据校验通过后，写入向量数据库
		vectorStore.add(documents);
	}

	/**
	 * 根据元数据删除文档（不指定 Agent）。
	 * <p>
	 * 针对不同的向量数据库实现采用不同的删除策略：
	 * <ul>
	 *   <li>SimpleVectorStore：使用分批检索+ID列表删除</li>
	 *   <li>其他数据库（如 Milvus/ES）：直接使用过滤表达式删除</li>
	 * </ul>
	 *
	 * @param metadata 元数据过滤条件
	 * @return 删除是否成功
	 * @throws IllegalArgumentException 如果元数据为 null
	 */
	@Override
	public Boolean deleteDocumentsByMetadata(Map<String, Object> metadata) {
		Assert.notNull(metadata, "Metadata cannot be null.");
		// 将元数据映射转换为向量数据库支持的过滤表达式字符串
		String filterExpression = buildFilterExpressionString(metadata);

		// 根据向量数据库类型选择删除策略
		if (vectorStore instanceof SimpleVectorStore) {
			// SimpleVectorStore 不支持直接元数据删除，改用分批检索后按 ID 删除
			batchDelDocumentsWithFilter(filterExpression);
		}
		else {
			// 其他向量数据库（如 ES/Milvus）支持直接按过滤表达式删除
			vectorStore.delete(filterExpression);
		}

		return true;
	}

	/**
	 * 根据 Agent ID 和元数据删除指定 Agent 下的文档。
	 * <p>
	 * 自动在过滤条件中注入 Agent ID，防止调用方遗漏。
	 * SimpleVectorStore 因不支持元数据过滤，改用分批 ID 检索删除策略。
	 *
	 * @param agentId   Agent 唯一标识
	 * @param metadata  元数据过滤条件
	 * @return 删除是否成功
	 */
	@Override
	public Boolean deleteDocumentsByMetedata(String agentId, Map<String, Object> metadata) {
		Assert.hasText(agentId, "AgentId cannot be empty.");
		Assert.notNull(metadata, "Metadata cannot be null.");
		// 添加 agentId 元数据过滤条件, 用于删除指定 agentId 下的所有数据，
		// 因为 metadata 中用户调用时可能忘记添加 agentId
		metadata.put(Constant.AGENT_ID, agentId);
		String filterExpression = buildFilterExpressionString(metadata);

		// 根据向量数据库类型选择删除策略
		if (vectorStore instanceof SimpleVectorStore) {
			// SimpleVectorStore 不支持通过元数据删除，使用分批 ID 检索删除
			batchDelDocumentsWithFilter(filterExpression);
		}
		else {
			// 其他数据库直接使用过滤表达式删除
			vectorStore.delete(filterExpression);
		}

		return true;
	}

	/**
	 * 使用分批检索策略删除 SimpleVectorStore 中匹配过滤条件的文档。
	 * <p>
	 * 由于 SimpleVectorStore 不支持直接按元数据删除，且 Milvus 等数据库的 topK 有限制，
	 * 因此采用分批检索→获取 ID 列表→按 ID 删除的循环策略。
	 *
	 * @param filterExpression 向量数据库过滤表达式
	 */
	private void batchDelDocumentsWithFilter(String filterExpression) {
		// 已处理的文档 ID 集合，用于去重
		Set<String> seenDocumentIds = new HashSet<>();
		// 分批获取，因为 Milvus 等向量数据库的 topK 有限制
		List<Document> batch;
		int newDocumentsCount;
		int totalDeleted = 0;

		do {
			// 每批查询 batchDelTopkLimit 条记录
			batch = vectorStore.similaritySearch(org.springframework.ai.vectorstore.SearchRequest.builder()
				.query(DEFAULT)// 使用默认的查询字符串，因为有的嵌入模型不支持空字符串
				.filterExpression(filterExpression)
				.similarityThreshold(0.0)// 最低相似度阈值，获取所有元数据匹配的文档
				.topK(dataAgentProperties.getVectorStore().getBatchDelTopkLimit())
				.build());

			// 过滤掉已经处理过的文档，只删除未处理的文档
			List<String> idsToDelete = new ArrayList<>();
			newDocumentsCount = 0;

			for (Document doc : batch) {
				if (seenDocumentIds.add(doc.getId())) {
					// 如果 add 返回 true，表示这是一个新的文档 ID
					idsToDelete.add(doc.getId());
					newDocumentsCount++;
				}
			}

			// 删除当前批次的新文档
			if (!idsToDelete.isEmpty()) {
				vectorStore.delete(idsToDelete);
				totalDeleted += idsToDelete.size();
			}

		}
		while (newDocumentsCount > 0); // 只有当获取到新文档时才继续循环

		log.info("Deleted {} documents with filter expression: {}", totalDeleted, filterExpression);
	}

	/**
	 * 使用全局默认配置获取指定 Agent 的文档。
	 * <p>
	 * 调用 {@link #getDocumentsForAgent(String, String, String, int, double)} 方法，
	 * 使用配置文件中定义的默认 TopK 和相似度阈值。
	 *
	 * @param agentId   Agent 唯一标识
	 * @param query     查询文本
	 * @param vectorType 向量类型
	 * @return 检索到的文档列表
	 */
	@Override
	public List<Document> getDocumentsForAgent(String agentId, String query, String vectorType) {
		// 从系统配置中读取默认检索参数
		int defaultTopK = dataAgentProperties.getVectorStore().getDefaultTopkLimit();
		double defaultThreshold = dataAgentProperties.getVectorStore().getDefaultSimilarityThreshold();

		// 委托给支持自定义参数的版本
		return getDocumentsForAgent(agentId, query, vectorType, defaultTopK, defaultThreshold);
	}

	/**
	 * 获取指定 Agent 的文档列表，允许自定义 TopK 和相似度阈值。
	 *
	 * @param agentId    Agent 唯一标识
	 * @param query      查询文本
	 * @param vectorType 向量类型
	 * @param topK       返回结果数量上限
	 * @param threshold  相似度阈值
	 * @return 检索到的文档列表
	 */
	@Override
	public List<Document> getDocumentsForAgent(String agentId, String query, String vectorType, int topK,
			double threshold) {
		// 构建搜索请求并执行检索
		AgentSearchRequest searchRequest = AgentSearchRequest.builder()
			.agentId(agentId)
			.docVectorType(vectorType)
			.query(query)
			.topK(topK) // 使用传入的参数
			.similarityThreshold(threshold) // 使用传入的参数
			.build();
		return search(searchRequest);
	}

	/**
	 * 通过元数据过滤条件进行精确查找，不使用向量相似度计算。
	 *
	 * @param filterExpression 元数据过滤表达式
	 * @param topK             返回结果数量上限
	 * @return 匹配的文档列表
	 * @throws IllegalArgumentException 如果 filterExpression 为 null
	 */
	@Override
	public List<Document> getDocumentsOnlyByFilter(Filter.Expression filterExpression, Integer topK) {
		Assert.notNull(filterExpression, "filterExpression cannot be null.");
		// 如果未指定 topK，使用系统默认值
		if (topK == null)
			topK = dataAgentProperties.getVectorStore().getDefaultTopkLimit();
		// 构建搜索请求：固定查询文本为 "default"，启用最低阈值过滤，仅依赖元数据过滤
		SearchRequest searchRequest = SearchRequest.builder()
			.query(DEFAULT)
			.topK(topK)
			.filterExpression(filterExpression)
			.similarityThreshold(0.0)
			.build();
		return vectorStore.similaritySearch(searchRequest);
	}

	/**
	 * 检查指定 Agent 是否存在文档。
	 * <p>
	 * 使用 TopK=1 的轻量级查询，性能优于全量检索。
	 *
	 * @param agentId Agent 唯一标识
	 * @return true 如果存在文档，false 如果不存在
	 */
	@Override
	public boolean hasDocuments(String agentId) {
		// 类似 MySQL 的 LIMIT 1，只检查是否存在文档
		List<Document> docs = vectorStore.similaritySearch(org.springframework.ai.vectorstore.SearchRequest.builder()
			.query(DEFAULT)// 使用默认的查询字符串，因为有些嵌入模型不支持空字符串
			.filterExpression(buildFilterExpressionString(Map.of(Constant.AGENT_ID, agentId)))
			.topK(1) // 只获取 1 个文档
			.similarityThreshold(0.0)
			.build());
		return !docs.isEmpty();
	}

}
