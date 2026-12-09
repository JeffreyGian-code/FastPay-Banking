package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginServiceTests {
	private static final String EMAIL = "user@example.com";
	private static final String PASSWORD = " Abcd12 ";

	@Mock(mockMaker = MockMakers.PROXY)
	private UserRepository users;

	@Mock(mockMaker = MockMakers.SUBCLASS)
	private AccessTokenService tokens;

	private LoginService loginService;

	@BeforeEach
	void configureAuthentication() {
		var security = new AuthSecurityConfiguration();
		loginService = new LoginService(security.authenticationManager(users, security.passwordEncoder()), tokens);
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
