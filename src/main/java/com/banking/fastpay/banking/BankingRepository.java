package com.banking.fastpay.banking;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
class BankingRepository {
	private final JdbcClient jdbc;

	BankingRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Long> accountId(String accountNumber) {
		return jdbc.sql("SELECT id FROM accounts WHERE account_number = ?")
				.param(accountNumber).query(Long.class).optional();
	}

	Optional<Long> customerOwner(String accountNumber) {
		return jdbc.sql("SELECT user_id FROM accounts WHERE account_number = ? AND kind = 'CUSTOMER'")
				.param(accountNumber).query(Long.class).optional();
	}

	Optional<LockedAccount> lockAccount(long id) {
		return jdbc.sql("SELECT user_id, kind, status, balance FROM accounts WHERE id = ? FOR UPDATE")
				.param(id).query((row, index) -> new LockedAccount(row.getObject("user_id", Long.class),
						row.getString("kind"), row.getString("status"), row.getBigDecimal("balance"))).optional();
	}

	void setBalance(long id, BigDecimal balance) {
		jdbc.sql("UPDATE accounts SET balance = ? WHERE id = ?").params(balance, id).update();
	}

	Reservation reserve(long userId, String key, byte[] fingerprint, LocalDateTime createdAt) {
		jdbc.sql("""
				INSERT INTO transfer_requests (user_id, idempotency_key, fingerprint, created_at)
				VALUES (?, ?, ?, ?)
				ON DUPLICATE KEY UPDATE idempotency_key = transfer_requests.idempotency_key
				""").params(userId, key, fingerprint, createdAt).update();
		return jdbc.sql("""
				SELECT fingerprint, transfer_id FROM transfer_requests
				WHERE user_id = ? AND idempotency_key = ? FOR UPDATE
				""").params(userId, key).query((row, index) ->
				new Reservation(row.getBytes("fingerprint"), row.getObject("transfer_id", Long.class))).single();
	}

	Receipt receipt(long id) {
		return jdbc.sql("""
				SELECT t.public_id, a.account_number, t.amount, t.currency, t.status, t.posted_at
				FROM transfers t JOIN accounts a ON a.id = t.destination_account_id WHERE t.id = ?
				""").param(id).query((row, index) -> new Receipt(row.getString("public_id"), row.getString("account_number"),
						row.getBigDecimal("amount").toPlainString(), row.getString("currency"), row.getString("status"),
						instant(row))).single();
	}

	long recordTransfer(String reference, long sender, long recipient, BigDecimal amount, String type, LocalDateTime now) {
		var keys = new GeneratedKeyHolder();
		jdbc.sql("""
				INSERT INTO transfers (public_id, source_account_id, destination_account_id, amount, currency, posted_at,
				                       transaction_type, status)
				VALUES (?, ?, ?, ?, 'INR', ?, ?, 'SUCCESS')
				""").params(reference, sender, recipient, amount, now, type).update(keys, "id");
		return Objects.requireNonNull(keys.getKey()).longValue();
	}

	void recordLedger(long transferId, long sender, long recipient, BigDecimal amount, LocalDateTime now) {
		jdbc.sql("""
				INSERT INTO ledger_entries (transfer_id, account_id, direction, amount, currency, created_at)
				VALUES (?, ?, 'OUTGOING', ?, 'INR', ?), (?, ?, 'INCOMING', ?, 'INR', ?)
				""").params(transferId, sender, amount, now, transferId, recipient, amount, now).update();
	}

	void completeReservation(long userId, String key, long transferId) {
		jdbc.sql("UPDATE transfer_requests SET transfer_id = ? WHERE user_id = ? AND idempotency_key = ?")
				.params(transferId, userId, key).update();
	}

	Optional<Long> treasuryId() {
		return jdbc.sql("SELECT id FROM accounts WHERE treasury_slot = 1").query(Long.class).optional();
	}

	void openTreasury(String number, BigDecimal opening, LocalDateTime now) {
		jdbc.sql("""
				INSERT INTO accounts (account_number, kind, account_type, status, currency, balance, opening_balance, created_at)
				VALUES (?, 'SIMULATOR_RESERVE', 'TREASURY', 'ACTIVE', 'INR', ?, ?, ?)
				""").params(number, opening, opening, now).update();
	}

	long countHistory(long accountId) {
		return jdbc.sql("""
				SELECT (SELECT COUNT(*) FROM transfers WHERE source_account_id = :id)
				     + (SELECT COUNT(*) FROM transfers WHERE destination_account_id = :id)
				""").param("id", accountId).query(Long.class).single();
	}

	List<HistoryEntry> history(long accountId, int size, long offset) {
		return jdbc.sql("""
				SELECT h.public_id, h.direction, a.account_number, h.amount, h.currency, h.status, h.posted_at
				FROM (
				    (SELECT id, public_id, 'OUTGOING' AS direction, destination_account_id AS counterparty,
				            amount, currency, status, posted_at
				     FROM transfers WHERE source_account_id = :id
				     ORDER BY posted_at DESC, id DESC LIMIT :candidates)
				    UNION ALL
				    (SELECT id, public_id, 'INCOMING', source_account_id, amount, currency, status, posted_at
				     FROM transfers WHERE destination_account_id = :id
				     ORDER BY posted_at DESC, id DESC LIMIT :candidates)
				    ORDER BY posted_at DESC, id DESC LIMIT :size OFFSET :offset
				) h JOIN accounts a ON a.id = h.counterparty
				ORDER BY h.posted_at DESC, h.id DESC
				""").param("id", accountId).param("candidates", offset + size).param("size", size)
				.param("offset", offset).query((row, index) ->
				new HistoryEntry(row.getString("public_id"), row.getString("direction"), row.getString("account_number"),
						row.getBigDecimal("amount").toPlainString(), row.getString("currency"), row.getString("status"),
						instant(row))).list();
	}

	private static Instant instant(ResultSet row) throws SQLException {
		return row.getObject("posted_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
	}

	record LockedAccount(Long owner, String kind, String status, BigDecimal balance) {
		boolean active() {
			return "ACTIVE".equals(status);
		}

		boolean customer() {
			return "CUSTOMER".equals(kind);
		}
	}

	record Reservation(byte[] fingerprint, Long transferId) {
	}

	record Receipt(String transactionReference, String recipientAccountNumber, String amount,
			String currency, String status, Instant createdAt) {
	}

	record HistoryEntry(String transactionReference, String direction, String counterpartyAccountNumber,
			String amount, String currency, String status, Instant createdAt) {
	}
}
