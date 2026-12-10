package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("(dev | test) & !prod & !production")
@ConditionalOnProperty(name = "fastpay.banking.dev-funding.enabled", havingValue = "true")
@ConditionalOnNotWebApplication
public class DevelopmentFunding implements ApplicationRunner {
	private static final Logger AUDIT = LoggerFactory.getLogger("fastpay.banking.audit");
	private final Payments payments;

	DevelopmentFunding(Payments payments) {
		this.payments = payments;
	}

	public static boolean requested(ApplicationArguments arguments) {
		return arguments.containsOption("fund-account") || arguments.containsOption("fund-amount")
				|| arguments.containsOption("fund-key");
	}

	@Override
	public void run(ApplicationArguments arguments) {
		try {
			payments.fund(option(arguments, "fund-account"), option(arguments, "fund-amount"),
					option(arguments, "fund-key"));
		} catch (ApiException rejected) {
			AUDIT.atWarn().addKeyValue("event", "development_funding").addKeyValue("outcome", "rejected")
					.addKeyValue("status", rejected.status().value()).log("Funding request rejected");
			throw new IllegalStateException(rejected.getMessage());
		} catch (RuntimeException failure) {
			AUDIT.atError().addKeyValue("event", "development_funding").addKeyValue("outcome", "failure")
					.addKeyValue("failureType", failure.getClass().getSimpleName()).log("Funding request failed");
			throw new IllegalStateException("The funding request could not be completed. Retry with the same funding key.");
		}
	}

	private static String option(ApplicationArguments arguments, String name) {
		var values = arguments.getOptionValues(name);
		if (values == null || values.size() != 1) {
			throw ApiException.invalid("Supply one --fund-account, --fund-amount and --fund-key option.");
		}
		return values.getFirst();
	}
}
