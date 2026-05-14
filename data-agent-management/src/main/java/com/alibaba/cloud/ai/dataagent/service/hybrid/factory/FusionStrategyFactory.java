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
package com.alibaba.cloud.ai.dataagent.service.hybrid.factory;

import com.alibaba.cloud.ai.dataagent.constant.Constant;
import com.alibaba.cloud.ai.dataagent.service.hybrid.fusion.FusionStrategy;
import com.alibaba.cloud.ai.dataagent.service.hybrid.fusion.impl.RrfFusionStrategy;
import com.alibaba.cloud.ai.dataagent.service.hybrid.fusion.impl.WeightedAverageStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 融合策略工厂类（Fusion Strategy Factory）。
 * <p>
 * 根据配置文件中的 {@code fusion-strategy} 属性值，创建对应的 {@link FusionStrategy} 实现类实例。
 * 支持的融合策略包括 RRF（Reciprocal Rank Fusion）和加权平均策略。
 * <p>
 * 在项目中的位置：由 Spring 容器管理，作为 {@link FactoryBean} 在应用启动时装配
 * {@link FusionStrategy} 单例 Bean。被 {@link com.alibaba.cloud.ai.dataagent.service.hybrid.retrieval.AbstractHybridRetrievalStrategy}
 * 用于对多路检索结果进行融合排序。
 *
 * @author vlsmb
 * @since 2025/10/30
 */
@Slf4j
@Component
public class FusionStrategyFactory implements FactoryBean<FusionStrategy> {

	/**
	 * 融合策略类型配置值，从配置文件中读取。
	 * 支持的值：{@code "rrf"}（RRF 融合）或 {@code "weighted"}（加权平均融合）。
	 */
	@Value("${" + Constant.PROJECT_PROPERTIES_PREFIX + ".fusion-strategy:rrf}")
	private String fusionStrategyType;

	/**
	 * 根据配置创建对应的融合策略实现。
	 * <p>
	 * 支持的融合策略类型：
	 * <ul>
	 *   <li>{@code "rrf"} - {@link RrfFusionStrategy}：基于倒数排名的融合算法</li>
	 *   <li>{@code "weighted"} - {@link WeightedAverageStrategy}：基于加权平均的融合算法（暂未实现）</li>
	 * </ul>
	 * 如果配置了未知类型，默认回退到 RRF 策略。
	 *
	 * @return 对应的 FusionStrategy 实现实例
	 */
	@Override
	public FusionStrategy getObject() throws Exception {
		log.info("Creating FusionStrategy with type: {}", fusionStrategyType);

		return switch (fusionStrategyType.toLowerCase()) {
			case "rrf" -> {
				log.info("Creating RrfFusionStrategy instance");
				yield new RrfFusionStrategy();
			}
			case "weighted" -> {
				log.info("Creating WeightedAverageStrategy instance");
				yield new WeightedAverageStrategy();
			}
			default -> {
				// 如果配置了未知类型，默认回退到 RRF 融合策略
				log.warn("Unknown fusion strategy type: {}, falling back to RrfFusionStrategy", fusionStrategyType);
				yield new RrfFusionStrategy();
			}
		};
	}

	/**
	 * 返回工厂生产的对象类型。
	 *
	 * @return FusionStrategy 接口类
	 */
	@Override
	public Class<?> getObjectType() {
		return FusionStrategy.class;
	}

	/**
	 * 设置为单例模式，确保全局使用同一融合策略实例。
	 *
	 * @return true
	 */
	@Override
	public boolean isSingleton() {
		return true;
	}

}
