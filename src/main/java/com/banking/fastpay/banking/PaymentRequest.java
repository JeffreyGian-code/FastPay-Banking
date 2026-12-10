package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.onboarding.AccountNumberGenerator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

record PaymentRequest(String recipient, BigDecimal amount, String key) {
	static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999999999999.99");
	private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,17}(?:\\.[0-9]{1,2})?");
	private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._~-]{1,128}");

	static PaymentRequest fromJson(JsonNode body, String key) {
		if (body == null || !body.isObject() || body.size() != 2
				|| !body.path("recipientAccountNumber").isTextual() || !body.path("amount").isTextual()) {
			throw ApiException.invalid("Provide recipientAccountNumber and amount as JSON strings.");
		}
		return parse(body.path("recipientAccountNumber").stringValue(), body.path("amount").stringValue(), key);
	}

	static PaymentRequest parse(String recipient, String amount, String key) {
		if (key == null || !KEY.matcher(key).matches()) {
			throw ApiException.invalid("Provide a valid Idempotency-Key.");
		}
		if (!AccountNumberGenerator.isValid(recipient)) {
			throw ApiException.invalid("Provide a valid recipient account number.");
		}
		if (amount == null || !AMOUNT.matcher(amount).matches()) {
			throw ApiException.invalid("Amount must have up to 17 integer digits and two decimal places.");
		}
		var value = new BigDecimal(amount).setScale(2);
		if (value.signum() <= 0) {
			throw ApiException.invalid("Amount must be greater than zero.");
		}
		return new PaymentRequest(recipient, value, key);
	}

	byte[] fingerprint() {
		String canonical = recipient + "\n" + amount.toPlainString() + "\nINR";
		try {
			return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.US_ASCII));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable.", exception);
		}
	}

	@Override
	public String toString() {
		return "PaymentRequest[redacted]";
	}
}
