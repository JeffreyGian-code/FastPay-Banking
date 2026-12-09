package com.banking.fastpay.onboarding;

import org.springframework.http.HttpStatus;

final class OnboardingProblem extends RuntimeException {
	final HttpStatus status;
	final long retryAfter;

	OnboardingProblem(HttpStatus status, String message) {
		this(status, message, 0);
	}

	OnboardingProblem(HttpStatus status, String message, long retryAfter) {
		super(message);
		this.status = status;
		this.retryAfter = retryAfter;
	}

	static OnboardingProblem invalid(String message) {
		return new OnboardingProblem(HttpStatus.BAD_REQUEST, message);
	}

	static OnboardingProblem existingAccount() {
		return new OnboardingProblem(HttpStatus.CONFLICT, "An account already exists.");
	}

	static OnboardingProblem unauthenticated() {
		return new OnboardingProblem(HttpStatus.UNAUTHORIZED, "Authentication is required.");
	}
}
