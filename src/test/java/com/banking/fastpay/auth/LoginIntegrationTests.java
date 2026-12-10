package com.banking.fastpay.auth;

import com.banking.fastpay.MySqlTestConfiguration;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "management.endpoints.web.exposure.include=health,info")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({MySqlTestConfiguration.class, LoginIntegrationTests.CorsConfiguration.class})
class LoginIntegrationTests {
	private static final String LOGIN = "/fastpay/auth/login";
	private static final String REGISTER = "/fastpay/auth/register";
	private static final String PROTECTED = "/fastpay/users/me";
	private static final String ORIGIN = "https://frontend.example";
	private static final String PASSWORD = " Abcd12 ";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private JwtDecoder decoder;

	@Autowired
	private JwtEncoder encoder;

	@Autowired
	private JwtProperties properties;

	@Test
	void registeredCredentialsIssueAValidTokenWithoutChangingTheDatabase() throws Exception {
		String email = register();
		var user = jdbc.queryForMap("SELECT * FROM users WHERE email = ?", email);
		long users = jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
		long accounts = jdbc.queryForObject("SELECT COUNT(*) FROM accounts", Long.class);
		Instant before = Instant.now().minusSeconds(1);

		var response = login(" " + email.toUpperCase(Locale.ROOT) + " ", PASSWORD)
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
				.andExpect(jsonPath("$.tokenType").value("Bearer"))
				.andExpect(jsonPath("$.expiresInSeconds").value(900))
				.andReturn().getResponse();
		var body = JSON.readTree(response.getContentAsString());
		assertThat(body.size()).isEqualTo(3);
		String accessToken = body.path("accessToken").stringValue();
		var jwt = decoder.decode(accessToken);
		assertThat(jwt.getSubject()).isEqualTo(user.get("id").toString());
		assertThat(jwt.getIssuedAt()).isBetween(before, Instant.now());
		assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
		assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "iss", "aud", "iat", "exp");
		assertThat(jwt.getClaimAsString("iss")).isEqualTo(properties.issuer());
		assertThat(jwt.getAudience()).containsExactly(properties.audience());
		assertThat(jdbc.queryForMap("SELECT * FROM users WHERE email = ?", email)).isEqualTo(user);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(users);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts", Long.class)).isEqualTo(accounts);
		assertThat(response.getContentAsString()).doesNotContain(PASSWORD, email, user.get("password_hash").toString());

		mvc.perform(get(PROTECTED).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
				.andExpect(status().isOk()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
				.andExpect(jsonPath("$.onboardingStatus").value("REQUIRED"));
		mvc.perform(get(PROTECTED)).andExpect(status().isUnauthorized());
	}

	@Test
	void deniesUnclassifiedEndpointsEvenWhenTheCallerIsAuthenticated() throws Exception {
		String email = register();
		var login = login(email, PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
		String bearer = "Bearer " + JSON.readTree(login.getContentAsString()).path("accessToken").stringValue();

		mvc.perform(get("/actuator/health")).andExpect(status().isOk());
		mvc.perform(get("/dev/index.html")).andExpect(status().isOk());
		mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
		mvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, bearer))
				.andExpect(status().isForbidden());
		mvc.perform(get(LOGIN).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
		mvc.perform(get("/error").header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
	}

	@Test
	void permitsConfiguredPreflightWithoutAuthenticatingTheActualRequest() throws Exception {
		mvc.perform(options("/fastpay/accounts").header(HttpHeaders.ORIGIN, ORIGIN)
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN));
		mvc.perform(options("/fastpay/accounts").header(HttpHeaders.ORIGIN, "https://other.example")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")).andExpect(status().isForbidden());
		mvc.perform(options("/actuator/info").header(HttpHeaders.ORIGIN, ORIGIN)
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
				.andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
				.andExpect(result -> assertThat(result.getHandler()).isNull());
		mvc.perform(options("/fastpay/accounts")).andExpect(status().isUnauthorized());
		mvc.perform(post("/fastpay/accounts").header(HttpHeaders.ORIGIN, ORIGIN)
				.contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN));
	}

	@Test
	void incorrectPasswordsAndUnknownEmailsProduceIdenticalResponses() throws Exception {
		String email = register();
		String badPassword = rejectedLogin(email, " abcd12 ");
		String trimmedPassword = rejectedLogin(email, PASSWORD.strip());
		String unknownUser = rejectedLogin(UUID.randomUUID() + "@example.com", PASSWORD);

		assertThat(badPassword).isEqualTo(trimmedPassword).isEqualTo(unknownUser);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"", "null", "{}", "{", "{\"email\":\"user@example.com\",\"password\":\" Abcd12 \"",
			"{\"email\":null,\"password\":\"abc\"}", "{\"password\":\"abc\"}",
			"{\"email\":\"\",\"password\":\"abc\"}", "{\"email\":\"garbage\",\"password\":\"abc\"}",
			"{\"email\":\"user@example.com\"}", "{\"email\":\"user@example.com\",\"password\":null}",
			"{\"email\":\"user@example.com\",\"password\":\"\"}", "{\"email\":\"user@example.com\",\"password\":123}",
			"{\"email\":\"user@example.com\",\"password\":true}", "{\"email\":{},\"password\":\"abc\"}"
	})
	void invalidRequestsReturnBadRequestWithoutAToken(String body) throws Exception {
		mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.accessToken").doesNotExist());
	}

	@Test
	void publicLoginAcceptsCredentialsEvenWithAnInvalidBearerHeader() throws Exception {
		String email = register();
		mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(credentials(email, PASSWORD))
						.header(HttpHeaders.AUTHORIZATION, "Bearer malformed"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isString());
	}

	@Test
	void rejectsMalformedTamperedExpiredWronglySignedAndMisdirectedTokens() throws Exception {
		String email = register();
		var response = login(email, PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
		String userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email).toString();
		String token = JSON.readTree(response.getContentAsString()).path("accessToken").stringValue();
		int signatureStart = token.lastIndexOf('.') + 1;
		char altered = token.charAt(signatureStart) == 'A' ? 'B' : 'A';
		String tampered = token.substring(0, signatureStart) + altered + token.substring(signatureStart + 1);
		assertTokenRejected("malformed");
		assertTokenRejected(tampered);

		Instant now = Instant.now();
		assertTokenRejected(sign(encoder, claims(properties.issuer(), properties.audience(), now.minusSeconds(60))
				.subject(userId).expiresAt(now.minusSeconds(1))));
		assertTokenRejected(sign(encoder, claims("https://wrong.example", properties.audience(), now).subject(userId)));
		assertTokenRejected(sign(encoder, claims(properties.issuer(), "other-api", now).subject(userId)));
		assertTokenRejected(sign(encoder, JwtClaimsSet.builder().subject(userId).issuer(properties.issuer())
				.audience(List.of(properties.audience())).issuedAt(now)));

		byte[] otherKey = new byte[32];
		new SecureRandom().nextBytes(otherKey);
		var wrongEncoder = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(otherKey, "HmacSHA256")).build();
		assertTokenRejected(sign(wrongEncoder, claims(properties.issuer(), properties.audience(), now).subject(userId)));
	}

