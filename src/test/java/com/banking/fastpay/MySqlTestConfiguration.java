package com.banking.fastpay;

import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.mysql.MySQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class MySqlTestConfiguration {
	@Bean
	DynamicPropertyRegistrar securitySecretProperties() {
		var random = new SecureRandom();
		String signingKey = Base64.getEncoder().encodeToString(random.generateSeed(32));
		String pepper = Base64.getEncoder().encodeToString(random.generateSeed(32));
		return properties -> {
			properties.add("FASTPAY_JWT_SIGNING_KEY", () -> signingKey);
			properties.add("FASTPAY_MPIN_PEPPER", () -> pepper);
		};
	}

	@Bean
	@ServiceConnection
	MySQLContainer mysql() {
		return new MySQLContainer("mysql:8.4").withDatabaseName("fastpay_test")
				.withCommand("--log-bin-trust-function-creators=1");
	}
}
