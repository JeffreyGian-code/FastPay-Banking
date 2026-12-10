package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import com.banking.fastpay.onboarding.AccountNumberGenerator;
import com.banking.fastpay.onboarding.AccountRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
class Payments {
	private static final Logger AUDIT = LoggerFactory.getLogger("fastpay.banking.audit");
	private static final BigDecimal TREASURY_OPENING = new BigDecimal("1000000.00");
	private static final int MAX_ATTEMPTS = 3;
	private final AccountRepository accounts;
	private final BankingRepository banking;
	private final AccountNumberGenerator accountNumbers;
	private final Clock clock;
	private final MeterRegistry meters;
	private final BigDecimal limit;
	private final TransactionTemplate posting;

	Payments(AccountRepository accounts, BankingRepository banking, AccountNumberGenerator accountNumbers, Clock clock, MeterRegistry meters,
			PlatformTransactionManager transactions, @Value("${fastpay.banking.transfer-limit:100000.00}") BigDecimal limit) {
		if (limit.signum() <= 0 || limit.compareTo(PaymentRequest.MAX_AMOUNT) > 0 || limit.stripTrailingZeros().scale() > 2) {
			throw new IllegalArgumentException("Invalid FastPay transfer limit.");
		}
		this.accounts = accounts;
		this.banking = banking;
		this.accountNumbers = accountNumbers;
		this.clock = clock;
		this.meters = meters;
		this.limit = limit;
		this.posting = new TransactionTemplate(transactions);
		this.posting.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.posting.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
	}

	BankingRepository.Receipt transfer(JsonNode body, String key) {
		long userId = AuthenticatedUser.current().userId();
		var timer = Timer.start(meters);
		String outcome = "failure";
		try {
			var request = PaymentRequest.fromJson(body, key);
			var result = retry(() -> post(userId, request, false));
			outcome = result.replayed() ? "duplicate" : "success";
			AUDIT.atInfo().addKeyValue("event", "transfer").addKeyValue("outcome", outcome)
					.addKeyValue("actorUserId", userId).addKeyValue("transactionReference", result.receipt().transactionReference())
					.log("Transfer request processed");
			return result.receipt();
		} catch (RuntimeException failure) {
			AUDIT.atWarn().addKeyValue("event", "transfer").addKeyValue("outcome", "failure")
					.addKeyValue("actorUserId", userId).log("Transfer request failed");
			throw failure;
		} finally {
			meters.counter("fastpay.transfers.requests", "outcome", outcome).increment();
			timer.stop(meters.timer("fastpay.transfers.processing"));
		}
	}

	BankingRepository.Receipt fund(String recipient, String amount, String key) {
		var request = PaymentRequest.parse(recipient, amount, key);
		long owner = banking.customerOwner(recipient).orElseThrow(Payments::recipientUnavailable);
		ensureTreasury();
		var result = retry(() -> post(owner, request, true));
		AUDIT.atInfo().addKeyValue("event", "development_funding")
				.addKeyValue("outcome", result.replayed() ? "duplicate" : "success")
				.addKeyValue("transactionReference", result.receipt().transactionReference()).log("Funding request processed");
		return result.receipt();
	}

	private void ensureTreasury() {
		for (int attempt = 1; banking.treasuryId().isEmpty(); attempt++) {
			try {
				retry(() -> {
					banking.openTreasury(accountNumbers.generate(), TREASURY_OPENING, now());
					return Boolean.TRUE;
				});
				AUDIT.atInfo().addKeyValue("event", "development_treasury_opened").log("Simulated treasury opened");
				return;
			} catch (DuplicateKeyException conflict) {
				// Another operator can open the singleton, or the generated number can collide.
				if (attempt == MAX_ATTEMPTS) {
					if (banking.treasuryId().isPresent()) {
						return;
					}
					throw conflict;
				}
			}
		}
	}

	private PostingResult post(long userId, PaymentRequest request, boolean funding) {
		String key = funding ? ":" + request.key() : request.key();
		byte[] fingerprint = request.fingerprint();
		var reservation = banking.reserve(userId, key, fingerprint, now());
		if (!MessageDigest.isEqual(reservation.fingerprint(), fingerprint)) {
			throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
					"The idempotency key is already associated with another request.");
		}
		if (reservation.transferId() != null) {
			return new PostingResult(banking.receipt(reservation.transferId()), true);
		}

