package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class BankingRateLimit {
	private final JdbcClient jdbc;
	private final Clock clock;
	private final int reads;
	private final int transfers;
	private final int seconds;

	BankingRateLimit(JdbcClient jdbc, Clock clock,
			@Value("${fastpay.banking.rate-limit.reads:120}") int reads,
			@Value("${fastpay.banking.rate-limit.transfers:20}") int transfers,
			@Value("${fastpay.banking.rate-limit.window-seconds:60}") int seconds) {
		if (reads < 1 || transfers < 1 || reads == Integer.MAX_VALUE || transfers == Integer.MAX_VALUE || seconds < 1) {
			throw new IllegalArgumentException("Invalid FastPay banking rate limit.");
		}
		this.jdbc = jdbc;
		this.clock = clock;
		this.reads = reads;
		this.transfers = transfers;
		this.seconds = seconds;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void consume(boolean transfer) {
		long user = AuthenticatedUser.current().userId();
		String operation = transfer ? "TRANSFER" : "READ";
		int cap = transfer ? transfers : reads;
		long now = clock.instant().getEpochSecond();
		long start = now - Math.floorMod(now, seconds);
		jdbc.sql("""
				INSERT INTO banking_rate_limits (user_id, operation, window_start, attempts) VALUES (?, ?, ?, 1)
				ON DUPLICATE KEY UPDATE attempts = IF(window_start < ?, 1, LEAST(attempts, ?) + 1),
				    window_start = GREATEST(window_start, ?)
				""").params(user, operation, start, start, cap, start).update();
		var window = jdbc.sql("""
				SELECT window_start, attempts FROM banking_rate_limits WHERE user_id = ? AND operation = ?
				""").params(user, operation).query((row, index) -> new Window(row.getLong(1), row.getInt(2))).single();
		if (window.attempts() > cap) {
			throw ApiException.rateLimited("Too many financial requests.", window.start() + seconds - now);
		}
	}

	private record Window(long start, int attempts) {
	}
}
