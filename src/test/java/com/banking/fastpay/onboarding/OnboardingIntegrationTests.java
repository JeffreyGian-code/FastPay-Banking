package com.banking.fastpay.onboarding;

import com.banking.fastpay.MySqlTestConfiguration;
import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.banking.fastpay.onboarding.OnboardingValidationTests.MPIN;
import static com.banking.fastpay.onboarding.AccountNumberGeneratorTests.FORMAT;
import static com.banking.fastpay.onboarding.OnboardingValidationTests.validPayload;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"fastpay.onboarding.postal-directory=classpath:postal/fixture.tsv",
		"fastpay.onboarding.rate-limit.attempts=3",
		"fastpay.onboarding.rate-limit.window-seconds=60"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({MySqlTestConfiguration.class, OnboardingIntegrationTests.TestClockConfiguration.class})
class OnboardingIntegrationTests {
	private static final String ACCOUNTS = "/fastpay/accounts";
	private static final String USERS_ME = "/fastpay/users/me";
	private static final String PASSWORD = "Abcd12";
	private static final Instant NOW = Instant.parse("2026-12-08T18:30:10Z");
	private static final LocalDateTime RECORDED_AT = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired private MockMvc mvc;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private AccountCreationService service;
	@Autowired private JwtEncoder jwtEncoder;
	@Autowired private TestClock clock;
	@Value("${FASTPAY_MPIN_PEPPER}") private String pepper;
	@Value("${fastpay.jwt.issuer}") private String issuer;
	@Value("${fastpay.jwt.audience}") private String audience;
	@LocalServerPort private int port;
	@MockitoSpyBean private MpinHasher hasher;
	@MockitoSpyBean private AccountNumberGenerator numbers;

