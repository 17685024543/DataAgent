package com.alibaba.cloud.ai.dataagent.workflow.dispatcher;

import com.alibaba.cloud.ai.dataagent.dto.datasource.SqlRetryDto;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import com.alibaba.cloud.ai.dataagent.util.StateUtil;
import lombok.extern.slf4j.Slf4j;

import static com.alibaba.cloud.ai.dataagent.constant.Constant.*;

/**
 * SQL执行调度器，根据SQL执行结果决定工作流走向
 *
 * 模块职责：判断SQL执行成功还是失败，失败则重试，成功则继续执行计划
 * 依赖关系：被StateGraph调用，根据SqlExecuteNode的输出路由
 * 实现思路：检查SqlRetryDto决定路由方向
 */
@Slf4j
public class SQLExecutorDispatcher implements EdgeAction {

	@Override
	public String apply(OverAllState state) {
		SqlRetryDto retryDto = StateUtil.getObjectValue(state, SQL_REGENERATE_REASON, SqlRetryDto.class);
		if (retryDto.sqlExecuteFail()) {
			log.warn("SQL运行失败，需要重新生成！");
			return SQL_GENERATE_NODE;
		}
		else {
			log.info("SQL运行成功，返回PlanExecutorNode。");
			return PLAN_EXECUTOR_NODE;
		}
	}

}