	@ParameterizedTest
	@ValueSource(strings = {"bad", "-1", "0", "9223372036854775808"})
	void rejectsInvalidSubjects(String subject) throws Exception {
		assertTokenRejected(sign(encoder, claims(properties.issuer(), properties.audience(), Instant.now()).subject(subject)));
	}

	@Test
	void databaseFailureReturnsAControlledErrorWithoutAToken() throws Exception {
		String email = register();
		jdbc.execute("RENAME TABLE users TO unavailable_users");
		try {
			var response = login(email, PASSWORD)
					.andExpect(status().isInternalServerError())
					.andExpect(jsonPath("$.detail").value("Login failed."))
					.andExpect(jsonPath("$.accessToken").doesNotExist())
					.andReturn().getResponse();
			assertThat(response.getContentAsString()).doesNotContain(email, PASSWORD, "users", "SQL", "exception");
		} finally {
			jdbc.execute("RENAME TABLE unavailable_users TO users");
		}
	}

	private String register() throws Exception {
		String email = UUID.randomUUID() + "@example.com";
		var request = JSON.createObjectNode().put("email", email).put("password", PASSWORD)
				.put("confirmPassword", PASSWORD);
		mvc.perform(post(REGISTER).contentType(MediaType.APPLICATION_JSON).content(request.toString()))
				.andExpect(status().isCreated());
		return email;
	}

	private ResultActions login(String email, String password) throws Exception {
		return mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(credentials(email, password)));
	}

	private String rejectedLogin(String email, String password) throws Exception {
		return login(email, password)
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.detail").value("Incorrect email or password."))
				.andExpect(jsonPath("$.accessToken").doesNotExist())
				.andReturn().getResponse().getContentAsString();
	}

	private static String credentials(String email, String password) {
		return JSON.createObjectNode().put("email", email).put("password", password).toString();
	}

	private void assertTokenRejected(String token) throws Exception {
		mvc.perform(get(PROTECTED).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
				.andExpect(result -> assertThat(result.getHandler()).isNull());
	}

	private static JwtClaimsSet.Builder claims(String issuer, String audience, Instant issuedAt) {
		return JwtClaimsSet.builder().subject("42").issuer(issuer).audience(List.of(audience))
				.issuedAt(issuedAt).expiresAt(issuedAt.plusSeconds(900));
	}

	private static String sign(JwtEncoder encoder, JwtClaimsSet.Builder claims) {
		var headers = JwsHeader.with(MacAlgorithm.HS256).build();
		return encoder.encode(JwtEncoderParameters.from(headers, claims.build())).getTokenValue();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class CorsConfiguration {
		@Bean
		WebMvcConfigurer testCors() {
			return new WebMvcConfigurer() {
				@Override
				public void addCorsMappings(CorsRegistry registry) {
					registry.addMapping("/fastpay/accounts").allowedOrigins(ORIGIN).allowedMethods("POST")
							.allowedHeaders("Authorization", "Content-Type");
				}
			};
		}
	}
}
