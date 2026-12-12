package com.banking.fastpay.onboarding;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

@Component
class MpinHasher {
	private final SecretKeySpec pepper;
	private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);

	MpinHasher(@Value("${FASTPAY_MPIN_PEPPER:}") String configuredPepper,
			SecretKey jwtSigningKey) {
		if (configuredPepper.isBlank()) {
			throw new IllegalArgumentException("Set FASTPAY_MPIN_PEPPER to a Base64-encoded secret.");
		}
		byte[] key;
		try {
			key = Base64.getDecoder().decode(configuredPepper);
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException("FASTPAY_MPIN_PEPPER must be valid Base64.");
		}
		if (key.length < 32 || MessageDigest.isEqual(key, jwtSigningKey.getEncoded())) {
			throw new IllegalArgumentException("FASTPAY_MPIN_PEPPER must contain at least 32 random bytes distinct from the JWT key.");
		}
		pepper = new SecretKeySpec(key, "HmacSHA256");
	}

	String hash(String mpin) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(pepper);
			String prehash = Base64.getEncoder().encodeToString(mac.doFinal(mpin.getBytes(StandardCharsets.US_ASCII)));
			return "{bcrypt-hmac-sha256-v1}" + bcrypt.encode(prehash);
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("MPIN hashing is unavailable.");
		}
	}
}
