package com.banking.fastpay.auth;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;

public final class AuthenticatedUser implements OAuth2AuthenticatedPrincipal {
	private final long userId;
	private final Map<String, Object> claims;

	AuthenticatedUser(long userId, Map<String, Object> claims) {
		this.userId = userId;
		this.claims = claims;
	}

	@Override
	public String getName() {
		return Long.toString(userId);
	}

	@Override
	public Map<String, Object> getAttributes() {
		return claims;
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of();
	}

	public long userId() {
		return userId;
	}

	public static AuthenticatedUser current() {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated()
				&& authentication.getPrincipal() instanceof AuthenticatedUser user) {
			return user;
		}
		throw new AuthenticationCredentialsNotFoundException("Authentication is required.");
	}
}
