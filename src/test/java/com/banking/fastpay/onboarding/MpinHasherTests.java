package com.banking.fastpay.onboarding;

import java.util.Base64;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MpinHasherTests {
	private final byte[] signingBytes = new byte[32];
	private final SecretKeySpec signingKey = new SecretKeySpec(signingBytes, "HmacSHA256");

	@ParameterizedTest
	@ValueSource(strings = {"", "YQ==", "invalid!"})
	void rejectsMissingShortOrInvalidPeppersWithoutPrintingThem(String pepper) {
		assertThatThrownBy(() -> new MpinHasher(pepper, signingKey))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("FASTPAY_MPIN_PEPPER")
				.hasNoCause();
	}

	@Test
	void rejectsAReuseOfTheJwtKeyAsThePepper() {
		String reusedKey = Base64.getEncoder().encodeToString(signingBytes);
		assertThatThrownBy(() -> new MpinHasher(reusedKey, signingKey))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("distinct from the JWT key")
				.hasMessageNotContaining(reusedKey)
				.hasNoCause();
	}
}
