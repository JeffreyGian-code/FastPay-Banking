package com.banking.fastpay.onboarding;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class OnboardingRateLimit {
	private final JdbcClient jdbc;
	private final Clock clock;
	private final int maxAttempts;
	private final long windowSeconds;

	OnboardingRateLimit(JdbcClient jdbc, Clock clock,
			@Value("${fastpay.onboarding.rate-limit.attempts:5}") int maxAttempts,
			@Value("${fastpay.onboarding.rate-limit.window-seconds:60}") long windowSeconds) {
		if (maxAttempts < 1 || maxAttempts == Integer.MAX_VALUE || windowSeconds < 1) {
			throw new IllegalArgumentException("Invalid onboarding rate limit configuration.");
		}
		this.jdbc = jdbc;
		this.clock = clock;
		this.maxAttempts = maxAttempts;
		this.windowSeconds = windowSeconds;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void consume(long userId) {
		long now = clock.instant().getEpochSecond();
		long start = now - Math.floorMod(now, windowSeconds);
		jdbc.sql("""
				INSERT INTO onboarding_rate_limits (user_id, window_start, attempts) VALUES (?, ?, 1)
				ON DUPLICATE KEY UPDATE attempts = IF(window_start < ?, 1, attempts + 1),
				window_start = GREATEST(window_start, ?)
				""").params(userId, start, start, start).update();
		var window = jdbc.sql("SELECT window_start, attempts FROM onboarding_rate_limits WHERE user_id = ?")
				.param(userId).query((row, index) -> new Window(row.getLong(1), row.getInt(2))).single();
		if (window.attempts() > maxAttempts) {
			throw new OnboardingProblem(HttpStatus.TOO_MANY_REQUESTS, "Too many account creation attempts.",
					window.start() + windowSeconds - now);
		}
	}

	private record Window(long start, int attempts) {
	}
}
