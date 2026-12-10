package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
class LoginService {
	private final AuthenticationManager authenticationManager;
	private final AccessTokenService accessTokens;
	private final LoginRateLimit rateLimit;
	private final Validator validator;

	LoginService(AuthenticationManager authenticationManager, AccessTokenService accessTokens,
			LoginRateLimit rateLimit, Validator validator) {
		this.authenticationManager = authenticationManager;
		this.accessTokens = accessTokens;
		this.rateLimit = rateLimit;
		this.validator = validator;
	}

	LoginResponse login(LoginRequest request) {
		if (request == null) {
			throw ApiException.invalid("Provide login credentials.");
		}
		var violations = validator.validate(request);
		if (!violations.isEmpty()) {
			throw new ConstraintViolationException(violations);
		}
		var credentials = UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password());
		var authentication = rateLimit.authenticate(request.email(), () -> authenticationManager.authenticate(credentials));
		var principal = (FastPayPrincipal) authentication.getPrincipal();
		return accessTokens.issue(principal.userId());
	}
}
