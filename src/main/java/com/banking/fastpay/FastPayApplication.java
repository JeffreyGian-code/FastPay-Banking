package com.banking.fastpay;

import com.banking.fastpay.banking.DevelopmentFunding;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class FastPayApplication {

	public static void main(String[] args) {
		var arguments = new DefaultApplicationArguments(args);
		if (!DevelopmentFunding.requested(arguments)) {
			SpringApplication.run(FastPayApplication.class, args);
			return;
		}
		var command = new SpringApplication(FastPayApplication.class);
		command.setWebApplicationType(WebApplicationType.NONE);
		try (var context = command.run(args)) {
			if (context.getBeanProvider(DevelopmentFunding.class).getIfAvailable() == null) {
				throw new IllegalStateException("Development funding is disabled for this environment.");
			}
		}
	}

}
