package com.banking.fastpay.onboarding;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
	private final JdbcClient jdbc;

	AccountRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Account> findByUser(long userId) {
		return jdbc.sql("""
				SELECT id, account_number, account_type, currency, status, balance
				FROM accounts WHERE user_id = ?
				""").param(userId).query((row, index) -> new Account(row.getLong("id"), new AccountDetails(
				row.getString("account_number"), row.getString("account_type"), row.getString("currency"),
				row.getString("status"), row.getBigDecimal("balance")))).optional();
	}

	public record Account(long id, AccountDetails details) {
	}

	public record AccountDetails(String accountNumber, String accountType, String currency,
			String status, BigDecimal balance) {
	}
}
