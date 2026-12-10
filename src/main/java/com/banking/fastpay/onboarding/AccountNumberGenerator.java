package com.banking.fastpay.onboarding;

import java.security.SecureRandom;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class AccountNumberGenerator {
	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
	private static final Pattern FORMAT = Pattern.compile("[" + ALPHABET + "]{12}");
	private final SecureRandom random = new SecureRandom();

	public static boolean isValid(String number) {
		return number != null && FORMAT.matcher(number).matches();
	}

	public String generate() {
		var number = new StringBuilder(12);
		for (int index = 0; index < 12; index++) {
			number.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return number.toString();
	}
}
