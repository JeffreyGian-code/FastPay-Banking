package com.banking.fastpay.banking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.banking.fastpay.FastPayApplication;
import com.banking.fastpay.MySqlTestConfiguration;
import com.banking.fastpay.onboarding.AccountNumberGenerator;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"fastpay.onboarding.postal-directory=classpath:postal/fixture.tsv",
		"fastpay.banking.transfer-limit=250.00",
		"fastpay.banking.history.max-page-size=30",
		"fastpay.banking.rate-limit.transfers=12",
		"fastpay.banking.rate-limit.reads=10",
		"fastpay.banking.reconciliation.cron=-",
		"spring.datasource.hikari.connection-init-sql=SET SESSION innodb_lock_wait_timeout=1"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({MySqlTestConfiguration.class, BankingIntegrationTests.FixedClock.class})
class BankingIntegrationTests {
	private static final String BALANCE = "/fastpay/accounts/me/balance";
	private static final String TRANSFERS = "/fastpay/transfers";
	private static final String HISTORY = "/fastpay/transactions";
	private static final String POSTED_AT = "2026-12-10T10:30:00Z";
	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

	@Autowired private MockMvc mvc;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private JwtEncoder jwt;
	@Autowired private JsonMapper json;
	@Autowired private Payments payments;
	@Autowired private BankingReconciliation reconciliation;
	@Autowired private MeterRegistry meters;
	@Autowired private MySQLContainer mysql;
	@Autowired private PlatformTransactionManager transactions;
	@LocalServerPort private int port;
	@Value("${fastpay.jwt.issuer}") private String issuer;
	@Value("${fastpay.jwt.audience}") private String audience;
	@Value("${FASTPAY_JWT_SIGNING_KEY}") private String signingKey;
	@Value("${FASTPAY_MPIN_PEPPER}") private String mpinPepper;

	@Test
	void authenticatesEachRouteAndScopesBalancesAndHistoryToTheCaller() throws Exception {
		var own = customer();
		var other = customer();
		var noAccount = user(false);
		fund(other, "12.00");
		mvc.perform(get(BALANCE)).andExpect(status().isUnauthorized());
		mvc.perform(get(HISTORY)).andExpect(status().isUnauthorized());
		mvc.perform(post(TRANSFERS)).andExpect(status().isUnauthorized());
		mvc.perform(as(own, get(BALANCE).param("userId", Long.toString(other.userId()))
				.param("accountNumber", other.number())))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.accountNumber").value(own.number())).andExpect(jsonPath("$.balance").value("0.00"))
				.andExpect(jsonPath("$.currency").value("INR"));
		mvc.perform(as(other, get(BALANCE))).andExpect(jsonPath("$.balance").value("12.00"));
		mvc.perform(as(noAccount, get(BALANCE))).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ACCOUNT_REQUIRED"));
		mvc.perform(as(noAccount, get(HISTORY))).andExpect(status().isForbidden());
		mvc.perform(as(own, get(HISTORY))).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.transactions").isEmpty())
				.andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
				.andExpect(jsonPath("$.totalPages").value(0)).andExpect(jsonPath("$.totalElements").value(0));
		mvc.perform(as(own, get("/fastpay/accounts/" + other.number() + "/balance"))).andExpect(status().isForbidden());
	}

