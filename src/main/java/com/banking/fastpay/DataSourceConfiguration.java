package com.banking.fastpay;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
class DataSourceConfiguration {
	@Bean
	static BeanPostProcessor requireDataSourceCredentials() {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				if (bean instanceof JdbcConnectionDetails details) {
					if (!StringUtils.hasText(details.getUsername())) {
						throw new IllegalStateException("Set SPRING_DATASOURCE_USERNAME (or MYSQL_USER for local development).");
					}
					if (!StringUtils.hasText(details.getPassword())) {
						throw new IllegalStateException("Set SPRING_DATASOURCE_PASSWORD (or MYSQL_PASSWORD for local development).");
					}
				}
				return bean;
			}
		};
	}
}
