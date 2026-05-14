package com.alibaba.cloud.ai.dataagent.controller;

import com.alibaba.cloud.ai.dataagent.exception.InternalServerException;
import com.alibaba.cloud.ai.dataagent.exception.InvalidInputException;
import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理器
 *
 * 模块职责：统一处理WebFlux应用中抛出的各类异常，返回标准化的ApiResponse错误响应。
 *
 * 异常处理规则：
 * - InvalidInputException（无效输入异常）→ HTTP 400，返回错误信息及附加数据
 * - InternalServerException（服务器内部异常）→ HTTP 500，返回详细错误信息
 * - 其他未处理异常 → HTTP 500，返回通用错误提示，隐藏具体异常细节
 *
 * 设计思路：使用@RestControllerAdvice注解实现全局异常捕获，统一错误响应格式，
 *          同时通过日志记录详细异常信息便于排查问题。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

	/**
	 * 处理无效输入异常
	 *
	 * <p>对应 HTTP 状态码 400 Bad Request，记录警告日志并返回错误信息。</p>
	 *
	 * @param e 无效输入异常
	 * @return 包含错误信息的 ApiResponse
	 */
	@ExceptionHandler(InvalidInputException.class)
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	public ApiResponse<Object> handleInvalidInputException(InvalidInputException e) {
		log.warn("Invalid input: {}", e.getMessage());
		return ApiResponse.error(e.getMessage(), e.getData());
	}

	/**
	 * 处理服务器内部异常
	 *
	 * <p>对应 HTTP 状态码 500 Internal Server Error，记录错误日志并返回错误信息。</p>
	 *
	 * @param e 服务器内部异常
	 * @return 包含错误信息的 ApiResponse
	 */
	@ExceptionHandler(InternalServerException.class)
	@ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
	public ApiResponse<Object> handleInternalServerException(InternalServerException e) {
		log.error("Internal server error: {}", e.getMessage(), e);
		return ApiResponse.error(e.getMessage());
	}

	/**
	 * 处理未捕获的通用异常
	 *
	 * <p>对应 HTTP 状态码 500 Internal Server Error，记录错误日志并返回通用错误提示。</p>
	 *
	 * @param e 未捕获的异常
	 * @return 包含通用错误提示的 ApiResponse
	 */
	@ExceptionHandler(Exception.class)
	@ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
	public ApiResponse<Object> handleGenericException(Exception e) {
		log.error("Unexpected error: {}", e.getMessage(), e);
		return ApiResponse.error("服务器内部错误");
	}

}
