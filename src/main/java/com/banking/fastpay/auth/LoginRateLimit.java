package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

@Component
class LoginRateLimit {
	private static final String MESSAGE = "Too many login attempts. Try again later.";
	private final Map<String, Attempts> addresses = new HashMap<>();
	private final Map<String, Attempts> emails = new HashMap<>();
	private final int emailLimit;
	private final int ipLimit;
	private final int maxKeys;
	private final long window;
	private final LongSupplier ticker;

	@Autowired
	LoginRateLimit(@Value("${fastpay.login.rate-limit.email-failures}") int emailLimit,
			@Value("${fastpay.login.rate-limit.ip-attempts}") int ipLimit,
			@Value("${fastpay.login.rate-limit.max-keys}") int maxKeys,
			@Value("${fastpay.login.rate-limit.window}") Duration window) {
		this(emailLimit, ipLimit, maxKeys, window, System::nanoTime);
	}

	LoginRateLimit(int emailLimit, int ipLimit, int maxKeys, Duration window, LongSupplier ticker) {
		if (emailLimit < 1 || ipLimit < 1 || maxKeys < 1 || window.compareTo(Duration.ofSeconds(1)) < 0
				|| window.compareTo(Duration.ofDays(1)) > 0) {
			throw new IllegalArgumentException("Invalid login rate limit configuration.");
		}
		this.emailLimit = emailLimit;
		this.ipLimit = ipLimit;
		this.maxKeys = maxKeys;
		this.window = window.toNanos();
		this.ticker = ticker;
	}

	synchronized void consumeIp(String address) {
		long now = ticker.getAsLong();
		Attempts attempts = available(addresses, address, ipLimit, now);
		attempts.timestamps.addLast(now);
	}

	<T> T authenticate(String email, Supplier<T> verify) {
		begin(email);
		boolean succeeded = false;
		boolean failed = false;
		try {
			T result = verify.get();
			succeeded = true;
			return result;
		} catch (BadCredentialsException exception) {
			failed = true;
			throw exception;
		} finally {
			finish(email, succeeded, failed);
		}
	}

	private synchronized void begin(String email) {
		Attempts attempts = available(emails, email, emailLimit, ticker.getAsLong());
		// Reserve capacity before releasing the lock for password verification.
		attempts.inFlight++;
	}

	private synchronized void finish(String email, boolean succeeded, boolean failed) {
		Attempts attempts = emails.get(email);
		attempts.inFlight--;
		if (succeeded) {
			attempts.timestamps.clear();
		} else if (failed) {
			long now = ticker.getAsLong();
			expire(attempts, now);
			attempts.timestamps.addLast(now);
		}
		if (attempts.isEmpty()) {
			emails.remove(email);
		}
	}

	private Attempts available(Map<String, Attempts> keys, String key, int limit, long now) {
		Attempts attempts = keys.get(key);
		if (attempts == null) {
			if (keys.size() >= maxKeys) {
				throw ApiException.rateLimited(MESSAGE, 1);
			}
			attempts = new Attempts();
			keys.put(key, attempts);
		}
		expire(attempts, now);
		if (attempts.timestamps.size() + attempts.inFlight >= limit) {
			Long oldest = attempts.timestamps.peekFirst();
			long remaining = oldest == null ? TimeUnit.SECONDS.toNanos(1) : window - (now - oldest);
			long seconds = TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1;
			throw ApiException.rateLimited(MESSAGE, seconds);
		}
		return attempts;
	}

	@Scheduled(fixedDelay = 1000)
	synchronized void removeExpiredKeys() {
		long now = ticker.getAsLong();
		prune(addresses, now);
		prune(emails, now);
	}

	private void prune(Map<String, Attempts> keys, long now) {
		keys.values().removeIf(attempts -> {
			expire(attempts, now);
			return attempts.isEmpty();
		});
	}

	private void expire(Attempts attempts, long now) {
		while (!attempts.timestamps.isEmpty() && now - attempts.timestamps.getFirst() >= window) {
			attempts.timestamps.removeFirst();
		}
	}

	private static final class Attempts {
		private final ArrayDeque<Long> timestamps = new ArrayDeque<>();
		private int inFlight;

		private boolean isEmpty() {
			return timestamps.isEmpty() && inFlight == 0;
		}
	}
}