		long sender = funding
				? banking.treasuryId().orElseThrow()
				: accounts.findByUser(userId).orElseThrow(Payments::activeAccountRequired).id();
		Long recipient = banking.accountId(request.recipient()).orElse(null);
		if (recipient != null && sender == recipient) {
			throw ApiException.invalid("Choose a different recipient account.");
		}

		// Two primary-key locking reads make acquisition order independent of the query plan.
		Optional<BankingRepository.LockedAccount> sourceRow;
		Optional<BankingRepository.LockedAccount> destinationRow;
		if (recipient == null) {
			sourceRow = banking.lockAccount(sender);
			destinationRow = Optional.empty();
		} else {
			var first = banking.lockAccount(Math.min(sender, recipient));
			var second = banking.lockAccount(Math.max(sender, recipient));
			sourceRow = sender < recipient ? first : second;
			destinationRow = sender < recipient ? second : first;
		}
		var source = sourceRow.orElseThrow(Payments::activeAccountRequired);
		if (!source.active() || (funding ? !"SIMULATOR_RESERVE".equals(source.kind())
				: !source.customer() || !Objects.equals(source.owner(), userId))) {
			throw activeAccountRequired();
		}
		var amount = request.amount();
		if (!funding && amount.compareTo(limit) > 0) {
			throw unprocessable("TRANSFER_LIMIT_EXCEEDED", "The amount exceeds the transfer limit.");
		}
		var debit = source.balance().subtract(amount);
		if (debit.signum() < 0) {
			throw unprocessable("INSUFFICIENT_BALANCE", "Available balance is insufficient.");
		}
		// Return sender errors before disclosing recipient availability.
		var destination = destinationRow.orElseThrow(Payments::recipientUnavailable);
		if (!destination.active() || !destination.customer() || (funding && !Objects.equals(destination.owner(), userId))) {
			throw recipientUnavailable();
		}
		var credit = destination.balance().add(amount);
		if (credit.compareTo(PaymentRequest.MAX_AMOUNT) > 0) {
			throw recipientUnavailable();
		}

		var timestamp = now();
		banking.setBalance(sender, debit);
		banking.setBalance(recipient, credit);
		long transferId = banking.recordTransfer(UUID.randomUUID().toString(), sender, recipient, amount,
				funding ? "DEV_FUNDING" : "TRANSFER", timestamp);
		banking.recordLedger(transferId, sender, recipient, amount, timestamp);
		banking.completeReservation(userId, key, transferId);
		return new PostingResult(banking.receipt(transferId), false);
	}

	private LocalDateTime now() {
		return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
	}

	private <T> T retry(Supplier<T> operation) {
		for (int attempt = 1; ; attempt++) {
			try {
				return Objects.requireNonNull(posting.execute(status -> operation.get()));
			} catch (RuntimeException failure) {
				int lockError = lockError(failure);
				if (lockError == 0) {
					throw failure;
				}
				meters.counter("fastpay.transfers.lock_failures", "reason", lockError == 1213 ? "deadlock" : "timeout").increment();
				if (attempt == MAX_ATTEMPTS) {
					throw temporarilyUnavailable();
				}
				try {
					Thread.sleep(ThreadLocalRandom.current().nextLong(10, 31) * attempt);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw temporarilyUnavailable();
				}
			}
		}
	}

	private static int lockError(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && (sql.getErrorCode() == 1205 || sql.getErrorCode() == 1213)) {
				return sql.getErrorCode();
			}
		}
		return 0;
	}

	private static ApiException temporarilyUnavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TRANSFER_TEMPORARILY_UNAVAILABLE",
				"The transfer is temporarily unavailable. Retry with the same idempotency key.");
	}

	private static ApiException activeAccountRequired() {
		return new ApiException(HttpStatus.FORBIDDEN, "ACTIVE_ACCOUNT_REQUIRED", "An active account is required.");
	}

	private static ApiException recipientUnavailable() {
		return unprocessable("RECIPIENT_UNAVAILABLE", "The recipient cannot receive this transfer.");
	}

	private static ApiException unprocessable(String code, String message) {
		return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
	}

	private record PostingResult(BankingRepository.Receipt receipt, boolean replayed) {
	}
}
