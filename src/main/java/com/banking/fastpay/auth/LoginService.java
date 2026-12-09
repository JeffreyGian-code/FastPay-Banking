package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
class LoginService {
	private final AuthenticationManager authenticationManager;
	private final AccessTokenService accessTokens;

	LoginService(AuthenticationManager authenticationManager, AccessTokenService accessTokens) {
		this.authenticationManager = authenticationManager;
		this.accessTokens = accessTokens;
	}

	LoginResponse login(LoginRequest request) {
		var credentials = UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password());
		var authentication = authenticationManager.authenticate(credentials);
		var principal = (FastPayPrincipal) authentication.getPrincipal();
		return accessTokens.issue(principal.userId());
	}
}
