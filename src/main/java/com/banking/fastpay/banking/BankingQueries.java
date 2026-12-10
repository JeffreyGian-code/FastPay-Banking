package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import com.banking.fastpay.onboarding.AccountRepository;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class BankingQueries {
	private final AccountRepository accounts;
	private final BankingRepository banking;
	private final int maxPageSize;

	BankingQueries(AccountRepository accounts, BankingRepository banking,
			@Value("${fastpay.banking.history.max-page-size:100}") int maxPageSize) {
		if (maxPageSize < 1 || maxPageSize > 1000) {
			throw new IllegalArgumentException("Invalid FastPay history page size limit.");
		}
		this.accounts = accounts;
		this.banking = banking;
		this.maxPageSize = maxPageSize;
	}

	Balance balance() {
		var account = ownAccount().details();
		return new Balance(account.accountNumber(), account.balance().toPlainString(), account.currency());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public HistoryPage history(String pageValue, String sizeValue) {
		int page = paginationNumber(pageValue, 0);
		int size = paginationNumber(sizeValue, Math.min(20, maxPageSize));
		if (size < 1 || size > maxPageSize) {
			throw ApiException.invalid("Size must be between 1 and " + maxPageSize + ".");
		}
		long accountId = ownAccount().id();
		long total = banking.countHistory(accountId);
		long offset = (long) page * size;
		var entries = offset < total ? banking.history(accountId, size, offset) : List.<BankingRepository.HistoryEntry>of();
		return new HistoryPage(entries, page, size, total, Math.ceilDiv(total, size));
	}

	private AccountRepository.Account ownAccount() {
		return accounts.findByUser(AuthenticatedUser.current().userId()).orElseThrow(() ->
				new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_REQUIRED", "A FastPay account is required."));
	}

	private static int paginationNumber(String value, int defaultValue) {
		if (value == null) {
			return defaultValue;
		}
		if (value.matches("[0-9]{1,10}")) {
			try {
				return Integer.parseInt(value);
			} catch (NumberFormatException overflow) {
				throw ApiException.invalid("Pagination values are out of range.");
			}
		}
		throw ApiException.invalid("Pagination values must be non-negative integers.");
	}

	record Balance(String accountNumber, String balance, String currency) {
	}

	record HistoryPage(List<BankingRepository.HistoryEntry> transactions, int page, int size,
			long totalElements, long totalPages) {
	}
}
