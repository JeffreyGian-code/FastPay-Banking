package com.banking.fastpay.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RegisterRequestTests {
	private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
	private static final String EMAIL = "asha@example.com";
	private static final String PASSWORD = "Abcd12";

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATORS.close();
	}

	@Test
	void acceptsValidDataAndNormalizesEmail() {
		var request = new RegisterRequest(" \tASHA@Example.COM\n ", PASSWORD, PASSWORD);

		assertThat(request.email()).isEqualTo(EMAIL);
		assertThat(VALIDATORS.getValidator().validate(request)).isEmpty();
	}

	@Test
	void accepts254CharactersAndRejects255() {
		String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(61);

		assertThat(email).hasSize(254);
		assertThat(VALIDATORS.getValidator().validate(new RegisterRequest(email, PASSWORD, PASSWORD))).isEmpty();
		assertMessage(new RegisterRequest(email + "d", PASSWORD, PASSWORD),
				"Email must be at most 254 characters long.");
	}

	@ParameterizedTest
	@MethodSource("invalidFields")
	void rejectsInvalidFields(String email, String password, String confirmation, String message) {
		assertMessage(new RegisterRequest(email, password, confirmation), message);
	}

	static Stream<Arguments> invalidFields() {
		return Stream.of(
				Arguments.of(null, PASSWORD, PASSWORD, "Email is required."),
				Arguments.of("", PASSWORD, PASSWORD, "Email is required."),
				Arguments.of(" \t", PASSWORD, PASSWORD, "Email is required."),
				Arguments.of("asha.example.com", PASSWORD, PASSWORD, "Enter a valid email address."),
				Arguments.of("asha@@example.com", PASSWORD, PASSWORD, "Enter a valid email address."),
				Arguments.of(EMAIL, null, PASSWORD, "Password is required."),
				Arguments.of(EMAIL, "", PASSWORD, "Password is required."),
				Arguments.of(EMAIL, null, null, "Password is required."),
				Arguments.of(EMAIL, PASSWORD, null, "Confirm password is required."),
				Arguments.of(EMAIL, PASSWORD, "", "Confirm password is required."));
	}

	@ParameterizedTest
	@ValueSource(strings = {"email", "password", "confirmPassword"})
	void rejectsOmittedJsonFields(String field) {
		var mapper = JsonMapper.builder().build();
		var json = mapper.createObjectNode()
				.put("email", EMAIL).put("password", PASSWORD).put("confirmPassword", PASSWORD);
		json.remove(field);

		var request = mapper.treeToValue(json, RegisterRequest.class);

		assertThat(VALIDATORS.getValidator().validate(request))
				.anySatisfy(violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo(field));
	}

	@ParameterizedTest
	@CsvSource({
			"Abcd1, 'Password must be at least 6 characters long.'",
			"Abc123, 'Password must contain at least 4 letters, including an uppercase and a lowercase letter.'",
			"abcd12, 'Password must contain at least 4 letters, including an uppercase and a lowercase letter.'",
			"ABCD12, 'Password must contain at least 4 letters, including an uppercase and a lowercase letter.'",
			"123456, 'Password must contain at least 4 letters, including an uppercase and a lowercase letter.'",
			"'      ', 'Password must contain at least 4 letters, including an uppercase and a lowercase letter.'"
	})
	void rejectsPasswordsThatBreakLengthOrLetterRules(String password, String expectedMessage) {
		assertMessage(new RegisterRequest(EMAIL, password, password), expectedMessage);
	}

	@ParameterizedTest
	@MethodSource("validPasswordBoundaries")
	void acceptsPasswordsAtTheLengthBoundaries(String password) {
		assertThat(VALIDATORS.getValidator().validate(new RegisterRequest(EMAIL, password, password))).isEmpty();
	}

	static Stream<String> validPasswordBoundaries() {
		return Stream.of(PASSWORD, "Abcd" + "1".repeat(68), "Abcd" + "\u00e9".repeat(34),
				"\u00c9\u00e9\u00f1\u00f612", "Abc\ud801\udc28!1");
	}

	@ParameterizedTest
	@MethodSource("passwordsOver72Bytes")
	void rejectsPasswordsOver72Utf8Bytes(String password) {
		assertMessage(new RegisterRequest(EMAIL, password, password), "Password must be at most 72 bytes in UTF-8.");
	}

	static Stream<String> passwordsOver72Bytes() {
		return Stream.of("Abcd" + "1".repeat(69), "Abcd" + "\u00e9".repeat(34) + "1",
				"Abcd" + "\ud83d\ude00".repeat(18));
	}

	@ParameterizedTest
	@ValueSource(strings = {"AbCd12", "Abcd12 ", " Abcd12"})
	void confirmationMustMatchExactly(String confirmation) {
		assertMessage(new RegisterRequest(EMAIL, PASSWORD, confirmation), "Passwords do not match.");
	}

	@Test
	void rejectsFiveCodePointsEvenWhenPasswordHasSixUtf16Units() {
		String password = "Abc\ud801\udc28!";

		assertMessage(new RegisterRequest(EMAIL, password, password), "Password must be at least 6 characters long.");
	}

	@Test
	void requestStringRedactsBothPasswordFields() {
		var request = new RegisterRequest(EMAIL, PASSWORD, "DifferentConfirmation123");

		assertThat(request.toString()).isEqualTo("RegisterRequest[redacted]");
	}

	private void assertMessage(RegisterRequest request, String expectedMessage) {
		assertThat(VALIDATORS.getValidator().validate(request))
				.anySatisfy(violation -> assertThat(violation.getMessage()).isEqualTo(expectedMessage));
	}
}
