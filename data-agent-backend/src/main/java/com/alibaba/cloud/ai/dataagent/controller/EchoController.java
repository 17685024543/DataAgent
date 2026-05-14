/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.alibaba.cloud.ai.dataagent.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Echo 控制器
 *
 * <p>提供简单的回声/心跳检测端点，用于验证服务是否正常运行。</p>
 *
 * <p>请求路径前缀: {@code /echo}</p>
 *
 * @author yingzi
 * @since 2025/9/16
 */
@RestController
@RequestMapping("/echo")
public class EchoController {

	/**
	 * 心跳检测接口
	 *
	 * <p>用于验证服务是否正常可达，返回固定字符串 "ok"。</p>
	 *
	 * @return 字符串 "ok"
	 */
	@GetMapping("ok")
	public String ok() {
		return "ok";
	}

}
