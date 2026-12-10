package com.banking.fastpay.auth.dto;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

final class CredentialInput {
	private CredentialInput() {
	}

	static String normalizeEmail(String email) {
		return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
	}

	static String text(JsonNode node) {
		return node != null && node.isString() ? node.stringValue() : null;
	}

	static boolean fitsBcrypt(String password) {
		return password == null || (password.length() <= 72
				&& password.getBytes(StandardCharsets.UTF_8).length <= 72);
	}
}
