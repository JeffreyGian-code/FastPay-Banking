package com.banking.fastpay.auth;

import java.util.List;

final class FastPayPrincipal extends org.springframework.security.core.userdetails.User {
	private final long userId;

	FastPayPrincipal(User user) {
		super(user.email(), user.passwordHash(), List.of());
		this.userId = user.id();
	}

	long userId() {
		return userId;
	}
}
