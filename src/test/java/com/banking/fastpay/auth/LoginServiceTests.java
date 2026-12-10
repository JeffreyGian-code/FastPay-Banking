package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginServiceTests {
	private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
	private static final String EMAIL = "user@example.com";
	private static final String PASSWORD = " Abcd12 ";

	@Mock(mockMaker = MockMakers.PROXY)
	private UserRepository users;

	@Mock(mockMaker = MockMakers.SUBCLASS)
	private AccessTokenService tokens;

	private LoginService loginService;

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATORS.close();
	}

	@BeforeEach
	void configureAuthentication() {
		var security = new AuthSecurityConfiguration();
		var limit = new LoginRateLimit(5, 30, 100, Duration.ofMinutes(1), System::nanoTime);
		loginService = new LoginService(security.authenticationManager(users, security.passwordEncoder()), tokens,
				limit, VALIDATORS.getValidator());
	}

	@Test
	void directLoginRejectsInvalidCredentialsBeforeLookingUpAUser() {
		assertThatThrownBy(() -> loginService.login(new LoginRequest("invalid", PASSWORD)))
				.isInstanceOf(ConstraintViolationException.class);
		assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, "é".repeat(37))))
				.isInstanceOf(ConstraintViolationException.class);
		verifyNoInteractions(users, tokens);
	}

	@Test
	void knownAndUnknownUsersAreThrottledBeforeCredentialLookupOrVerification() {
		stubRegisteredUser();
		String unknown = "unknown@example.com";
		when(users.findByEmail(unknown)).thenReturn(Optional.empty());
		for (String email : new String[] {EMAIL, unknown}) {
			for (int attempt = 0; attempt < 5; attempt++) {
				assertThatThrownBy(() -> loginService.login(new LoginRequest(email, "incorrect")))
						.isInstanceOf(BadCredentialsException.class);
			}
			assertThatThrownBy(() -> loginService.login(new LoginRequest(" " + email.toUpperCase(Locale.ROOT),
					PASSWORD))).isInstanceOfSatisfying(ApiException.class,
							error -> assertThat(error.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
			verify(users, times(5)).findByEmail(email);
		}
		verifyNoInteractions(tokens);
	}

	@Test
	void successfulLoginClearsTheFailureCounter() {
		stubRegisteredUser();
		when(tokens.issue(42L)).thenReturn(new LoginResponse("test-token", "Bearer", 900));
		for (int attempt = 0; attempt < 4; attempt++) {
			assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, "incorrect")))
					.isInstanceOf(BadCredentialsException.class);
		}
		loginService.login(new LoginRequest(EMAIL, PASSWORD));
		clearInvocations(users);
		for (int attempt = 0; attempt < 5; attempt++) {
			assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, "incorrect")))
					.isInstanceOf(BadCredentialsException.class);
		}
		verify(users, times(5)).findByEmail(EMAIL);
	}

	@Test
	void issuesATokenForTheAuthenticatedUserIdAfterLookup() {
		stubRegisteredUser();
		var response = new LoginResponse("test-token", "Bearer", 900);
		when(tokens.issue(42L)).thenReturn(response);

		assertThat(loginService.login(new LoginRequest(" User@EXAMPLE.COM ", PASSWORD))).isSameAs(response);
		var calls = inOrder(users, tokens);
		calls.verify(users).findByEmail(EMAIL);
		calls.verify(tokens).issue(42L);
		calls.verifyNoMoreInteractions();
	}

	@Test
	void rejectsIncorrectPasswordsAndUnknownEmailsWithoutIssuingTokens() {
		stubRegisteredUser();
		when(users.findByEmail("unknown@example.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, PASSWORD.strip())))
				.isInstanceOf(BadCredentialsException.class);
		assertThatThrownBy(() -> loginService.login(new LoginRequest("unknown@example.com", PASSWORD)))
				.isInstanceOf(BadCredentialsException.class);
		verifyNoInteractions(tokens);
	}

	@Test
	void neverIssuesATokenWhenCredentialLookupFails() {
		var failure = new DataAccessResourceFailureException("Lookup failed");
		when(users.findByEmail(EMAIL)).thenThrow(failure);

		assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, PASSWORD)))
				.isInstanceOf(InternalAuthenticationServiceException.class).hasCause(failure);
		verifyNoInteractions(tokens);
	}

	@Test
	void propagatesTokenGenerationFailure() {
		stubRegisteredUser();
		var failure = new JwtEncodingException("Signing failed");
		when(tokens.issue(42L)).thenThrow(failure);

		assertThatThrownBy(() -> loginService.login(new LoginRequest(EMAIL, PASSWORD))).isSameAs(failure);
	}

	private void stubRegisteredUser() {
		var user = new User(EMAIL, new AuthSecurityConfiguration().passwordEncoder().encode(PASSWORD), null);
		ReflectionTestUtils.setField(user, "id", 42L);
		when(users.findByEmail(EMAIL)).thenReturn(Optional.of(user));
	}
}
