package com.alibaba.cloud.ai.dataagent.controller;

import com.alibaba.cloud.ai.dataagent.dto.datasource.DatasourceTypeDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.CreateLogicalRelationDTO;
import com.alibaba.cloud.ai.dataagent.dto.schema.UpdateLogicalRelationDTO;
import com.alibaba.cloud.ai.dataagent.entity.Datasource;
import com.alibaba.cloud.ai.dataagent.entity.LogicalRelation;
import com.alibaba.cloud.ai.dataagent.enums.BizDataSourceTypeEnum;
import com.alibaba.cloud.ai.dataagent.exception.InternalServerException;
import com.alibaba.cloud.ai.dataagent.exception.InvalidInputException;
import com.alibaba.cloud.ai.dataagent.service.datasource.DatasourceService;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import jakarta.validation.Valid;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 数据源管理控制器
 *
 * 模块职责：管理系统级别的数据源配置，包括数据源的CRUD操作、连接测试、
 *          数据表查询、逻辑外键管理等功能。
 *
 * 依赖关系：依赖DatasourceService处理数据源相关的业务逻辑
 *
 * 实现思路：RESTful风格的API设计，提供完整的数据源管理接口
 *
 * 请求路径前缀: /api/datasource
 */
@Slf4j
@RestController
@RequestMapping("/api/datasource")
@CrossOrigin(origins = "*")
@AllArgsConstructor
public class DatasourceController {

	/**
	 * 数据源服务类，处理数据源相关的业务逻辑
	 */
	private final DatasourceService datasourceService;

	/**
	 * 获取所有支持的数据源类型列表
	 *
	 * 返回系统支持的标准JDBC数据源类型，包括MySQL、PostgreSQL、Oracle、SQL Server、
	 * 达梦数据库（Dameng）和Hive等。每个类型包含类型代码、名称、数据库方言等信息。
	 *
	 * @return 数据源类型列表的ApiResponse封装结果
	 */
	@GetMapping("/types")
	public ApiResponse<List<DatasourceTypeDTO>> getDatasourceTypes() {
		// 定义系统支持的标准JDBC数据源类型
		List<BizDataSourceTypeEnum> standardTypes = Arrays.asList(
			BizDataSourceTypeEnum.MYSQL,
			BizDataSourceTypeEnum.POSTGRESQL,
			BizDataSourceTypeEnum.DAMENG,
			BizDataSourceTypeEnum.SQL_SERVER,
			BizDataSourceTypeEnum.ORACLE,
			BizDataSourceTypeEnum.HIVE
		);

		// 将枚举类型转换为DTO列表，便于前端展示
		List<DatasourceTypeDTO> types = standardTypes.stream()
			.map(type -> DatasourceTypeDTO.builder()
				.code(type.getCode())
				.typeName(type.getTypeName())
				.dialect(type.getDialect())
				.protocol(type.getProtocol())
				.displayName(type.getDialect())  // 使用方言名称作为显示名称
				.build())
			.collect(Collectors.toList());

		return ApiResponse.success("获取数据源类型成功", types);
	}

	/**
	 * 获取所有数据源列表
	 *
	 * 支持按状态或类型进行筛选查询。优先级：keyword > status > 全部查询。
	 *
	 * @param status 数据源状态过滤条件（可选），如"active"、"inactive"等
	 * @param type 数据源类型过滤条件（可选），如"mysql"、"postgresql"等
	 * @return 数据源列表
	 */
	@GetMapping
	public List<Datasource> getAllDatasource(
			@RequestParam(value = "status", required = false) String status,
			@RequestParam(value = "type", required = false) String type) {

		List<Datasource> result;

		// 根据不同查询条件调用对应服务方法
		if (StringUtils.isNotBlank(status)) {
			result = datasourceService.getDatasourceByStatus(status);
		}
		else if (StringUtils.isNotBlank(type)) {
			result = datasourceService.getDatasourceByType(type);
		}
		else {
			result = datasourceService.getAllDatasource();
		}

		return result;
	}

	/**
	 * 根据ID获取数据源详情
	 *
	 * @param id 数据源主键ID
	 * @return 数据源对象
	 * @throws ResponseStatusException 当数据源不存在时抛出404异常
	 */
	@GetMapping("/{id}")
	public Datasource getDatasourceById(@PathVariable Integer id) {
		return checkDatasourceExists(id);
	}

	/**
	 * 获取数据源下的所有数据表名
	 *
	 * 通过JDBC连接查询数据源中的所有表名，用于Schema初始化时选择表。
	 *
	 * @param id 数据源主键ID
	 * @return 数据表名列表
	 * @throws ResponseStatusException 当数据源不存在时抛出404异常
	 * @throws ResponseStatusException 当查询失败时抛出500异常
	 */
	@GetMapping("/{id}/tables")
	public List<String> getDatasourceTables(@PathVariable Integer id) {
		checkDatasourceExists(id);
		try {
			return datasourceService.getDatasourceTables(id);
		}
		catch (Exception e) {
			throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
		}
	}

