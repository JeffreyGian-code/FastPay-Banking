package com.banking.fastpay.auth.dto;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class CredentialInput {
	private CredentialInput() {
	}

	static String normalizeEmail(String email) {
		return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
	}

	static boolean fitsBcrypt(String password) {
		return password == null || (password.length() <= 72
				&& password.getBytes(StandardCharsets.UTF_8).length <= 72);
	}
}
