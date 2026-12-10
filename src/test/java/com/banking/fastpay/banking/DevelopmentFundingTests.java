package com.banking.fastpay.banking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DevelopmentFundingTests {
	private final ApplicationContextRunner context = new ApplicationContextRunner()
			.withBean(Payments.class, () -> mock(Payments.class))
			.withUserConfiguration(DevelopmentFunding.class);

	@Test
	void requiresBothExplicitEnablementAndADevelopmentProfile() {
		context.withPropertyValues("spring.profiles.active=dev").run(app -> assertThat(app).doesNotHaveBean(DevelopmentFunding.class));
		context.withPropertyValues("fastpay.banking.dev-funding.enabled=true")
				.run(app -> assertThat(app).doesNotHaveBean(DevelopmentFunding.class));
		context.withPropertyValues("spring.profiles.active=dev", "fastpay.banking.dev-funding.enabled=true")
				.run(app -> assertThat(app).hasSingleBean(DevelopmentFunding.class));
	}

	@Test
	void excludesProductionEvenWithDevelopmentProfileAndEnablement() {
		for (String production : new String[] {"prod", "production"}) {
			context.withPropertyValues("spring.profiles.active=dev," + production, "fastpay.banking.dev-funding.enabled=true")
					.run(app -> assertThat(app).doesNotHaveBean(DevelopmentFunding.class));
		}
	}
}
