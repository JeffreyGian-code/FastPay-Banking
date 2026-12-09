package com.banking.fastpay.onboarding;

import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
class AccountAccess {
	private final AccountRepository accounts;

	AccountAccess(AccountRepository accounts) {
		this.accounts = accounts;
	}

	long requireUser(Jwt jwt) {
		if (jwt == null) {
			throw OnboardingProblem.unauthenticated();
		}
		long userId;
		try {
			userId = Long.parseLong(jwt.getSubject());
		} catch (NumberFormatException exception) {
			throw OnboardingProblem.unauthenticated();
		}
		if (!accounts.hasUser(userId)) {
			throw OnboardingProblem.unauthenticated();
		}
		return userId;
	}

	AccountStatus status(long userId) {
		return accounts.findByUser(userId)
				.map(account -> new AccountStatus(true, "COMPLETED", account.details().status()))
				.orElseGet(() -> new AccountStatus(false, "REQUIRED", null));
	}

	AccountDetails requireActiveAccount(long userId) {
		return accounts.findByUser(userId).map(AccountRepository.Account::details)
				.filter(account -> "ACTIVE".equals(account.status()))
				.orElseThrow(() -> new OnboardingProblem(HttpStatus.FORBIDDEN, "An active account is required."));
	}

	record AccountStatus(boolean accountExists, String onboardingStatus, String accountStatus) {
	}
}