	@Test
	void createsAllRecordsWithServerControlledOwnershipDefaultsAndTimestamps() throws Exception {
		var user = registerAndLogIn();
		var other = registerAndLogIn();
		var payload = validPayload().put("analyticsConsent", true).put("userId", other.id())
				.put("accountId", 234).put("accountNumber", "AAAAAAAAAAAA").put("balance", 99)
				.put("status", "FROZEN").put("accountType", "CURRENT").put("currency", "USD")
				.put("createdAt", "2010-01-01T00:00:00Z").put("age", 99);
		var response = create(user, payload).andExpect(status().isCreated())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(jsonPath("$.accountType").value("SAVINGS")).andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.currency").value("INR")).andExpect(jsonPath("$.balance").value(0))
				.andReturn().getResponse().getContentAsString();
		var json = JSON.readTree(response);
		assertThat(json.size()).isEqualTo(5);
		String accountNumber = json.path("accountNumber").stringValue();
		assertThat(accountNumber).matches(FORMAT).isNotEqualTo("AAAAAAAAAAAA");
		assertThat(json.has("accountPublicId")).isFalse();
		assertThat(jdbc.queryForMap("SELECT * FROM accounts WHERE user_id=?", user.id()))
				.containsEntry("account_number", accountNumber).containsEntry("kind", "CUSTOMER")
				.containsEntry("account_type", "SAVINGS").containsEntry("status", "ACTIVE")
				.containsEntry("currency", "INR").containsEntry("balance", new java.math.BigDecimal("0.00"))
				.containsEntry("created_at", RECORDED_AT);
		var profile = jdbc.queryForMap("SELECT * FROM customer_profiles WHERE user_id=?", user.id());
		assertThat(profile).containsEntry("first_name", "आशा-Marie").containsEntry("middle_name", null)
				.containsEntry("city", "Connaught Place SO").containsEntry("state_code", "DL")
				.containsEntry("country_code", "IN").containsEntry("postal_code", "110001")
				.containsEntry("created_at", RECORDED_AT).containsEntry("updated_at", RECORDED_AT)
				.doesNotContainKey("age");
		LocalDate birthDate = jdbc.queryForObject("SELECT date_of_birth FROM customer_profiles WHERE user_id=?",
				(row, index) -> row.getObject(1, LocalDate.class), user.id());
		assertThat(birthDate).isEqualTo(LocalDate.of(2008, 12, 9));

		String hash = credential(user);
		assertThat(hash).startsWith("{bcrypt-hmac-sha256-v1}").isNotEqualTo(MPIN);
		String bcryptHash = hash.substring(hash.indexOf('}') + 1);
		assertThat(new BCryptPasswordEncoder().matches(MPIN, bcryptHash)).isFalse();
		var mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(java.util.Base64.getDecoder().decode(pepper), "HmacSHA256"));
		String prehash = java.util.Base64.getEncoder().encodeToString(mac.doFinal(MPIN.getBytes(US_ASCII)));
		assertThat(new BCryptPasswordEncoder().matches(prehash, bcryptHash)).isTrue();
		assertThat(response).doesNotContainIgnoringCase("mpin").doesNotContain(MPIN, hash, payload.path("addressLine").stringValue());
		assertThat(jdbc.queryForList("""
				SELECT c.created_at, c.updated_at FROM account_credentials c JOIN accounts a ON a.id=c.account_id
				WHERE a.user_id=?
				""", user.id())).singleElement().satisfies(row -> assertThat(row)
				.containsEntry("created_at", RECORDED_AT).containsEntry("updated_at", RECORDED_AT));
		assertConsents(user, true);
		assertRecords(user, 1);
		assertRecords(other, 0);
		read(user, ACCOUNTS + "/me").andExpect(status().isOk())
				.andExpect(jsonPath("$.accountNumber").value(accountNumber))
				.andExpect(jsonPath("$.accountPublicId").doesNotExist());
		read(other, ACCOUNTS + "/me?accountNumber=" + accountNumber).andExpect(status().isForbidden());
		read(other, USERS_ME + "?userId=" + user.id()).andExpect(status().isOk())
				.andExpect(jsonPath("$.onboardingStatus").value("REQUIRED"));
		mvc.perform(patch(ACCOUNTS + "/" + accountNumber).header(HttpHeaders.AUTHORIZATION, other.authorization())
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CLOSED\"}"))
				.andExpect(status().isForbidden());
		read(user, ACCOUNTS + "/me").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
		assertRecords(other, 0);
	}

	@Test
	void defaultsAnalyticsToDeclinedAndSaltsIdenticalMpinsIndependently() throws Exception {
		var first = registerAndLogIn();
		var second = registerAndLogIn();
		create(first, validPayload()).andExpect(status().isCreated());
		create(second, validPayload().put("analyticsConsent", false)).andExpect(status().isCreated());
		assertConsents(first, false);
		assertConsents(second, false);
		assertThat(credential(first)).isNotEqualTo(credential(second));
	}

	@Test
	void retrievesLiveStatusAndProtectsAccountDetailsUntilTheAccountIsActive() throws Exception {
		var user = registerAndLogIn();
		read(user, USERS_ME).andExpect(status().isOk()).andExpect(jsonPath("$.accountExists").value(false))
				.andExpect(jsonPath("$.onboardingStatus").value("REQUIRED")).andExpect(jsonPath("$.accountStatus").isEmpty());
		read(user, ACCOUNTS + "/me").andExpect(status().isForbidden());
		create(user, validPayload()).andExpect(status().isCreated());
		read(user, USERS_ME).andExpect(status().isOk()).andExpect(jsonPath("$.accountExists").value(true))
				.andExpect(jsonPath("$.onboardingStatus").value("COMPLETED")).andExpect(jsonPath("$.accountStatus").value("ACTIVE"));
		read(user, ACCOUNTS + "/me").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
		jdbc.update("UPDATE accounts SET status='FROZEN' WHERE user_id=?", user.id());
		read(user, USERS_ME).andExpect(status().isOk()).andExpect(jsonPath("$.accountExists").value(true))
				.andExpect(jsonPath("$.onboardingStatus").value("COMPLETED")).andExpect(jsonPath("$.accountStatus").value("FROZEN"));
		read(user, ACCOUNTS + "/me").andExpect(status().isForbidden());
		create(user, validPayload()).andExpect(status().isConflict());
		assertRecords(user, 1);
	}

	@Test
	void preservesLegacyAccountsWithoutProfilesAndRejectsReplacement() throws Exception {
		var user = registerAndLogIn();
		jdbc.update("""
				INSERT INTO accounts (account_number,user_id,kind,status,currency,created_at)
				VALUES (?,?,'CUSTOMER','CLOSED','INR',?)
				""", new AccountNumberGenerator().generate(), user.id(), RECORDED_AT);
		read(user, USERS_ME).andExpect(status().isOk()).andExpect(jsonPath("$.accountExists").value(true))
				.andExpect(jsonPath("$.accountStatus").value("CLOSED"));
		create(user, validPayload()).andExpect(status().isConflict());
		read(user, ACCOUNTS + "/me").andExpect(status().isForbidden());
		assertThat(count("accounts", user)).isOne();
		assertThat(count("customer_profiles", user)).isZero();
		assertThat(count("user_consents", user)).isZero();
	}

	@Test
	void rejectsMissingInvalidExpiredAndNonexistentUserCredentials() throws Exception {
		var user = registerAndLogIn();
		Instant expired = Instant.now().minusSeconds(90);
		for (String token : new String[] {null, "invalid", sign(user.id(), expired), sign(Long.MAX_VALUE, Instant.now().plusSeconds(60))}) {
			var creation = post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content(validPayload().toString());
			var statusRequest = get(USERS_ME);
			if (token != null) {
				creation.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
				statusRequest.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			}
			mvc.perform(creation).andExpect(status().isUnauthorized())
					.andExpect(result -> assertThat(result.getHandler()).isNull());
			mvc.perform(statusRequest).andExpect(status().isUnauthorized());
			var accountRequest = get(ACCOUNTS + "/me");
			if (token != null) {
				accountRequest.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			}
			mvc.perform(accountRequest).andExpect(status().isUnauthorized());
		}
		assertRecords(user, 0);
		assertThat(count("onboarding_rate_limits", user)).isZero();
		verifyNoInteractions(hasher, numbers);
	}

	@Test
	void rejectsDeletedUserTokensBeforeAnyProtectedHandler() throws Exception {
		var user = registerAndLogIn();
		read(user, "/fastpay/onboarding/reference").andExpect(status().isOk());
		jdbc.update("DELETE FROM users WHERE id = ?", user.id());
		for (String path : List.of(USERS_ME, ACCOUNTS + "/me", "/fastpay/onboarding/reference",
				"/fastpay/locations/postal-codes")) {
			read(user, path).andExpect(status().isUnauthorized())
					.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
					.andExpect(result -> assertThat(result.getHandler()).isNull());
		}
		create(user, validPayload()).andExpect(status().isUnauthorized())
				.andExpect(result -> assertThat(result.getHandler()).isNull());
		assertRecords(user, 0);
		assertThat(count("onboarding_rate_limits", user)).isZero();
		verifyNoInteractions(hasher, numbers);
	}

	@Test
	void returnsPostalOptionsAndCurrentPolicyToAuthenticatedUsers() throws Exception {
		var user = registerAndLogIn();
		read(user, "/fastpay/onboarding/reference").andExpect(status().isOk())
				.andExpect(jsonPath("$.states.length()").value(36))
				.andExpect(jsonPath("$.privacyPolicy.version").value(PrivacyPolicy.CURRENT.version()))
				.andExpect(jsonPath("$.privacyPolicy.notice").isString())
				.andExpect(jsonPath("$.businessTimezone").value("Asia/Kolkata"));
		String lookup = "/fastpay/locations/postal-codes?countryCode=IN&stateCode=DL&postalCode=110001";
		read(user, lookup).andExpect(status().isOk()).andExpect(jsonPath("$[*].name")
				.value(org.hamcrest.Matchers.contains("Connaught Place SO", "New Delhi GPO")));
		read(user, lookup.replace("stateCode=DL", "stateCode=MH")).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void invalidBodiesIneligibleCustomersAndStalePolicyCreateNoRecords() throws Exception {
		var user = registerAndLogIn();
		create(user, validPayload().put("mpin", 278190).put("confirmMpin", 278190)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		create(user, validPayload().put("dateOfBirth", "2008-12-10")).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("AGE_INELIGIBLE"));
		create(user, validPayload().put("policyVersion", "previous")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STALE_PRIVACY_POLICY"));
		assertRecords(user, 0);
	}

	@Test
	void oversizedOnboardingAndInvalidPostalQueriesAreRejectedWithoutOnboardingWrites() throws Exception {
		var user = registerAndLogIn();
		create(user, validPayload().put("addressLine", "a".repeat(16384))).andExpect(status().isPayloadTooLarge())
				.andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"));
		read(user, "/fastpay/locations/postal-codes?countryCode=IN&stateCode=DL").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		read(user, "/fastpay/locations/postal-codes?countryCode=IN&stateCode=DL&postalCode=12345")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		assertRecords(user, 0);
		verifyNoInteractions(hasher, numbers);
	}

	@Test
	void directServiceInvocationRequiresAnAuthenticatedIdentity() throws Exception {
		var user = registerAndLogIn();
		var request = OnboardingRequest.fromJson(validPayload().put("userId", user.id()));
		assertThatThrownBy(() -> service.create(request)).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
		assertRecords(user, 0);
	}

	@Test
	void directServiceInvocationChecksBusinessRulesBeforeHashingOrWriting() throws Exception {
		var user = registerAndLogIn();
		var principal = mock(AuthenticatedUser.class);
		when(principal.userId()).thenReturn(user.id());
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
		SecurityContextHolder.setContext(context);
		try {
			var request = OnboardingRequest.fromJson(validPayload().put("confirmMpin", "036745"));
			assertThatThrownBy(() -> service.create(request)).isInstanceOf(ApiException.class)
					.hasMessage("The MPIN entries must match.");
		} finally {
			SecurityContextHolder.clearContext();
		}
		verifyNoInteractions(hasher, numbers);
		assertRecords(user, 0);
	}

	@Test
	void concurrentCreatesAllowOneCommitAndSequentialRetryCannotCreateAnotherAccount() throws Exception {
		var user = registerAndLogIn();
		var bothValidated = new CountDownLatch(2);
		doAnswer(call -> {
			bothValidated.countDown();
			if (!bothValidated.await(15, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Both requests must pass validation before either writes.");
			}
			return call.callRealMethod();
		}).when(hasher).hash(MPIN);
		var request = creationRequest(user);
		try (var client = HttpClient.newHttpClient()) {
			var first = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
			var second = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
			CompletableFuture.allOf(first, second).get(22, TimeUnit.SECONDS);
			assertThat(List.of(first.join().statusCode(), second.join().statusCode())).containsExactlyInAnyOrder(201, 409);
		}
		create(user, validPayload()).andExpect(status().isConflict());
		assertRecords(user, 1);
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO accounts (account_number,user_id,kind,status,currency,created_at)
				VALUES (?,?,'CUSTOMER','ACTIVE','INR',?)
				""", new AccountNumberGenerator().generate(), user.id(), RECORDED_AT)).isInstanceOf(DuplicateKeyException.class);
	}

	@Test
	void databaseEnforcesValidUniqueImmutableNumbersAndReservesDeletedNumbers() throws Exception {
		var first = registerAndLogIn();
		var second = registerAndLogIn();
		String number = "DDDDDDDDDDDD";
		insertAccount(first, number);
		assertThatThrownBy(() -> insertAccount(second, number)).isInstanceOf(DuplicateKeyException.class);
		assertThatThrownBy(() -> insertAccount(second, null)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> insertAccount(second, "IIIIIIIIIIII"))
				.hasMessageContaining("chk_accounts_account_number");
		assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET account_number=? WHERE user_id=?",
				"EEEEEEEEEEEE", first.id())).hasMessageContaining("Account numbers are immutable");
		jdbc.update("DELETE FROM accounts WHERE user_id=?", first.id());
		assertThatThrownBy(() -> insertAccount(second, number)).isInstanceOf(DuplicateKeyException.class);
		doReturn(number, "EEEEEEEEEEEE").when(numbers).generate();
		create(second, validPayload()).andExpect(status().isCreated())
				.andExpect(jsonPath("$.accountNumber").value("EEEEEEEEEEEE"));
		verify(numbers, times(2)).generate();
	}

	@Test
	void exhaustsFiveCollisionsWithoutPersistingAnyOnboardingRecords() throws Exception {
		var existing = registerAndLogIn();
		var user = registerAndLogIn();
		String occupied = "FFFFFFFFFFFF";
		insertAccount(existing, occupied);
		doReturn(occupied).when(numbers).generate();
		create(user, validPayload()).andExpect(status().isInternalServerError());
		verify(numbers, times(5)).generate();
		assertRecords(user, 0);
	}

	@Test
	void simultaneousAccountsRecoverWhenBothFirstAttemptsUseTheSameNumber() throws Exception {
		var first = registerAndLogIn();
		var second = registerAndLogIn();
		String shared = "HHHHHHHHHHHH";
		String replacement = "JJJJJJJJJJJJ";
		var ready = new CountDownLatch(2);
		var calls = new java.util.concurrent.atomic.AtomicInteger();
		doAnswer(call -> {
			if (calls.incrementAndGet() > 2) {
				return replacement;
			}
			ready.countDown();
			assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
			return shared;
		}).when(numbers).generate();
		try (var client = HttpClient.newHttpClient()) {
			var one = client.sendAsync(creationRequest(first), HttpResponse.BodyHandlers.ofString());
			var two = client.sendAsync(creationRequest(second), HttpResponse.BodyHandlers.ofString());
			CompletableFuture.allOf(one, two).get(22, TimeUnit.SECONDS);
			assertThat(one.join().statusCode()).isEqualTo(201);
			assertThat(two.join().statusCode()).isEqualTo(201);
			assertThat(List.of(JSON.readTree(one.join().body()).path("accountNumber").stringValue(),
					JSON.readTree(two.join().body()).path("accountNumber").stringValue()))
					.containsExactlyInAnyOrder(shared, replacement);
		}
		verify(numbers, times(3)).generate();
		assertRecords(first, 1);
		assertRecords(second, 1);
	}

	@ParameterizedTest
	@ValueSource(strings = {"accounts", "customer_profiles", "user_consents", "account_credentials"})
	void databaseFailureAtAnyWriteRollsBackAndReturnsGenericError(String table) throws Exception {
		var user = registerAndLogIn();
		String number = switch (table) {
			case "accounts" -> "PPPPPPPPPPPP";
			case "customer_profiles" -> "QQQQQQQQQQQQ";
			case "user_consents" -> "RRRRRRRRRRRR";
			case "account_credentials" -> "SSSSSSSSSSSS";
			default -> throw new IllegalArgumentException(table);
		};
		doReturn(number).when(numbers).generate();
		String check = table.equals("user_consents")
				? "recorded_at <> '2026-12-08 18:30:11' OR consent_type <> 'ANALYTICS'"
				: "created_at <> '2026-12-08 18:30:11'";
		jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT chk_test_onboarding_failure CHECK (" + check + ")");
		try {
			clock.current.set(NOW.plusSeconds(1));
			var response = create(user, validPayload()).andExpect(status().isInternalServerError())
					.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
					.andExpect(jsonPath("$.message").value("The request could not be completed."))
					.andReturn().getResponse();
			assertThat(response.getContentAsString()).doesNotContain("chk_test_onboarding_failure", "SQLException", MPIN, "trace");
			assertRecords(user, 0);
			verify(numbers, times(1)).generate();
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM issued_account_numbers WHERE account_number=?",
					Long.class, number)).isZero();
		} finally {
			clock.current.set(NOW);
			jdbc.execute("ALTER TABLE " + table + " DROP CHECK chk_test_onboarding_failure");
		}
		create(user, validPayload()).andExpect(status().isCreated()).andExpect(jsonPath("$.accountNumber").value(number));
		assertRecords(user, 1);
	}

	private void insertAccount(TestUser user, String accountNumber) {
		jdbc.update("""
				INSERT INTO accounts (account_number,user_id,kind,status,currency,created_at)
				VALUES (?,?,'CUSTOMER','ACTIVE','INR',?)
				""", accountNumber, user.id(), RECORDED_AT);
	}

	@Test
	void rateLimitCountsMalformedRequestsAndResetsForTheNextWindow() throws Exception {
		var user = registerAndLogIn();
		for (int attempt = 0; attempt < 3; attempt++) {
			mvc.perform(post(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, user.authorization())
					.contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isBadRequest());
		}
		create(user, validPayload()).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
				.andExpect(header().string(HttpHeaders.RETRY_AFTER, "50"));
		assertRecords(user, 0);
		try {
			clock.current.set(NOW.plusSeconds(60));
			create(user, validPayload()).andExpect(status().isCreated());
			assertRecords(user, 1);
		} finally {
			clock.current.set(NOW);
		}
	}

	private TestUser registerAndLogIn() throws Exception {
		String email = UUID.randomUUID() + "@example.com";
		var credentials = JSON.createObjectNode().put("email", email).put("password", PASSWORD);
		mvc.perform(post("/fastpay/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content(credentials.deepCopy().put("confirmPassword", PASSWORD).toString())).andExpect(status().isCreated());
		var login = mvc.perform(post("/fastpay/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(credentials.toString())).andExpect(status().isOk()).andReturn().getResponse();
		long userId = jdbc.queryForObject("SELECT id FROM users WHERE email=?", Long.class, email);
		return new TestUser(userId, "Bearer " + JSON.readTree(login.getContentAsString()).path("accessToken").stringValue());
	}

	private String sign(long id, Instant expiry) {
		var claims = JwtClaimsSet.builder().subject(Long.toString(id)).issuer(issuer).audience(List.of(audience))
				.issuedAt(expiry.minusSeconds(900)).expiresAt(expiry).build();
		var header = org.springframework.security.oauth2.jwt.JwsHeader.with(
				org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build();
		return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	private ResultActions create(TestUser user, ObjectNode payload) throws Exception {
		return mvc.perform(post(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, user.authorization())
				.contentType(MediaType.APPLICATION_JSON).content(payload.toString()));
	}

	private HttpRequest creationRequest(TestUser user) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + ACCOUNTS))
				.timeout(Duration.ofSeconds(20)).header(HttpHeaders.AUTHORIZATION, user.authorization())
				.header(HttpHeaders.CONTENT_TYPE, "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(validPayload().toString())).build();
	}

	private ResultActions read(TestUser user, String path) throws Exception {
		return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, user.authorization()));
	}

	private long count(String table, TestUser user) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Long.class, user.id());
	}

	private void assertRecords(TestUser user, int expectedAccounts) {
		assertThat(count("accounts", user)).isEqualTo(expectedAccounts);
		assertThat(count("customer_profiles", user)).isEqualTo(expectedAccounts);
		assertThat(count("user_consents", user)).isEqualTo(expectedAccounts * 2L);
		assertThat(jdbc.queryForObject("""
				SELECT COUNT(*) FROM account_credentials c JOIN accounts a ON a.id=c.account_id WHERE a.user_id=?
				""", Long.class, user.id())).isEqualTo(expectedAccounts);
	}

	private String credential(TestUser user) {
		return jdbc.queryForObject("""
				SELECT c.mpin_hash FROM account_credentials c JOIN accounts a ON a.id=c.account_id WHERE a.user_id=?
				""", String.class, user.id());
	}

	private void assertConsents(TestUser user, boolean analytics) {
		var rows = jdbc.query("""
				SELECT consent_type, policy_version, granted, recorded_at FROM user_consents WHERE user_id=? ORDER BY id
				""", (row, index) -> new Consent(row.getString(1), row.getString(2), row.getBoolean(3),
				row.getObject(4, LocalDateTime.class)), user.id());
		String policy = PrivacyPolicy.CURRENT.version();
		assertThat(rows).containsExactly(new Consent("PRIVACY_POLICY", policy, true, RECORDED_AT),
				new Consent("ANALYTICS", policy, analytics, RECORDED_AT));
	}

	private record Consent(String type, String policy, boolean granted, LocalDateTime recordedAt) {
	}

	private record TestUser(long id, String authorization) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestClockConfiguration {
		@Bean
		@Primary
		TestClock testClock() {
			return new TestClock(new AtomicReference<>(NOW), ZoneOffset.UTC);
		}
	}

	private static final class TestClock extends Clock {
		private final AtomicReference<Instant> current;
		private final ZoneId zone;

		TestClock(AtomicReference<Instant> current, ZoneId zone) {
			this.current = current;
			this.zone = zone;
		}

		@Override public Instant instant() { return current.get(); }
		@Override public ZoneId getZone() { return zone; }
		@Override public Clock withZone(ZoneId newZone) { return new TestClock(current, newZone); }
	}
}