	/**
	 * 创建数据源
	 *
	 * 创建新的数据源配置，包括连接信息、认证信息等。创建成功后可以进行连接测试。
	 *
	 * @param datasource 数据源对象，包含连接URL、用户名、密码等信息
	 * @return 创建后的数据源对象
	 * @throws ResponseStatusException 当创建失败时抛出500异常
	 */
	@PostMapping
	public Datasource createDatasource(@RequestBody Datasource datasource) {
		try {
			return datasourceService.createDatasource(datasource);
		}
		catch (Exception e) {
			throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
		}
	}

	/**
	 * 更新数据源
	 *
	 * 更新已有的数据源配置。注意：更新后需要重新测试连接。
	 *
	 * @param id 数据源主键ID
	 * @param datasource 更新后的数据源对象
	 * @return 更新后的数据源对象
	 * @throws ResponseStatusException 当数据源不存在时抛出404异常
	 * @throws ResponseStatusException 当更新失败时抛出500异常
	 */
	@PutMapping("/{id}")
	public Datasource updateDatasource(@PathVariable Integer id, @RequestBody Datasource datasource) {
		checkDatasourceExists(id);
		try {
			return datasourceService.updateDatasource(id, datasource);
		}
		catch (Exception e) {
			throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
		}
	}

	/**
	 * 删除数据源
	 *
	 * 删除指定的数据源。删除前需要确保没有智能体正在使用该数据源。
	 *
	 * @param id 数据源主键ID
	 * @return 删除结果的ApiResponse封装
	 * @throws InvalidInputException 当数据源不存在时抛出
	 * @throws InternalServerException 当删除失败时抛出
	 */
	@DeleteMapping("/{id}")
	public ApiResponse deleteDatasource(@PathVariable Integer id) {
		try {
			checkDatasourceExists(id);
			datasourceService.deleteDatasource(id);
			return ApiResponse.success("数据源删除成功");
		}
		catch (ResponseStatusException e) {
			throw new InvalidInputException(e.getMessage());
		}
		catch (Exception e) {
			throw new InternalServerException("删除失败：" + e.getMessage());
		}
	}

	/**
	 * 测试数据源连接
	 *
	 * 尝试使用指定数据源的配置发起一次真实的数据库连接测试，验证连接参数是否正确。
	 *
	 * @param id 数据源主键ID
	 * @return 测试结果的ApiResponse封装
	 * @throws InternalServerException 当测试失败时抛出
	 */
	@PostMapping("/{id}/test")
	public ApiResponse testConnection(@PathVariable Integer id) {
		try {
			boolean success = datasourceService.testConnection(id);
			return success ? ApiResponse.success("连接测试成功") : ApiResponse.error("连接测试失败");
		}
		catch (Exception e) {
			throw new InternalServerException("测试失败：" + e.getMessage());
		}
	}

	/**
	 * 获取数据源指定表的字段列表
	 *
	 * 查询指定数据表的所有字段名称，用于Schema初始化和SQL生成。
	 *
	 * @param id 数据源主键ID
	 * @param tableName 数据表名称
	 * @return 字段名列表的ApiResponse封装
	 * @throws InternalServerException 当查询失败时抛出
	 */
	@GetMapping("/{id}/tables/{tableName}/columns")
	public ApiResponse<List<String>> getTableColumns(@PathVariable Integer id, @PathVariable String tableName) {
		try {
			List<String> columns = datasourceService.getTableColumns(id, tableName);
			return ApiResponse.success("获取字段列表成功", columns);
		}
		catch (Exception e) {
			throw new InternalServerException("获取字段列表失败：" + e.getMessage());
		}
	}

	/**
	 * 获取数据源的逻辑外键列表
	 *
	 * 逻辑外键是用户手动定义的表间关联关系，用于辅助SQL生成时识别表连接条件。
	 *
	 * @param datasourceId 数据源主键ID
	 * @return 逻辑外键列表的ApiResponse封装
	 * @throws InternalServerException 当查询失败时抛出
	 */
	@GetMapping("/{id}/logical-relations")
	public ApiResponse<List<LogicalRelation>> getLogicalRelations(@PathVariable(value = "id") Integer datasourceId) {
		try {
			List<LogicalRelation> logicalRelations = datasourceService.getLogicalRelations(datasourceId);
			return ApiResponse.success("获取逻辑外键成功", logicalRelations);
		}
		catch (Exception e) {
			log.error("获取逻辑外键失败，数据源ID: {}", datasourceId, e);
			throw new InternalServerException("获取逻辑外键失败：" + e.getMessage());
		}
	}

