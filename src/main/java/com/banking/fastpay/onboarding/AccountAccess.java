package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
class AccountAccess {
	private final AccountRepository accounts;

	AccountAccess(AccountRepository accounts) {
		this.accounts = accounts;
	}

	AccountStatus status() {
		return accounts.findByUser(AuthenticatedUser.current().userId())
				.map(account -> new AccountStatus(true, "COMPLETED", account.details().status()))
				.orElseGet(() -> new AccountStatus(false, "REQUIRED", null));
	}

	AccountDetails requireActiveAccount() {
		return accounts.findByUser(AuthenticatedUser.current().userId()).map(AccountRepository.Account::details)
				.filter(account -> "ACTIVE".equals(account.status()))
				.orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "ACTIVE_ACCOUNT_REQUIRED", "An active account is required."));
	}

	record AccountStatus(boolean accountExists, String onboardingStatus, String accountStatus) {
	}
}
