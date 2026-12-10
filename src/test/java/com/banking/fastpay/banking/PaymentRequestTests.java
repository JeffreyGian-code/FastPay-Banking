package com.banking.fastpay.banking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.banking.fastpay.api.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentRequestTests {
	private static final String RECIPIENT = "KP8R32H7MN5A";

	@Test
	void canonicalizesAmountsAndUsesTheExactSupportedMaximum() {
		var payment = PaymentRequest.parse(RECIPIENT, "500", "key-1");
		assertThat(payment.amount().toPlainString()).isEqualTo("500.00");
		assertThat(payment.fingerprint()).isEqualTo(PaymentRequest.parse(RECIPIENT, "0500.0", "key-2").fingerprint());
		assertThat(payment.fingerprint()).isNotEqualTo(PaymentRequest.parse(RECIPIENT, "500.01", "key-1").fingerprint());
		assertThat(payment.fingerprint()).isNotEqualTo(PaymentRequest.parse("KP8R32H7MN5B", "500", "key-1").fingerprint());
		assertThat(PaymentRequest.parse(RECIPIENT, "99999999999999999.99", "k").amount())
				.isEqualTo(PaymentRequest.MAX_AMOUNT);
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", "-1", "0.00", "1e2", "1.001", "1.000", "100000000000000000",
			" 1", "+1", "1,000", "١", "1.", ""})
	void rejectsInvalidAmounts(String amount) {
		assertThatThrownBy(() -> PaymentRequest.parse(RECIPIENT, amount, "key")).isInstanceOf(ApiException.class);
	}

	@Test
	void rejectsInvalidRecipientsAndReservedKeySyntax() {
		assertThatThrownBy(() -> PaymentRequest.parse("kp8r32h7mn5a", "1", "k")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> PaymentRequest.parse(RECIPIENT, "1", ":key")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> PaymentRequest.parse(RECIPIENT, "1", "x".repeat(129))).isInstanceOf(ApiException.class);
	}
}