	/**
	 * 添加逻辑外键
	 *
	 * 逻辑外键用于在数据库没有物理外键约束的情况下，帮助系统理解表间的关联关系，
	 * 从而生成更准确的SQL查询语句。
	 *
	 * @param datasourceId 数据源主键ID
	 * @param dto 逻辑外键创建DTO，包含源表名、源字段名、目标表名、目标字段名等
	 * @return 创建的逻辑外键的ApiResponse封装
	 * @throws InternalServerException 当创建失败时抛出
	 */
	@PostMapping("/{id}/logical-relations")
	public ApiResponse<LogicalRelation> addLogicalRelation(
			@PathVariable(value = "id") Integer datasourceId,
			@Valid @RequestBody CreateLogicalRelationDTO dto) {
		try {
			LogicalRelation logicalRelation = LogicalRelation.builder()
				.sourceTableName(dto.getSourceTableName())
				.sourceColumnName(dto.getSourceColumnName())
				.targetTableName(dto.getTargetTableName())
				.targetColumnName(dto.getTargetColumnName())
				.relationType(dto.getRelationType())
				.description(dto.getDescription())
				.build();

			LogicalRelation created = datasourceService.addLogicalRelation(datasourceId, logicalRelation);
			return ApiResponse.success("添加逻辑外键成功", created);
		}
		catch (Exception e) {
			log.error("添加逻辑外键失败，数据源ID: {}", datasourceId, e);
			throw new InternalServerException("添加逻辑外键失败：" + e.getMessage());
		}
	}

	/**
	 * 更新逻辑外键
	 *
	 * 更新已有的逻辑外键配置。
	 *
	 * @param datasourceId 数据源主键ID
	 * @param relationId 逻辑外键主键ID
	 * @param dto 逻辑外键更新DTO
	 * @return 更新后的逻辑外键的ApiResponse封装
	 * @throws InternalServerException 当更新失败时抛出
	 */
	@PutMapping("/{id}/logical-relations/{relationId}")
	public ApiResponse<LogicalRelation> updateLogicalRelation(
			@PathVariable(value = "id") Integer datasourceId,
			@PathVariable Integer relationId,
			@RequestBody UpdateLogicalRelationDTO dto) {
		try {
			LogicalRelation logicalRelation = LogicalRelation.builder()
				.sourceTableName(dto.getSourceTableName())
				.sourceColumnName(dto.getSourceColumnName())
				.targetTableName(dto.getTargetTableName())
				.targetColumnName(dto.getTargetColumnName())
				.relationType(dto.getRelationType())
				.description(dto.getDescription())
				.build();

			LogicalRelation updated = datasourceService.updateLogicalRelation(datasourceId, relationId, logicalRelation);
			return ApiResponse.success("更新逻辑外键成功", updated);
		}
		catch (Exception e) {
			log.error("更新逻辑外键失败，关系ID: {}, 数据源ID: {}", relationId, datasourceId, e);
			throw new InternalServerException("更新逻辑外键失败：" + e.getMessage());
		}
	}

	/**
	 * 删除逻辑外键
	 *
	 * 删除指定的逻辑外键。
	 *
	 * @param datasourceId 数据源主键ID
	 * @param relationId 逻辑外键主键ID
	 * @return 删除结果的ApiResponse封装
	 * @throws InternalServerException 当删除失败时抛出
	 */
	@DeleteMapping("/{id}/logical-relations/{relationId}")
	public ApiResponse<Void> deleteLogicalRelation(
			@PathVariable(value = "id") Integer datasourceId,
			@PathVariable Integer relationId) {
		try {
			datasourceService.deleteLogicalRelation(datasourceId, relationId);
			return ApiResponse.success("删除逻辑外键成功");
		}
		catch (Exception e) {
			log.error("删除逻辑外键失败，关系ID: {}, 数据源ID: {}", relationId, datasourceId, e);
			throw new InternalServerException("删除逻辑外键失败：" + e.getMessage());
		}
	}

	/**
	 * 批量保存逻辑外键
	 *
	 * 替换数据源现有的所有逻辑外键。此操作会先删除现有外键，再保存新的外键列表。
	 *
	 * @param datasourceId 数据源主键ID
	 * @param logicalRelations 新的逻辑外键列表
	 * @return 保存后的逻辑外键列表的ApiResponse封装
	 * @throws InternalServerException 当保存失败时抛出
	 */
	@PutMapping("/{id}/logical-relations")
	public ApiResponse<List<LogicalRelation>> saveLogicalRelations(
			@PathVariable(value = "id") Integer datasourceId,
			@RequestBody List<LogicalRelation> logicalRelations) {
		try {
			List<LogicalRelation> saved = datasourceService.saveLogicalRelations(datasourceId, logicalRelations);
			return ApiResponse.success("批量保存逻辑外键成功", saved);
		}
		catch (Exception e) {
			log.error("批量保存逻辑外键失败，数据源ID: {}", datasourceId, e);
			throw new InternalServerException("批量保存逻辑外键失败：" + e.getMessage());
		}
	}

	/**
	 * 检查数据源是否存在
	 *
	 * @param id 数据源主键ID
	 * @return 存在的数据源对象
	 * @throws ResponseStatusException 当数据源不存在时抛出404异常
	 */
	private Datasource checkDatasourceExists(Integer id) {
		Datasource datasource = datasourceService.getDatasourceById(id);
		if (datasource == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "数据源ID: [%d] 不存在".formatted(id));
		}
		return datasource;
	}

}