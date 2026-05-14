/*
 * Copyright 2026 the original author or authors.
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
package com.alibaba.cloud.ai.dataagent.service.knowledge;

import com.alibaba.cloud.ai.dataagent.enums.SplitterType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 文本分片器工厂类
 *
 * 模块职责：根据前端传入的分片类型字符串，动态获取对应的文本分片器实例。
 *          文本分片是大语言模型（LLM）处理长文本的关键步骤，因为大多数LLM有token数量限制。
 *
 * 依赖关系：依赖Spring容器自动注入所有TextSplitter实现类，通过Map<String, TextSplitter>进行管理
 *
 * 实现思路：采用策略模式，将不同的分片算法封装为独立的TextSplitter实现，
 *          通过工厂模式根据类型动态选择合适的分片器。
 *
 * 支持的分片类型：
 * - token: 按token数量分片（适合需要精确控制token数量的场景）
 * - recursive: 递归字符分片（通用场景，优先尝试按段落、句子、字符分割）
 * - sentence: 按句子分片（保持句子完整性）
 * - semantic: 语义分片（基于语义相似度进行分割，保持语义完整性）
 * - paragraph: 按段落分片（保持段落结构）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TextSplitterFactory {

	/**
	 * 分片器映射表，key为分片类型字符串，value为对应的TextSplitter实现实例
	 * Spring会自动将所有实现了TextSplitter接口的Bean注入到这个Map中，key为Bean名称
	 */
	private final Map<String, TextSplitter> splitterMap;

	/**
	 * 根据分片类型获取对应的分片器实例
	 *
	 * @param type 前端传入的分片类型字符串，如"token"、"recursive"、"sentence"等
	 * @return 对应的TextSplitter实例，如果type无效则返回默认的token分片器
	 */
	public TextSplitter getSplitter(String type) {
		// 尝试从映射表中获取匹配的分片器
		TextSplitter splitter = splitterMap.get(type);

		// 如果未找到匹配的分片器，记录警告日志并使用默认的token分片器
		if (splitter == null) {
			log.warn("Splitter type '{}' not found, falling back to default 'token'", type);
			return splitterMap.get(SplitterType.TOKEN.getValue());
		}

		return splitter;
	}

}