	@Test
	void spendsTheExactBalanceAndReplaysTheReceiptWhenTheClientDiscardsIt() throws Exception {
		var sender = customer();
		var recipient = customer();
		fund(sender, "250.00");
		try (var client = HttpClient.newHttpClient()) {
			var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + TRANSFERS))
					.timeout(Duration.ofSeconds(10)).header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.token())
					.header("Idempotency-Key", "lost-reply").header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
					.POST(HttpRequest.BodyPublishers.ofString(payload(recipient.number(), "250.00"))).build();
			assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
		}
		String postedReference = jdbc.queryForObject("SELECT public_id FROM transfers WHERE source_account_id=?", String.class,
				sender.accountId());
		jdbc.update("UPDATE accounts SET status='FROZEN' WHERE id=?", sender.accountId());
		String response = transfer(sender, recipient, "250.00", "lost-reply").andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.transactionReference").value(postedReference))
				.andExpect(jsonPath("$.recipientAccountNumber").value(recipient.number()))
				.andExpect(jsonPath("$.status").value("SUCCESS")).andExpect(jsonPath("$.amount").value("250.00"))
				.andExpect(jsonPath("$.currency").value("INR")).andExpect(jsonPath("$.createdAt").value(POSTED_AT))
				.andReturn().getResponse().getContentAsString();
		assertThat(UUID.fromString(json.readTree(response).path("transactionReference").stringValue())).isNotNull();
		assertThat(transfer(sender, recipient, "0250", "lost-reply").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString()).isEqualTo(response);
		transfer(sender, recipient, "249", "lost-reply").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
		assertBalance(sender, "0.00");
		assertBalance(recipient, "250.00");
		mvc.perform(as(recipient, get(BALANCE))).andExpect(jsonPath("$.balance").value("250.00"));
		assertPosted(sender, 1);
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void validatesTransferFormatAvailabilityOwnershipAndLimits() throws Exception {
		var sender = customer();
		var recipient = customer();
		var missing = user(false);
		fund(sender, "300.00");

		for (String invalid : List.of("0", "-1", "not-money", "1.001", "100000000000000000.00")) {
			transfer(sender, recipient, invalid, "invalid").andExpect(status().isBadRequest());
		}
		String body = payload(recipient.number(), "1.00");
		mvc.perform(as(sender, post(TRANSFERS).contentType(MediaType.APPLICATION_JSON).content(body)))
				.andExpect(status().isBadRequest());
		mvc.perform(as(sender, post(TRANSFERS).contentType(MediaType.APPLICATION_JSON).content(body)
				.header("Idempotency-Key", "one", "two"))).andExpect(status().isBadRequest());
		var manipulated = json.createObjectNode().put("recipientAccountNumber", recipient.number()).put("amount", "1.00")
				.put("senderAccountNumber", missing.number()).put("status", "SUCCESS");
		payment(sender, manipulated.toString(), "manipulated").andExpect(status().isBadRequest());
		payment(sender, body.replace("\"1.00\"", "1.00"), "numeric-amount").andExpect(status().isBadRequest());
		transfer(sender, sender, "1", "self").andExpect(status().isBadRequest());
		payment(sender, payload("invalid", "1"), "bad-recipient").andExpect(status().isBadRequest());
		transfer(sender, recipient, "251", "limit").andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("TRANSFER_LIMIT_EXCEEDED"));
		transfer(missing, recipient, "1", "no-source").andExpect(status().isForbidden());
		transfer(recipient, sender, "1", "no-money").andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
		assertBalance(sender, "300.00");
		assertBalance(recipient, "0.00");
		assertPosted(sender, 0);
	}

	@Test
	void usesOneRecipientErrorForUnknownFrozenTreasuryAndOverflowingAccounts() throws Exception {
		var sender = customer();
		var recipient = customer();
		var missing = user(false);
		fund(sender, "10");
		transfer(recipient, missing, "1", "unfunded-probe").andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
		assertRecipientUnavailable(transfer(sender, missing, "1", "missing"));
		jdbc.update("UPDATE accounts SET status='FROZEN' WHERE id=?", recipient.accountId());
		assertRecipientUnavailable(transfer(sender, recipient, "1", "frozen"));
		jdbc.update("UPDATE accounts SET status='ACTIVE', balance=? WHERE id=?", PaymentRequest.MAX_AMOUNT, recipient.accountId());
		try {
			assertRecipientUnavailable(transfer(sender, recipient, "0.01", "overflow"));
		} finally {
			jdbc.update("UPDATE accounts SET balance=0.00 WHERE id=?", recipient.accountId());
		}
		assertRecipientUnavailable(payment(sender, payload(treasuryNumber(), "1"), "treasury"));
		jdbc.update("UPDATE accounts SET status='CLOSED' WHERE id=?", sender.accountId());
		transfer(sender, recipient, "1", "closed").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ACTIVE_ACCOUNT_REQUIRED"));
		transfer(sender, missing, "1", "closed-probe").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ACTIVE_ACCOUNT_REQUIRED"));
		assertBalance(sender, "10.00");
		assertPosted(sender, 0);
	}

	@ParameterizedTest
	@EnumSource(FailureStage.class)
	void rollsBackEveryWriteAndAcceptsTheSameKeyAfterFailure(FailureStage stage) throws Exception {
		var sender = customer();
		var recipient = customer();
		fund(sender, "10");
		String suffix = stage == FailureStage.DEBIT ? sender.number() : recipient.number();
		String trigger = switch (stage) {
			case DEBIT, CREDIT -> """
					AFTER UPDATE ON accounts FOR EACH ROW BEGIN
					    IF NEW.account_number = '%s' THEN
					        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Injected failure';
					    END IF;
					END
					""".formatted(suffix);
			case TRANSFER -> "AFTER INSERT ON transfers FOR EACH ROW SIGNAL SQLSTATE '45000'";
			case LEDGER -> "AFTER INSERT ON ledger_entries FOR EACH ROW SIGNAL SQLSTATE '45000'";
			case RESERVATION -> "AFTER UPDATE ON transfer_requests FOR EACH ROW SIGNAL SQLSTATE '45000'";
		};
		jdbc.execute("CREATE TRIGGER banking_fault " + trigger);
		try {
			transfer(sender, recipient, "2", "recoverable").andExpect(status().isInternalServerError())
					.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
			assertBalance(sender, "10.00");
			assertBalance(recipient, "0.00");
			assertPosted(sender, 0);
			assertThat(count("SELECT COUNT(*) FROM transfer_requests WHERE user_id=? AND idempotency_key='recoverable'",
					sender.userId())).isZero();
		} finally {
			jdbc.execute("DROP TRIGGER banking_fault");
		}
		transfer(sender, recipient, "2", "recoverable").andExpect(status().isOk());
		assertPosted(sender, 1);
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void boundsRetriesForMySqlDeadlockErrorsAndRollsBackEachAttempt() throws Exception {
		var sender = customer();
		var recipient = customer();
		fund(sender, "10");
		double before = meters.counter("fastpay.transfers.lock_failures", "reason", "deadlock").count();
		jdbc.execute("""
				CREATE TRIGGER banking_deadlock BEFORE INSERT ON transfers FOR EACH ROW
				SIGNAL SQLSTATE '40001' SET MYSQL_ERRNO = 1213, MESSAGE_TEXT = 'Injected lock failure'
				""");
		try {
			transfer(sender, recipient, "3", "retry-key").andExpect(status().isServiceUnavailable());
			assertThat(meters.counter("fastpay.transfers.lock_failures", "reason", "deadlock").count() - before).isEqualTo(3);
			assertPosted(sender, 0);
			assertBalance(sender, "10.00");
			assertBalance(recipient, "0.00");
		} finally {
			jdbc.execute("DROP TRIGGER banking_deadlock");
		}
		transfer(sender, recipient, "3", "retry-key").andExpect(status().isOk());
		assertPosted(sender, 1);
	}

	@Test
	void retriesARealInnoDbLockTimeoutAndReturnsSuccessAfterTheBalancesCommit() throws Exception {
		var sender = customer();
		var recipient = customer();
		fund(sender, "10");
		var timeouts = meters.counter("fastpay.transfers.lock_failures", "reason", "timeout");
		double startingCount = timeouts.count();
		try (var executor = Executors.newVirtualThreadPerTaskExecutor();
				var connection = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
			connection.setAutoCommit(false);
			try (var lock = connection.prepareStatement("SELECT id FROM accounts WHERE id=? FOR UPDATE")) {
				lock.setLong(1, recipient.accountId());
				try (var row = lock.executeQuery()) {
					assertThat(row.next()).isTrue();
				}
			}
			var response = executor.submit(() -> transfer(sender, recipient, "3", "lock-retry"));
			try {
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
				while (timeouts.count() == startingCount && System.nanoTime() < deadline) {
					Thread.sleep(20);
				}
				assertThat(timeouts.count()).isGreaterThan(startingCount);
				assertThat(response.isDone()).isFalse();
				assertBalance(sender, "10.00");
				assertBalance(recipient, "0.00");
				assertPosted(sender, 0);
			} finally {
				connection.rollback();
			}
			response.get(10, TimeUnit.SECONDS).andExpect(status().isOk());
		}
		assertBalance(sender, "7.00");
		assertBalance(recipient, "3.00");
		assertPosted(sender, 1);
	}

	@Test
	void simultaneousSpendingCannotOverdrawAndReconciliationSeesConsistentSnapshots() throws Exception {
		var sender = customer();
		var one = customer();
		var two = customer();
		var three = customer();
		fund(sender, "100");
		var results = concurrent(
				() -> statusOf(transfer(sender, one, "40", "one")),
				() -> statusOf(transfer(sender, two, "40", "two")),
				() -> statusOf(transfer(sender, three, "40", "three")),
				() -> {
					for (int check = 0; check < 8; check++) {
						assertThat(reconciliation.verify().clean()).isTrue();
					}
					return 0;
				});
		assertThat(results).containsExactlyInAnyOrder(200, 200, 422, 0);
		assertBalance(sender, "20.00");
		assertThat(balance(one).add(balance(two)).add(balance(three))).isEqualByComparingTo("80.00");
		assertPosted(sender, 2);
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void scopesConcurrentDuplicatesAndSerializesIncomingAndOppositeTransfers() throws Exception {
		var one = customer();
		var two = customer();
		var three = customer();
		fund(one, "50");
		fund(two, "50");
		var responses = concurrent(
				() -> receipt(transfer(one, two, "15", "shared")),
				() -> receipt(transfer(one, two, "15.00", "shared")),
				() -> receipt(transfer(two, one, "5", "shared")),
				() -> receipt(transfer(one, three, "1", "three-from-one")),
				() -> receipt(transfer(two, three, "2", "three-from-two")));
		assertThat(responses.get(0)).isEqualTo(responses.get(1));
		assertThat(responses.get(2)).isNotEqualTo(responses.getFirst());
		assertBalance(one, "39.00");
		assertBalance(two, "58.00");
		assertBalance(three, "3.00");
		assertPosted(one, 2);
		assertPosted(two, 2);
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void ordersTiedTimestampsAndReturnsOnlyTheCallersPaginatedIncomingAndOutgoingHistory() throws Exception {
		var one = customer();
		var two = customer();
		var other = customer();
		fund(one, "15");
		fund(other, "20");
		String outgoing = receipt(transfer(one, two, "5", "out"));
		String unrelated = receipt(transfer(other, two, "1", "other"));
		String incoming = receipt(transfer(two, one, "2", "in"));
		var first = body(mvc.perform(as(one, get(HISTORY).param("size", "2"))).andExpect(status().isOk())
				.andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.totalElements").value(3))
				.andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.transactions.length()").value(2))
				.andExpect(jsonPath("$.transactions[0].transactionReference").value(incoming))
				.andExpect(jsonPath("$.transactions[0].direction").value("INCOMING"))
				.andExpect(jsonPath("$.transactions[0].counterpartyAccountNumber").value(two.number()))
				.andExpect(jsonPath("$.transactions[0].amount").value("2.00"))
				.andExpect(jsonPath("$.transactions[1].transactionReference").value(outgoing))
				.andExpect(jsonPath("$.transactions[1].direction").value("OUTGOING")));
		assertThat(first.toString()).doesNotContain(unrelated, other.number(), "accountId");
		mvc.perform(as(one, get(HISTORY).param("page", "1").param("size", "2"))).andExpect(status().isOk())
				.andExpect(jsonPath("$.transactions.length()").value(1))
				.andExpect(jsonPath("$.transactions[0].counterpartyAccountNumber").value(treasuryNumber()));
		mvc.perform(as(one, get(HISTORY).param("page", "2147483647").param("size", "30")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.transactions").isEmpty());
		for (String invalid : List.of("-1", "", "a", "2147483648")) {
			mvc.perform(as(one, get(HISTORY).param("page", invalid))).andExpect(status().isBadRequest());
		}
		for (String invalid : List.of("0", "31")) {
			mvc.perform(as(one, get(HISTORY).param("size", invalid))).andExpect(status().isBadRequest());
		}
	}

	@Test
	void fundsOnlyThroughTheOperatorCommandAndRecordsAnAuditableOpeningAndImmutableHistory() throws Exception {
		var recipient = customer();
		mvc.perform(post("/fastpay/dev/funding")).andExpect(status().isUnauthorized());
		mvc.perform(as(recipient, post("/fastpay/dev/funding"))).andExpect(status().isForbidden());
		String key = UUID.randomUUID().toString();
		runFunding(recipient, "5", key);
		runFunding(recipient, "5.00", key);
		assertBalance(recipient, "5.00");
		long funding = jdbc.queryForObject("SELECT id FROM transfers WHERE destination_account_id=? AND transaction_type='DEV_FUNDING'",
				Long.class, recipient.accountId());
		assertBalancedLedger(funding);
		assertThat(jdbc.queryForObject("SELECT opening_balance FROM accounts WHERE kind='SIMULATOR_RESERVE'", BigDecimal.class))
				.isEqualByComparingTo("1000000.00");
		assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET opening_balance=1 WHERE id=?", recipient.accountId()))
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET balance=-1 WHERE id=?", recipient.accountId()))
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE transfers SET amount=1 WHERE id=?", funding)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM transfers WHERE id=?", funding)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET amount=1 WHERE transfer_id=?", funding))
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries WHERE transfer_id=?", funding)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM accounts WHERE id=?", recipient.accountId())).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM transfer_requests WHERE transfer_id=?", funding)).isInstanceOf(DataAccessException.class);
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void runsTheOneShotFundingCommandAgainstMySql() {
		var recipient = customer();
		FastPayApplication.main(new String[] {
				"--spring.profiles.active=dev", "--fastpay.banking.dev-funding.enabled=true",
				"--spring.datasource.url=" + mysql.getJdbcUrl(), "--spring.datasource.username=" + mysql.getUsername(),
				"--spring.datasource.password=" + mysql.getPassword(),
				"--FASTPAY_JWT_SIGNING_KEY=" + signingKey, "--FASTPAY_MPIN_PEPPER=" + mpinPepper,
				"--fastpay.onboarding.postal-directory=classpath:postal/fixture.tsv",
				"--fastpay.banking.reconciliation.cron=-", "--fund-account=" + recipient.number(),
				"--fund-amount=2.75", "--fund-key=" + UUID.randomUUID()
		});
		assertBalance(recipient, "2.75");
		assertThat(count("SELECT COUNT(*) FROM transfers WHERE destination_account_id=? AND transaction_type='DEV_FUNDING'",
				recipient.accountId())).isOne();
	}

	@Test
	void detectsDiscrepanciesWithoutAlteringBalances() {
		var customer = customer();
		assertThat(reconciliation.verify().clean()).isTrue();
		jdbc.update("UPDATE accounts SET balance=1.00 WHERE id=?", customer.accountId());
		try {
			assertThat(reconciliation.verify().balanceMismatches()).isOne();
			assertBalance(customer, "1.00");
		} finally {
			jdbc.update("UPDATE accounts SET balance=0.00 WHERE id=?", customer.accountId());
		}
	}

	@Test
	void detectsIncompleteLedgerEvenWhenEveryStoredBalanceMatchesItsLedger() throws Exception {
		var sender = customer();
		var recipient = customer();
		fund(sender, "1");
		String reference = UUID.randomUUID().toString();
		jdbc.update("""
				INSERT INTO transfers (public_id, source_account_id, destination_account_id, amount, currency, posted_at)
				VALUES (?, ?, ?, 1.00, 'INR', UTC_TIMESTAMP(6))
				""", reference, sender.accountId(), recipient.accountId());
		try {
			var report = reconciliation.verify();
			assertThat(report.transferMismatches()).isOne();
			assertThat(report.balanceMismatches()).isZero();
		} finally {
			new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
				jdbc.update("""
						INSERT INTO ledger_entries (transfer_id, account_id, direction, amount, currency, created_at)
						SELECT id, source_account_id, 'OUTGOING', amount, currency, posted_at FROM transfers WHERE public_id=?
						UNION ALL
						SELECT id, destination_account_id, 'INCOMING', amount, currency, posted_at FROM transfers WHERE public_id=?
						""", reference, reference);
				jdbc.update("UPDATE accounts SET balance=0.00 WHERE id=?", sender.accountId());
				jdbc.update("UPDATE accounts SET balance=1.00 WHERE id=?", recipient.accountId());
			});
		}
		assertThat(reconciliation.verify().clean()).isTrue();
	}

	@Test
	void enforcesIndependentReadAndTransferRateLimitsPerUser() throws Exception {
		var sender = customer();
		var recipient = customer();
		for (int i = 0; i < 12; i++) {
			transfer(sender, recipient, "1", "unfunded").andExpect(status().isUnprocessableContent());
		}
		transfer(sender, recipient, "1", "unfunded").andExpect(status().isTooManyRequests())
				.andExpect(header().string("Retry-After", "60"));
		for (int i = 0; i < 10; i++) {
			mvc.perform(as(sender, get(BALANCE))).andExpect(status().isOk());
		}
		mvc.perform(as(sender, get(HISTORY))).andExpect(status().isTooManyRequests());
		transfer(recipient, sender, "1", "independent").andExpect(status().isUnprocessableContent());
		mvc.perform(as(recipient, get(HISTORY))).andExpect(status().isOk());
	}

	private Customer customer() {
		return user(true);
	}

	private Customer user(boolean open) {
		String email = UUID.randomUUID() + "@example.com";
		jdbc.update("INSERT INTO users (email,password_hash,created_at) VALUES (?, 'unused', UTC_TIMESTAMP(6))", email);
		long userId = jdbc.queryForObject("SELECT id FROM users WHERE email=?", Long.class, email);
		StringBuilder number = new StringBuilder("ZZ");
		long remaining = userId;
		for (int digit = 0; digit < 10; digit++) {
			number.append(ALPHABET.charAt((int) (remaining % ALPHABET.length())));
			remaining /= ALPHABET.length();
		}
		long accountId = 0;
		if (open) {
			jdbc.update("""
					INSERT INTO accounts (account_number,user_id,kind,status,currency,created_at)
					VALUES (?,?,'CUSTOMER','ACTIVE','INR',UTC_TIMESTAMP(6))
					""", number.toString(), userId);
			accountId = jdbc.queryForObject("SELECT id FROM accounts WHERE user_id=?", Long.class, userId);
		}
		var now = Instant.now();
		var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience)).subject(Long.toString(userId))
				.issuedAt(now).expiresAt(now.plusSeconds(300)).build();
		var token = jwt.encode(JwtEncoderParameters.from(claims)).getTokenValue();
		return new Customer(userId, accountId, number.toString(), token);
	}

	private void fund(Customer recipient, String amount) throws Exception {
		runFunding(recipient, amount, UUID.randomUUID().toString());
	}

	private void runFunding(Customer recipient, String amount, String key) {
		new DevelopmentFunding(payments).run(new DefaultApplicationArguments(
				"--fund-account=" + recipient.number(), "--fund-amount=" + amount, "--fund-key=" + key));
	}

	private String payload(String accountNumber, String amount) {
		return json.createObjectNode().put("recipientAccountNumber", accountNumber).put("amount", amount).toString();
	}

	private ResultActions transfer(Customer sender, Customer recipient, String amount, String key) throws Exception {
		return payment(sender, payload(recipient.number(), amount), key);
	}

	private ResultActions payment(Customer sender, String payload, String key) throws Exception {
		return mvc.perform(as(sender, post(TRANSFERS).contentType(MediaType.APPLICATION_JSON)
				.header("Idempotency-Key", key).content(payload)));
	}

	private static MockHttpServletRequestBuilder as(Customer customer, MockHttpServletRequestBuilder request) {
		return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token());
	}

	private JsonNode body(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	private String receipt(ResultActions result) throws Exception {
		return body(result.andExpect(status().isOk())).path("transactionReference").stringValue();
	}

	private static int statusOf(ResultActions result) {
		return result.andReturn().getResponse().getStatus();
	}

	private static void assertRecipientUnavailable(ResultActions result) throws Exception {
		result.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("RECIPIENT_UNAVAILABLE"));
	}

	private long count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Long.class, args);
	}

	private BigDecimal balance(Customer customer) {
		return jdbc.queryForObject("SELECT balance FROM accounts WHERE id=?", BigDecimal.class, customer.accountId());
	}

	private void assertBalance(Customer customer, String expected) {
		assertThat(balance(customer)).isEqualByComparingTo(expected);
	}

	private void assertPosted(Customer sender, int expected) {
		var transfers = jdbc.queryForList("SELECT id FROM transfers WHERE source_account_id=?", Long.class, sender.accountId());
		assertThat(transfers).hasSize(expected).allSatisfy(this::assertBalancedLedger);
	}

	private String treasuryNumber() {
		String number = jdbc.queryForObject("SELECT account_number FROM accounts WHERE treasury_slot=1", String.class);
		assertThat(AccountNumberGenerator.isValid(number)).isTrue();
		return number;
	}

	private void assertBalancedLedger(long transfer) {
		assertThat(count("SELECT COUNT(*) FROM ledger_entries WHERE transfer_id=?", transfer)).isEqualTo(2);
		assertThat(jdbc.queryForObject("""
				SELECT SUM(CASE WHEN direction='INCOMING' THEN amount ELSE -amount END) FROM ledger_entries WHERE transfer_id=?
				""", BigDecimal.class, transfer)).isEqualByComparingTo("0.00");
	}

	@SafeVarargs
	private static <T> List<T> concurrent(Callable<T>... tasks) throws Exception {
		var start = new CountDownLatch(1);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var futures = new ArrayList<java.util.concurrent.Future<T>>();
			for (var task : tasks) {
				futures.add(executor.submit(() -> {
					start.await();
					return task.call();
				}));
			}
			start.countDown();
			var results = new ArrayList<T>();
			for (var future : futures) {
				results.add(future.get(30, TimeUnit.SECONDS));
			}
			return results;
		}
	}

	private enum FailureStage { DEBIT, CREDIT, TRANSFER, LEDGER, RESERVATION }

	private record Customer(long userId, long accountId, String number, String token) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FixedClock {
		@Bean
		@Primary
		Clock bankingTestClock() {
			return Clock.fixed(Instant.parse(POSTED_AT), ZoneOffset.UTC);
		}
	}
}
