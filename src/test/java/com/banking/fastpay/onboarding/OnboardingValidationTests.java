package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnboardingValidationTests {
	private static final JsonMapper JSON = JsonMapper.builder().build();
	static final String MPIN = "027819";
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 9);

	private OnboardingValidation validation() throws Exception {
		return new OnboardingValidation(new PostalDirectory(new ClassPathResource("postal/states.tsv"),
				new ClassPathResource("postal/fixture.tsv")));
	}

	static ObjectNode validPayload() {
		return JSON.createObjectNode()
				.put("firstName", "  आशा-Marie  ").put("lastName", "O’Neill").put("dateOfBirth", "2008-12-09")
				.put("gender", "FEMALE").put("occupation", "SELF_EMPLOYED").put("addressLine", "10 Example Road")
				.put("countryCode", "IN").put("stateCode", "DL").put("postalCode", "110001")
				.put("city", "Connaught Place SO").put("privacyAcknowledged", true)
				.put("policyVersion", PrivacyPolicy.CURRENT.version()).put("mpin", MPIN).put("confirmMpin", MPIN);
	}

	@Test
	void acceptsUnicodePunctuationAndLeadingZeroMpinOnEighteenthBirthday() throws Exception {
		var request = OnboardingRequest.fromJson(validPayload());
		var profile = validation().validate(request, TODAY);
		assertThat(profile.firstName()).isEqualTo("आशा-Marie");
		assertThat(profile.lastName()).isEqualTo("O’Neill");
		assertThat(profile.middleName()).isNull();
		assertThat(profile.dateOfBirth()).isEqualTo(LocalDate.of(2008, 12, 9));
		assertThat(request.mpin()).isEqualTo(MPIN);
		assertThat(request.analyticsConsent()).isFalse();
		assertThat(request.toString()).doesNotContain(MPIN, request.firstName(), request.addressLine());
	}

	@Test
	void acceptsOptionalMiddleNameFieldLimitsAndAnotherLocalityOnTheSamePin() throws Exception {
		var request = OnboardingRequest.fromJson(validPayload().put("middleName", " José de Li ")
				.put("firstName", "\u00a0".repeat(4096) + "É".repeat(100) + " ").put("addressLine", "a".repeat(255))
				.put("city", "New Delhi GPO").put("analyticsConsent", true));
		var profile = validation().validate(request, TODAY);
		assertThat(profile.firstName()).hasSize(100);
		assertThat(profile.addressLine()).hasSize(255);
		assertThat(profile.middleName()).isEqualTo("José de Li");
		assertThat(profile.city()).isEqualTo("New Delhi GPO");
		assertThat(request.analyticsConsent()).isTrue();
	}

	@ParameterizedTest
	@MethodSource("invalidFields")
	void rejectsInvalidFields(String field, String value, HttpStatus status) throws Exception {
		var validator = validation();
		var request = OnboardingRequest.fromJson(validPayload().put(field, value));
		assertThatThrownBy(() -> validator.validate(request, TODAY))
				.isInstanceOfSatisfying(ApiException.class, problem -> assertThat(problem.status()).isEqualTo(status));
	}

	static Stream<Arguments> invalidFields() {
		var badRequest = HttpStatus.BAD_REQUEST;
		var required = Stream.of("firstName", "lastName", "dateOfBirth", "gender", "occupation", "addressLine",
				"countryCode", "stateCode", "postalCode", "city", "policyVersion", "mpin", "confirmMpin")
				.map(field -> Arguments.of(field, null, badRequest));
		return Stream.concat(required, Stream.of(
				Arguments.of("firstName", "    ", badRequest), Arguments.of("middleName", "   ", badRequest),
				Arguments.of("lastName", "Name123", badRequest), Arguments.of("firstName", "A".repeat(101), badRequest),
				Arguments.of("middleName", "A".repeat(101), badRequest), Arguments.of("lastName", "A".repeat(101), badRequest),
				Arguments.of("addressLine", "\u00a0", badRequest), Arguments.of("addressLine", "A".repeat(256), badRequest),
				Arguments.of("dateOfBirth", "2026-12-10", badRequest), Arguments.of("dateOfBirth", "2009-02-29", badRequest),
				Arguments.of("dateOfBirth", "2008-12-10", HttpStatus.FORBIDDEN),
				Arguments.of("gender", "OTHER", badRequest), Arguments.of("occupation", "engineer", badRequest),
				Arguments.of("countryCode", "US", badRequest), Arguments.of("stateCode", "XX", badRequest),
				Arguments.of("stateCode", "MH", badRequest), Arguments.of("postalCode", "400001", badRequest),
				Arguments.of("postalCode", "000001", badRequest), Arguments.of("postalCode", "11001", badRequest),
				Arguments.of("postalCode", "999999", badRequest), Arguments.of("city", "Mumbai GPO", badRequest),
				Arguments.of("policyVersion", "old", HttpStatus.CONFLICT), Arguments.of("mpin", "12345", badRequest),
				Arguments.of("mpin", "1234567", badRequest), Arguments.of("mpin", "123x45", badRequest),
				Arguments.of("mpin", "०२७८१९", badRequest), Arguments.of("confirmMpin", "036745", badRequest)));
	}

	@Test
	void requiresAnExplicitPrivacyAcknowledgement() throws Exception {
		var validator = validation();
		var json = validPayload();
		json.remove("privacyAcknowledged");
		assertThatThrownBy(() -> validator.validate(OnboardingRequest.fromJson(json), TODAY))
				.isInstanceOfSatisfying(ApiException.class, problem ->
						assertThat(problem.status()).isEqualTo(HttpStatus.BAD_REQUEST));
	}

	@ParameterizedTest
	@org.junit.jupiter.params.provider.ValueSource(strings = {"000000", "777777", "012345", "654321", "789012", "210987"})
	void rejectsWeakMpins(String weakMpin) throws Exception {
		var validator = validation();
		var request = OnboardingRequest.fromJson(validPayload().put("mpin", weakMpin).put("confirmMpin", weakMpin));
		assertThatThrownBy(() -> validator.validate(request, TODAY)).hasMessageContaining("repeated or consecutive");
	}

	@Test
	void leapDayCustomerBecomesEligibleOnMarchFirstInANonLeapYear() throws Exception {
		var validator = validation();
		var request = OnboardingRequest.fromJson(validPayload().put("dateOfBirth", "2008-02-29"));
		assertThatThrownBy(() -> validator.validate(request, LocalDate.of(2026, 2, 28)))
				.isInstanceOfSatisfying(ApiException.class, problem ->
						assertThat(problem.status()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThat(validator.validate(request, LocalDate.of(2026, 3, 1)).dateOfBirth())
				.isEqualTo(LocalDate.of(2008, 2, 29));
	}
}
