package com.banking.fastpay.auth;

import com.banking.fastpay.MySqlTestConfiguration;
import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.validation.ConstraintViolationException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(MySqlTestConfiguration.class)
class AuthControllerTests {
	private static final String REGISTER = "/fastpay/auth/register";
	private static final String PASSWORD = "Abcd12";
	private static final String SUCCESS = "registration completed";
	private static final String DUPLICATE = "account already registered";
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	@LocalServerPort
	private int port;

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private AuthService authService;

	@Test
	void anonymousRegistrationCreatesAUserWithAGeneratedIdAndUtcTimestamp() throws Exception {
		String email = newEmail();
		long accountsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM accounts", Long.class);
		var before = Instant.now().truncatedTo(ChronoUnit.MICROS);

		var response = register(" " + email.toUpperCase(Locale.ROOT) + " ", PASSWORD);
		var after = Instant.now();

		assertResponse(response, 201, SUCCESS);
		var user = storedUser(email);
		assertThat(user.id()).isPositive();
		assertThat(user.email()).isEqualTo(email);
		assertThat(user.createdAt().toInstant(ZoneOffset.UTC)).isBetween(before, after);
		assertThat(user.hash()).isNotEqualTo(PASSWORD);
		assertThat(passwordEncoder.matches(PASSWORD, user.hash())).isTrue();
		assertThat(response.body()).doesNotContain(user.hash(), PASSWORD);
		assertThat(response.headers().firstValue("Authorization")).isEmpty();
		assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts", Long.class)).isEqualTo(accountsBefore);

		assertThatThrownBy(() -> jdbc.update("INSERT INTO users (email, password_hash, created_at) VALUES (?, ?, ?)",
				email, user.hash(), user.createdAt())).isInstanceOf(DuplicateKeyException.class);
		assertThat(usersWithEmail(email)).isEqualTo(1);
	}

	@Test
	void identicalPasswordsProduceDifferentSaltedHashes() throws Exception {
		String firstEmail = newEmail();
		String secondEmail = newEmail();
		String password = "Abcd" + "\u00e9".repeat(34);

		var first = register(firstEmail, password);
		var second = register(secondEmail, password);

		assertResponse(first, 201, SUCCESS);
		assertResponse(second, 201, SUCCESS);
		String firstHash = storedUser(firstEmail).hash();
		String secondHash = storedUser(secondEmail).hash();
		assertThat(firstHash).isNotEqualTo(secondHash);
		assertThat(passwordEncoder.matches(password, firstHash)).isTrue();
		assertThat(passwordEncoder.matches(password, secondHash)).isTrue();
	}

	@Test
	void duplicateRegistrationsKeepTheOriginalUserAndHash() throws Exception {
		String email = newEmail();
		assertResponse(register(email, PASSWORD), 201, SUCCESS);
		var original = storedUser(email);

		var exactDuplicate = register(email, "Efgh34");
		var normalizedDuplicate = register(" " + email.toUpperCase(Locale.ROOT) + " ", "Ijkl56");

		assertSafeError(exactDuplicate, 409, "ALREADY_REGISTERED", DUPLICATE);
		assertSafeError(normalizedDuplicate, 409, "ALREADY_REGISTERED", DUPLICATE);
		assertThat(usersWithEmail(email)).isEqualTo(1);
		assertThat(storedUser(email)).isEqualTo(original);
	}

