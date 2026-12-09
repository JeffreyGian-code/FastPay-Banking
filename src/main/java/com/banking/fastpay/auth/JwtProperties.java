package com.banking.fastpay.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("fastpay.jwt")
record JwtProperties(@NotBlank String issuer, @NotBlank String audience, @NotNull Duration lifetime) {
	JwtProperties {
		if (lifetime != null && (lifetime.getSeconds() < 1 || lifetime.getNano() != 0)) {
			throw new IllegalArgumentException("JWT lifetime must be a positive whole number of seconds.");
		}
	}
}
