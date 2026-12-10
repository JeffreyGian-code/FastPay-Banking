package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import org.springframework.http.HttpStatus;

record PrivacyPolicy(String version, String notice) {
	static final PrivacyPolicy CURRENT = new PrivacyPolicy("2026-12-09",
			"FastPay uses your personal details and address to open and administer your simulated banking account. "
			+ "FastPay stores your policy acknowledgement and analytics choice with your account records. "
			+ "Usage analytics are optional and this version of FastPay does not collect them.");

	void requireAcknowledgement(boolean acknowledged, String submittedVersion) {
		if (!acknowledged || submittedVersion == null || submittedVersion.isBlank()) {
			throw ApiException.invalid("Acknowledge the privacy policy and provide its version.");
		}
		if (!version.equals(submittedVersion)) {
			throw new ApiException(HttpStatus.CONFLICT, "STALE_PRIVACY_POLICY", "Review and acknowledge the current privacy policy.");
		}
	}
}
