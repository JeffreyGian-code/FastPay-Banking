package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.LOCAL_DATE_TIME;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTests {
	private static final String EMAIL = "asha@example.com";
	private static final String PASSWORD = "Abcd12";
	private static final String HASH = "test bcrypt hash";
	private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();

	@Mock(mockMaker = MockMakers.PROXY)
	private UserRepository users;

	@Mock(mockMaker = MockMakers.PROXY)
	private PasswordEncoder passwordEncoder;

	private AuthService authService;

	@BeforeEach
	void createService() {
		authService = new AuthService(users, passwordEncoder, VALIDATORS.getValidator());
	}

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATORS.close();
	}

	@Test
	void rejectsMismatchedPasswordsBeforeLookupEncodingOrSaving() {
		var request = new RegisterRequest(EMAIL, PASSWORD, "Efgh34");

		assertThatThrownBy(() -> authService.register(request))
				.isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining("Passwords do not match.");
		verifyNoInteractions(users, passwordEncoder);
	}

	@ParameterizedTest
	@MethodSource("invalidRequests")
	void appliesTheSharedValidationRulesBeforeLookupEncodingOrSaving(RegisterRequest request, String message) {
		assertThatThrownBy(() -> authService.register(request))
				.isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining(message);
		verifyNoInteractions(users, passwordEncoder);
	}

	static Stream<Arguments> invalidRequests() {
		String fiveCodePoints = "Abc\ud801\udc28!";
		String overBcryptLimit = "Abcd" + "\u00e9".repeat(34) + "1";
		return Stream.of(
				Arguments.of(new RegisterRequest("invalid-email", PASSWORD, PASSWORD), "Enter a valid email address."),
				Arguments.of(new RegisterRequest(EMAIL, fiveCodePoints, fiveCodePoints),
						"Password must be at least 6 characters long."),
				Arguments.of(new RegisterRequest(EMAIL, overBcryptLimit, overBcryptLimit),
						"Password must be at most 72 bytes in UTF-8."));
	}

	@Test
	void rejectsANullRequestBeforeLookupEncodingOrSaving() {
		assertThatThrownBy(() -> authService.register(null)).isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(users, passwordEncoder);
	}

	@Test
	void savesOnlyTheNormalizedEmailEncodedPasswordAndUtcTime() {
		var request = request();
		when(passwordEncoder.encode(PASSWORD)).thenReturn(HASH);
		var before = LocalDateTime.now(ZoneOffset.UTC);

		var result = authService.register(request);
		var after = LocalDateTime.now(ZoneOffset.UTC);

		assertThat(result).isEqualTo(AuthService.RegistrationResult.COMPLETED);
		var savedUser = ArgumentCaptor.forClass(User.class);
		var calls = inOrder(users, passwordEncoder);
		calls.verify(users).existsByEmail(EMAIL);
		calls.verify(passwordEncoder).encode(PASSWORD);
		calls.verify(users).save(savedUser.capture());
		calls.verifyNoMoreInteractions();
		assertThat(savedUser.getValue())
				.usingRecursiveComparison().ignoringFields("createdAt")
				.isEqualTo(new User(EMAIL, HASH, null));
		assertThat(savedUser.getValue()).extracting("createdAt").asInstanceOf(LOCAL_DATE_TIME).isBetween(before, after);
	}

	@Test
	void rejectsAnExistingNormalizedEmailBeforeEncodingOrSaving() {
		when(users.existsByEmail(EMAIL)).thenReturn(true);

		var result = authService.register(request());

		assertThat(result).isEqualTo(AuthService.RegistrationResult.ALREADY_REGISTERED);
		verifyNoInteractions(passwordEncoder);
		verify(users).existsByEmail(EMAIL);
		verifyNoMoreInteractions(users);
	}

	@Test
	void propagatesADuplicateLookupFailureWithoutEncodingOrSaving() {
		var failure = new DataAccessResourceFailureException("Lookup failed");
		when(users.existsByEmail(EMAIL)).thenThrow(failure);

		assertThatThrownBy(() -> authService.register(request())).isSameAs(failure);

		verifyNoInteractions(passwordEncoder);
		verify(users).existsByEmail(EMAIL);
		verifyNoMoreInteractions(users);
	}

	@Test
	void neverSavesWhenPasswordEncodingFails() {
		var failure = new IllegalArgumentException("Encoding failed");
		when(passwordEncoder.encode(PASSWORD)).thenThrow(failure);

		assertThatThrownBy(() -> authService.register(request())).isSameAs(failure);

		verify(users).existsByEmail(EMAIL);
		verifyNoMoreInteractions(users);
	}

	@Test
	void reportsADuplicateWhenAnotherRequestInsertsTheEmailFirst() {
		when(users.existsByEmail(EMAIL)).thenReturn(false, true);
		when(passwordEncoder.encode(PASSWORD)).thenReturn(HASH);
		when(users.save(any(User.class))).thenThrow(new DataIntegrityViolationException("Duplicate email"));

		var result = authService.register(request());

		assertThat(result).isEqualTo(AuthService.RegistrationResult.ALREADY_REGISTERED);
		var calls = inOrder(users);
		calls.verify(users).existsByEmail(EMAIL);
		calls.verify(users).save(any(User.class));
		calls.verify(users).existsByEmail(EMAIL);
		calls.verifyNoMoreInteractions();
	}

	@Test
	void propagatesIntegrityFailuresUnrelatedToADuplicateEmail() {
		var failure = new DataIntegrityViolationException("Insert rejected");
		when(passwordEncoder.encode(PASSWORD)).thenReturn(HASH);
		when(users.save(any(User.class))).thenThrow(failure);

		assertThatThrownBy(() -> authService.register(request())).isSameAs(failure);
	}

	@Test
	void propagatesDatabaseWriteFailuresWithoutReportingSuccess() {
		var failure = new DataAccessResourceFailureException("Write failed");
		when(passwordEncoder.encode(PASSWORD)).thenReturn(HASH);
		when(users.save(any(User.class))).thenThrow(failure);

		assertThatThrownBy(() -> authService.register(request())).isSameAs(failure);
	}

	private RegisterRequest request() {
		return new RegisterRequest(" ASHA@Example.COM ", PASSWORD, PASSWORD);
	}
}
