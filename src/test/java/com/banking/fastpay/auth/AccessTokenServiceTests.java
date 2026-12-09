package com.banking.fastpay.auth;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenServiceTests {
	@Test
	void signsTheExpectedClaimsAndAdvertisesTheConfiguredLifetime() {
		var properties = new JwtProperties("https://issuer.example", "test-audience", Duration.ofSeconds(121));
		var configuration = new JwtConfiguration();
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		var secret = configuration.jwtSigningKey(Base64.getEncoder().encodeToString(key));
		var service = new AccessTokenService(configuration.jwtEncoder(secret), properties);
		var before = Instant.now().truncatedTo(ChronoUnit.SECONDS);

		var response = service.issue(42L);
		var jwt = configuration.jwtDecoder(secret, properties).decode(response.accessToken());

		assertThat(response.tokenType()).isEqualTo("Bearer");
		assertThat(response.expiresInSeconds()).isEqualTo(121);
		assertThat(response.toString()).doesNotContain(response.accessToken());
		assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
		assertThat(jwt.getSubject()).isEqualTo("42");
		assertThat(jwt.getClaimAsString("iss")).isEqualTo(properties.issuer());
		assertThat(jwt.getAudience()).containsExactly(properties.audience());
		assertThat(jwt.getIssuedAt()).isBetween(before, Instant.now());
		assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plus(properties.lifetime()));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "YQ==", "invalid!"})
	void rejectsMissingShortAndInvalidKeysWithoutReprintingTheValue(String key) {
		assertThatThrownBy(() -> new JwtConfiguration().jwtSigningKey(key))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageStartingWith("FASTPAY_JWT_SIGNING_KEY must")
				.hasNoCause();
	}
}
