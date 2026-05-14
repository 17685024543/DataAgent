package com.alibaba.cloud.ai.dataagent.service.semantic;

import com.alibaba.cloud.ai.dataagent.dto.schema.SemanticModelAddDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.SemanticModelBatchImportDTO;
import com.alibaba.cloud.ai.dataagent.entity.SemanticModel;
import com.alibaba.cloud.ai.dataagent.vo.BatchImportResult;

import java.io.InputStream;
import java.util.List;

/**
 * 语义模型服务接口
 *
 * 模块职责：管理语义模型的增删改查和批量导入操作
 * 依赖关系：由SemanticModelServiceImpl实现，被SemanticModelController调用
 * 实现思路：支持单条操作和批量操作，支持从Excel导入
 */
public interface SemanticModelService {

	/**
	 * 获取所有语义模型
	 *
	 * @return 语义模型列表
	 */
	List<SemanticModel> getAll();

	/**
	 * 根据Agent ID获取启用的语义模型
	 *
	 * @param agentId Agent唯一标识
	 * @return 启用的语义模型列表
	 */
	List<SemanticModel> getEnabledByAgentId(Long agentId);

	/**
	 * 根据Agent ID和表名列表获取语义模型
	 *
	 * @param agentId Agent唯一标识
	 * @param tableNames 表名列表
	 * @return 匹配的语义模型列表
	 */
	List<SemanticModel> getByAgentIdAndTableNames(Long agentId, List<String> tableNames);

	/**
	 * 根据ID获取语义模型
	 *
	 * @param id 语义模型ID
	 * @return 语义模型实体
	 */
	SemanticModel getById(Long id);

	/**
	 * 添加语义模型
	 *
	 * @param semanticModel 语义模型实体
	 */
	void addSemanticModel(SemanticModel semanticModel);

	/**
	 * 通过DTO添加语义模型
	 *
	 * @param dto 语义模型添加DTO
	 * @return 是否添加成功
	 */
	boolean addSemanticModel(SemanticModelAddDTO dto);

	/**
	 * 启用语义模型
	 *
	 * @param id 语义模型ID
	 */
	void enableSemanticModel(Long id);

	/**
	 * 禁用语义模型
	 *
	 * @param id 语义模型ID
	 */
	void disableSemanticModel(Long id);

	/**
	 * 根据Agent ID获取语义模型
	 *
	 * @param agentId Agent唯一标识
	 * @return 语义模型列表
	 */
	List<SemanticModel> getByAgentId(Long agentId);

	/**
	 * 根据关键字搜索语义模型
	 *
	 * @param keyword 搜索关键字
	 * @return 匹配的语义模型列表
	 */
	List<SemanticModel> search(String keyword);

	/**
	 * 删除语义模型
	 *
	 * @param id 语义模型ID
	 */
	void deleteSemanticModel(Long id);

	/**
	 * 更新语义模型
	 *
	 * @param id 语义模型ID
	 * @param semanticModel 更新后的语义模型
	 */
	void updateSemanticModel(Long id, SemanticModel semanticModel);

	/**
	 * 批量添加语义模型
	 *
	 * @param semanticModels 语义模型列表
	 */
	default void addSemanticModels(List<SemanticModel> semanticModels) {
		semanticModels.forEach(this::addSemanticModel);
	}

	/**
	 * 批量启用语义模型
	 *
	 * @param ids 语义模型ID列表
	 */
	default void enableSemanticModels(List<Long> ids) {
		ids.forEach(this::enableSemanticModel);
	}

	/**
	 * 批量禁用语义模型
	 *
	 * @param ids 语义模型ID列表
	 */
	default void disableSemanticModels(List<Long> ids) {
		ids.forEach(this::disableSemanticModel);
	}

	/**
	 * 批量删除语义模型
	 *
	 * @param ids 语义模型ID列表
	 */
	default void deleteSemanticModels(List<Long> ids) {
		ids.forEach(this::deleteSemanticModel);
	}

	/**
	 * 批量导入语义模型
	 *
	 * @param dto 批量导入DTO
	 * @return 导入结果
	 */
	BatchImportResult batchImport(SemanticModelBatchImportDTO dto);

	/**
	 * 从Excel文件导入语义模型
	 *
	 * @param inputStream Excel文件输入流
	 * @param filename 文件名
	 * @param agentId 智能体ID
	 * @return 导入结果
	 */
	BatchImportResult importFromExcel(InputStream inputStream, String filename, Long agentId);

}