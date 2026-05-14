package com.alibaba.cloud.ai.dataagent.service.code;

/**
 * 代码执行容器池接口，定义运行Python代码任务的标准操作
 *
 * 模块职责：提供Python代码执行能力，支持容器池管理
 * 依赖关系：被Workflow中的Python执行节点调用
 * 实现思路：通过容器池实现资源复用，支持本地、Docker、AI模拟等多种后端
 */
public interface CodePoolExecutorService {

	/**
	 * 执行代码任务
	 *
	 * @param request 代码任务请求，包含代码文本、输入数据和依赖要求
	 * @return 代码执行结果，包含执行状态、标准输出、错误输出等
	 */
	TaskResponse runTask(TaskRequest request);

	/**
	 * 代码任务请求
	 *
	 * @param code 要执行的Python代码文本
	 * @param input 传递给代码的标准输入数据（JSON格式）
	 * @param requirement 代码运行所需的第三方库依赖
	 */
	record TaskRequest(String code, String input, String requirement) {

	}

	/**
	 * 代码任务响应
	 *
	 * @param isSuccess 任务是否成功提交并执行
	 * @param executionSuccessButResultFailed 执行成功但代码逻辑返回错误结果
	 * @param stdOut 标准输出内容
	 * @param stdErr 标准错误输出
	 * @param exceptionMsg 异常信息
	 */
	record TaskResponse(boolean isSuccess, boolean executionSuccessButResultFailed, String stdOut, String stdErr,
			String exceptionMsg) {

		public static TaskResponse exception(String msg) {
			return new TaskResponse(false, false, null, null, "An exception occurred while executing the task: " + msg);
		}

		public static TaskResponse success(String stdOut) {
			return new TaskResponse(true, false, stdOut, null, null);
		}

		public static TaskResponse failure(String stdOut, String stdErr) {
			return new TaskResponse(false, true, stdOut, stdErr, "StdErr: " + stdErr);
		}

		@Override
		public String toString() {
			return "TaskResponse{" + "isSuccess=" + isSuccess + ", stdOut='" + stdOut + '\'' + ", stdErr='" + stdErr
					+ '\'' + ", exceptionMsg='" + exceptionMsg + '\'' + '}';
		}
	}

	/**
	 * 容器状态枚举
	 */
	enum State {

		READY, RUNNING, REMOVING

	}

}