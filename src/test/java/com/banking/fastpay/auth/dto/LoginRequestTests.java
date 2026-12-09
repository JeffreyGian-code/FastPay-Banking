package com.banking.fastpay.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

class LoginRequestTests {
	private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATORS.close();
	}

	@Test
	void appliesRegistrationEmailNormalizationAndPreservesThePassword() {
		String email = "\u2003 Invoice@EXAMPLE.COM \u2003";
		String password = " PassWord1 ";
		var request = new LoginRequest(email, password);

		assertThat(request.email()).isEqualTo("invoice@example.com").isEqualTo(new RegisterRequest(email, "", "").email());
		assertThat(request.password()).isEqualTo(password);
		assertThat(request.toString()).doesNotContain(password);
		assertThat(VALIDATORS.getValidator().validate(request)).isEmpty();
	}

	@Test
	void acceptsPasswordsWithinBcryptLimitWithoutApplyingRegistrationComplexityRules() {
		for (String password : new String[] {"x", " ", "\u00e9".repeat(36)}) {
			assertThat(VALIDATORS.getValidator().validate(new LoginRequest("user@example.com", password))).isEmpty();
		}
	}

	@ParameterizedTest
	@MethodSource("invalidCredentials")
	void rejectsInvalidInput(String email, String password, String violation) {
		assertThat(VALIDATORS.getValidator().validate(new LoginRequest(email, password)))
				.anySatisfy(error -> assertThat(error.getPropertyPath().toString()).isEqualTo(violation));
	}

	static Stream<Arguments> invalidCredentials() {
		return Stream.of(
				Arguments.of(null, "password", "email"),
				Arguments.of("   ", "password", "email"),
				Arguments.of("invalid-email", "password", "email"),
				Arguments.of("a@" + "x.".repeat(125) + "com", "password", "email"),
				Arguments.of("user@example.com", null, "password"),
				Arguments.of("user@example.com", "", "password"),
				Arguments.of("user@example.com", "\u00e9".repeat(36) + "x", "passwordWithinBcryptLimit"));
	}
}
