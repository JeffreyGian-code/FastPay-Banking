package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginRateLimitTests {
	private static final Duration MINUTE = Duration.ofMinutes(1);
	private static final String EMAIL = "person@example.com";
	private static final String IP = "192.0.2.10";

	private final AtomicLong now = new AtomicLong();
	private final LoginRateLimit limiter = new LoginRateLimit(5, 30, 2, MINUTE, now::get);

	@Test
	void emailFailuresAndIpAttemptsExpireExactlyOneMinuteAfterRecording() {
		for (int attempt = 0; attempt < 30; attempt++) {
			limiter.consumeIp(IP);
		}
		for (int attempt = 0; attempt < 5; attempt++) {
			failAuthentication(limiter);
		}
		now.set(MINUTE.toNanos() - 1);
		assertLimited(() -> limiter.consumeIp(IP));
		assertLimited(() -> limiter.authenticate(EMAIL, () -> "verified"));
		now.incrementAndGet();
		limiter.consumeIp(IP);
		assertThat(limiter.authenticate(EMAIL, () -> "verified")).isEqualTo("verified");
	}

	@Test
	void activeEntriesAreNeverEvictedAndExpiredKeysFreeCapacityAutomatically() {
		limiter.consumeIp(IP);
		limiter.consumeIp("192.0.2.20");
		assertLimited(() -> limiter.consumeIp("192.0.2.30"));
		failAuthentication(limiter);
		assertThatThrownBy(() -> limiter.authenticate("other@example.com", () -> {
			throw new BadCredentialsException("Invalid credentials");
		})).isInstanceOf(BadCredentialsException.class);
		assertLimited(() -> limiter.authenticate("third@example.com", () -> "verified"));

		now.set(MINUTE.toNanos());
		limiter.removeExpiredKeys();
		limiter.consumeIp("192.0.2.30");
		assertThat(limiter.authenticate("third@example.com", () -> "verified")).isEqualTo("verified");
	}

	@Test
	void concurrentIpRequestsCannotExceedThirtyAdmissions() throws Exception {
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var start = new CountDownLatch(1);
			List<Future<Boolean>> requests = new ArrayList<>();
			for (int attempt = 0; attempt < 60; attempt++) {
				requests.add(executor.submit(() -> {
					start.await();
					try {
						limiter.consumeIp(IP);
						return true;
					} catch (ApiException error) {
						assertThat(error.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
						return false;
					}
				}));
			}
			start.countDown();
			int admitted = 0;
			for (var request : requests) {
				if (request.get(5, TimeUnit.SECONDS)) {
					admitted++;
				}
			}
			assertThat(admitted).isEqualTo(30);
		}
	}

	@Test
	void concurrentEmailRequestsReserveSlotsUntilVerificationFinishes() throws Exception {
		var verifying = new CountDownLatch(5);
		var finish = new CountDownLatch(1);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				List<Future<?>> attempts = new ArrayList<>();
				for (int attempt = 0; attempt < 5; attempt++) {
					attempts.add(executor.submit(() -> assertThatThrownBy(() -> limiter.authenticate(EMAIL, () -> {
						verifying.countDown();
						try {
							if (!finish.await(5, TimeUnit.SECONDS)) {
								throw new AssertionError("Verification was never released");
							}
						} catch (InterruptedException exception) {
							Thread.currentThread().interrupt();
							throw new AssertionError(exception);
						}
						throw new BadCredentialsException("Invalid credentials");
					})).isInstanceOf(BadCredentialsException.class)));
				}
				assertThat(verifying.await(5, TimeUnit.SECONDS)).isTrue();

				// A cleanup cycle cannot remove busy entries even if the window passes during verification.
				now.set(MINUTE.toNanos());
				limiter.removeExpiredKeys();
				assertLimited(() -> limiter.authenticate(EMAIL, () -> {
					throw new AssertionError("Rate-limited request reached verification");
				}));
				finish.countDown();
				for (var attempt : attempts) {
					attempt.get(5, TimeUnit.SECONDS);
				}
				assertLimited(() -> limiter.authenticate(EMAIL, () -> "verified"));
			} finally {
				finish.countDown();
			}
		}
	}

	private static void failAuthentication(LoginRateLimit limiter) {
		assertThatThrownBy(() -> limiter.authenticate(EMAIL, () -> {
			throw new BadCredentialsException("Invalid credentials");
		})).isInstanceOf(BadCredentialsException.class);
	}

	private static void assertLimited(Runnable request) {
		assertThatThrownBy(request::run).isInstanceOfSatisfying(ApiException.class,
				error -> assertThat(error.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
	}
}