	@Test
	void concurrentRegistrationsForTheSameEmailCreateExactlyOneUser() throws Exception {
		String email = newEmail();
		var request = registrationRequest(registrationJson(email, PASSWORD, PASSWORD));

		var first = CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString());
		var second = CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString());
		CompletableFuture.allOf(first, second).get(20, TimeUnit.SECONDS);

		assertThat(Stream.of(first.join(), second.join())).extracting(HttpResponse::statusCode)
				.containsExactlyInAnyOrder(201, 409);
		var conflict = first.join().statusCode() == 409 ? first.join() : second.join();
		assertSafeError(conflict, 409, "ALREADY_REGISTERED", DUPLICATE);
		assertThat(usersWithEmail(email)).isEqualTo(1);
	}

	@ParameterizedTest
	@MethodSource("invalidRequests")
	void invalidRegistrationReturnsValidationFeedbackAndCreatesNoUser(String json, String expectedMessage)
			throws Exception {
		long before = userCount();

		var response = mvc.perform(post(REGISTER).contentType(MediaType.APPLICATION_JSON).content(json))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"))
				.andReturn().getResponse();

		assertThat(response.getContentAsString()).contains(expectedMessage)
				.doesNotContain(PASSWORD, "Different123", "RegisterRequest", "password_hash");
		assertThat(userCount()).isEqualTo(before);
	}

	static Stream<Arguments> invalidRequests() {
		String fiveCodePoints = "Abc\ud801\udc28!";
		return Stream.of(
				Arguments.of(registrationJson("invalid-email", PASSWORD, PASSWORD), "Enter a valid email address."),
				Arguments.of(registrationJson(newEmail(), "Abcd1", "Abcd1"), "Password must be at least 6 characters long."),
				Arguments.of(registrationJson(newEmail(), fiveCodePoints, fiveCodePoints),
						"Password must be at least 6 characters long."),
				Arguments.of(registrationJson(newEmail(), "Abc123", "Abc123"), "Password must contain at least 4 letters"),
				Arguments.of(registrationJson(newEmail(), PASSWORD, "Different123"), "Passwords do not match."),
				Arguments.of(registrationJson(newEmail(), PASSWORD, null), "Confirm password is required."),
				Arguments.of(JSON.createObjectNode().put("email", newEmail()).put("password", PASSWORD).toString(),
						"Confirm password is required."),
				Arguments.of(registrationJson(newEmail(), null, PASSWORD), "Password is required."),
				Arguments.of(JSON.createObjectNode().put("email", newEmail()).put("password", PASSWORD)
						.put("confirmPassword", 123456).toString(), "Confirm password is required."),
				Arguments.of(registrationJson(null, PASSWORD, PASSWORD), "Email is required."),
				Arguments.of(registrationJson(newEmail(), "Abcd" + "\u00e9".repeat(35), "Abcd" + "\u00e9".repeat(35)),
						"Password must be at most 72 bytes in UTF-8."));
	}

	@Test
	void directServiceCallWithMismatchedPasswordsCreatesNoUser() {
		String email = newEmail();
		long before = userCount();
		var request = new RegisterRequest(email, PASSWORD, "Different123");

		assertThatThrownBy(() -> authService.register(request))
				.isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining("Passwords do not match.");

		assertThat(usersWithEmail(email)).isZero();
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void malformedJsonReturnsASafeErrorAndCreatesNoUser() throws Exception {
		long before = userCount();
		String malformed = """
				{"email":"malformed@example.com","password":"Abcd12","confirmPassword":
				""";

		var response = sendRegistration(malformed);

		assertSafeError(response, 400, "INVALID_INPUT", "Invalid request details.");
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void rejectsOversizedDeclaredAndChunkedRegistrationBodiesWithoutCreatingUsers() throws Exception {
		long before = userCount();
		String body = registrationJson(newEmail(), PASSWORD, PASSWORD) + " ".repeat(16384);
		assertSafeError(sendRegistration(body), 413, "REQUEST_TOO_LARGE", "The request body is too large.");
		var chunked = registrationRequest(HttpRequest.BodyPublishers.ofInputStream(
				() -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
		var response = CLIENT.send(chunked, HttpResponse.BodyHandlers.ofString());
		assertSafeError(response, 413, "REQUEST_TOO_LARGE", "The request body is too large.");
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void rejectsDuplicateKeysAndTrailingJsonWithoutCreatingUsers() throws Exception {
		long before = userCount();
		String body = registrationJson(newEmail(), PASSWORD, PASSWORD);
		String duplicateEmail = "{\"email\":\"hidden@example.com\"," + body.substring(1);
		for (String malformed : new String[] {body + " {}", duplicateEmail}) {
			assertSafeError(sendRegistration(malformed), 400, "INVALID_INPUT", "Invalid request details.");
		}
		assertThat(userCount()).isEqualTo(before);
	}

	@Test
	void databaseWriteFailureReturnsASafeErrorAndCreatesNoUser() throws Exception {
		String email = "write-failure@example.com";
		long before = userCount();
		jdbc.execute("""
				ALTER TABLE users ADD CONSTRAINT chk_test_registration_failure CHECK (email <> 'write-failure@example.com')
				""");
		try {
			var response = register(email, PASSWORD);

			assertSafeError(response, 500, "INTERNAL_ERROR", "The request could not be completed.");
			assertThat(usersWithEmail(email)).isZero();
			assertThat(userCount()).isEqualTo(before);
		} finally {
			jdbc.execute("ALTER TABLE users DROP CHECK chk_test_registration_failure");
		}
	}

	@Test
	void otherRequestsStillRequireAuthentication() throws Exception {
		mvc.perform(get(REGISTER).accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
	}

	@Test
	void anonymousDevelopersCanLoadTheConsoleAndItsAssets() throws Exception {
		for (var path : new String[] {"/dev/index.html", "/dev/developer.css", "/dev/developer.js"}) {
			mvc.perform(get(path)).andExpect(status().isOk());
		}
	}

	private void assertResponse(HttpResponse<String> response, int code, String body) {
		assertThat(response.statusCode()).isEqualTo(code);
		assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/plain");
		assertThat(response.body()).isEqualTo(body);
	}

	private void assertSafeError(HttpResponse<String> response, int statusCode, String code, String message) {
		assertThat(response.statusCode()).isEqualTo(statusCode);
		assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
		var json = JSON.readTree(response.body());
		assertThat(json.size()).isEqualTo(3);
		assertThat(json.path("code").stringValue()).isEqualTo(code);
		assertThat(json.path("message").stringValue()).isEqualTo(message);
		assertThat(response.headers().firstValue("X-Request-Id")).hasValue(json.path("requestId").stringValue());
		assertThat(response.body()).doesNotContain(PASSWORD, "chk_test_registration_failure", "password_hash");
	}

	private HttpResponse<String> register(String email, String password) throws Exception {
		return sendRegistration(registrationJson(email, password, password));
	}

	private HttpResponse<String> sendRegistration(String json) throws Exception {
		return CLIENT.send(registrationRequest(json), HttpResponse.BodyHandlers.ofString());
	}

	private HttpRequest registrationRequest(String json) {
		return registrationRequest(HttpRequest.BodyPublishers.ofString(json));
	}

	private HttpRequest registrationRequest(HttpRequest.BodyPublisher body) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + REGISTER))
				.header("Accept", "application/json, text/plain")
				.header("Content-Type", "application/json")
				.timeout(Duration.ofSeconds(15))
				.POST(body)
				.build();
	}

	private static String registrationJson(String email, String password, String confirmation) {
		return JSON.createObjectNode().put("email", email)
				.put("password", password).put("confirmPassword", confirmation).toString();
	}

	private static String newEmail() {
		return UUID.randomUUID() + "@example.com";
	}

	private StoredUser storedUser(String email) {
		return jdbc.queryForObject("SELECT id, email, password_hash, created_at FROM users WHERE email = ?",
				(row, index) -> new StoredUser(row.getLong("id"), row.getString("email"), row.getString("password_hash"),
						row.getObject("created_at", LocalDateTime.class)), email);
	}

	private long usersWithEmail(String email) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
	}

	private long userCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
	}

	private record StoredUser(long id, String email, String hash, LocalDateTime createdAt) {
	}
}
