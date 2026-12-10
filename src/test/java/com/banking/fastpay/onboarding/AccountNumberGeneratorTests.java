package com.banking.fastpay.onboarding;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountNumberGeneratorTests {
	static final String FORMAT = "[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{12}";

	@Test
	void repeatedlyGeneratesTwelveAllowedCharactersWithoutAmbiguousCharacters() {
		var generator = new AccountNumberGenerator();
		for (int attempt = 0; attempt < 1_000; attempt++) {
			assertThat(generator.generate()).hasSize(12).matches(FORMAT)
					.doesNotContain("I", "L", "O", "0", "1");
		}
	}
}
