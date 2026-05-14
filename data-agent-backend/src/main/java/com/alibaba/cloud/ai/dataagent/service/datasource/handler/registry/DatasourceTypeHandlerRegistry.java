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
package com.alibaba.cloud.ai.dataagent.service.datasource.handler.registry;

import com.alibaba.cloud.ai.dataagent.service.datasource.handler.DatasourceTypeHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据源类型处理器注册表
 *
 * <p>维护所有已注册的 {@link DatasourceTypeHandler} 处理器实例，
 * 提供按类型名称查找处理器的能力。内部使用 {@link ConcurrentHashMap} 保证线程安全。</p>
 *
 * <p>在项目中的位置：datasource.handler.registry 包下，由 Spring 容器自动管理</p>
 *
 * <p>工作原理：
 * <ul>
 *   <li>构造函数接收所有 DatasourceTypeHandler Bean 的列表，并自动注册</li>
 *   <li>注册时将类型名称规范化（小写 + 去空格），实现大小写不敏感的匹配</li>
 *   <li>查找时也执行相同的规范化操作，确保匹配的一致性</li>
 * </ul>
 * </p>
 *
 * @author DataAgent Team
 */
@Component
public class DatasourceTypeHandlerRegistry {

	/**
	 * 处理器映射表：key 为规范化的类型名称，value 为对应的处理器实例
	 * 使用 ConcurrentHashMap 保证多线程环境下的安全性
	 */
	private final Map<String, DatasourceTypeHandler> handlerMap = new ConcurrentHashMap<>();

	/**
	 * 构造函数：自动注册所有传入的数据源类型处理器
	 *
	 * <p>由 Spring 自动注入所有 DatasourceTypeHandler 的实现类列表。</p>
	 *
	 * @param handlers 所有数据源类型处理器列表
	 */
	public DatasourceTypeHandlerRegistry(List<DatasourceTypeHandler> handlers) {
		handlers.forEach(this::register);
	}

	/**
	 * 注册一个数据源类型处理器
	 *
	 * <p>将处理器的类型名称规范化后存入映射表，确保后续查找时的一致性。</p>
	 *
	 * @param handler 要注册的数据源类型处理器
	 */
	public void register(DatasourceTypeHandler handler) {
		handlerMap.put(normalizeType(handler.typeName()), handler);
	}

	/**
	 * 检查指定类型是否已注册
	 *
	 * @param type 数据源类型名称
	 * @return true 如果该类型已注册
	 */
	public boolean isRegistered(String type) {
		return handlerMap.containsKey(normalizeType(type));
	}

	/**
	 * 获取指定类型的数据源处理器，如果不存在则抛出异常
	 *
	 * <p>如果传入的类型为空白字符串或处理器未注册，会抛出相应的运行时异常。</p>
	 *
	 * @param type 数据源类型名称
	 * @return 对应的数据源类型处理器
	 * @throws IllegalArgumentException  如果 type 为空白字符串
	 * @throws IllegalStateException    如果 type 对应的处理器未注册
	 */
	public DatasourceTypeHandler getRequired(String type) {
		if (!StringUtils.hasText(type)) {
			throw new IllegalArgumentException("Datasource type cannot be blank");
		}
		DatasourceTypeHandler handler = handlerMap.get(normalizeType(type));
		if (handler == null) {
			throw new IllegalStateException("Unsupported datasource type: " + type);
		}
		return handler;
	}

	/**
	 * 规范化数据源类型名称
	 *
	 * <p>将类型名称转为小写并去除首尾空格，保证注册和查找时的一致性。</p>
	 *
	 * @param type 原始类型名称
	 * @return 规范化后的类型名称，如果输入为空白则返回空字符串
	 */
	private String normalizeType(String type) {
		if (!StringUtils.hasText(type)) {
			return "";
		}
		return type.trim().toLowerCase(Locale.ROOT);
	}

}
