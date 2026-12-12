package com.banking.fastpay;

import com.zaxxer.hikari.HikariDataSource;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

class DataSourceConfigurationTests {
	private final ApplicationContextRunner context = new ApplicationContextRunner()
			.withInitializer(new ConfigDataApplicationContextInitializer())
			.withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
			.withUserConfiguration(DataSourceConfiguration.class);

	@Test
	void rejectsMissingLocalPasswordBeforeTryingToConnect() {
		context.withPropertyValues("MYSQL_PASSWORD=").run(app -> {
			assertThat(app).hasFailed();
			assertThat(app.getStartupFailure()).hasRootCauseMessage(
					"Set SPRING_DATASOURCE_PASSWORD (or MYSQL_PASSWORD for local development).");
		});
	}

	@Test
	void usesTheLocalMysqlSettingsInTheDefaultProfile() {
		context.withPropertyValues("MYSQL_PORT=3310", "MYSQL_DATABASE=local_db", "MYSQL_USER=local_user",
						"MYSQL_PASSWORD=local-test-input")
				.run(app -> {
					assertThat(app).hasNotFailed();
					var dataSource = app.getBean(HikariDataSource.class);
					assertThat(dataSource.getJdbcUrl()).isEqualTo("jdbc:mysql://127.0.0.1:3310/local_db");
					assertThat(dataSource.getUsername()).isEqualTo("local_user");
				});
	}

	@Test
	void standardEnvironmentOverridesAllLocalConnectionSettings() {
		context.withPropertyValues("MYSQL_PORT=3310", "MYSQL_DATABASE=local_db", "MYSQL_USER=local_user",
						"MYSQL_PASSWORD=")
				.withInitializer(app -> app.getEnvironment().getPropertySources().addFirst(
						new SystemEnvironmentPropertySource("explicit-datasource", Map.of(
								"SPRING_DATASOURCE_URL", "jdbc:mysql://mysql:3306/explicit_db",
								"SPRING_DATASOURCE_USERNAME", "explicit_user",
								"SPRING_DATASOURCE_PASSWORD", "explicit-test-input"))))
				.run(app -> {
					assertThat(app).hasNotFailed();
					var dataSource = app.getBean(HikariDataSource.class);
					assertThat(dataSource.getJdbcUrl()).isEqualTo("jdbc:mysql://mysql:3306/explicit_db");
					assertThat(dataSource.getUsername()).isEqualTo("explicit_user");
				});
	}

	@Test
	void productionRequiresAnExplicitUsernameEvenWhenLocalSettingsExist() {
		context.withPropertyValues("spring.profiles.active=dev,prod", "MYSQL_USER=local_user",
						"MYSQL_PASSWORD=local-test-input", "spring.datasource.url=jdbc:mysql://db:3306/fastpay")
				.run(app -> {
					assertThat(app).hasFailed();
					assertThat(app.getStartupFailure()).hasRootCauseMessage(
							"Set SPRING_DATASOURCE_USERNAME (or MYSQL_USER for local development).");
				});
	}
}
