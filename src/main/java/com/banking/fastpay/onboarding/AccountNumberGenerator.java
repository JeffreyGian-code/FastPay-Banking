package com.banking.fastpay.onboarding;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

@Component
class AccountNumberGenerator {
	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
	private final SecureRandom random = new SecureRandom();

	String generate() {
		var number = new StringBuilder(12);
		for (int index = 0; index < 12; index++) {
			number.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return number.toString();
	}
}
