package com.banking.fastpay.auth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthControllerTests {
	@LocalServerPort
	private int port;

	private final HttpClient client = HttpClient.newHttpClient();

	@Test
	void anonymousRegistrationWithMatchingPasswordsReachesTheStub() throws Exception {
		assertEquals(501, post("/fastpay/auth/register", """
						{"email":"asha@example.com","password":"example password","confirmPassword":"example password"}
						"""));
	}

	@Test
	void registrationRejectsMismatchedPasswords() throws Exception {
		assertEquals(400, post("/fastpay/auth/register", """
						{"email":"asha@example.com","password":"example password","confirmPassword":"example password "}
						"""));
	}

	@Test
	void registrationRequiresPasswordConfirmation() throws Exception {
		assertEquals(400, post("/fastpay/auth/register", """
						{"email":"asha@example.com","password":"example password"}
						"""));
	}

	@Test
	void anonymousLoginReachesTheStub() throws Exception {
		assertEquals(501, post("/fastpay/auth/login", """
						{"email":"asha@example.com","password":"example password"}
						"""));
	}

	@Test
	void loginRejectsMalformedJson() throws Exception {
		assertEquals(400, post("/fastpay/auth/login", "{"));
	}

	@Test
	void otherRequestsStillRequireAuthentication() throws Exception {
		var request = requestTo("/fastpay/auth/login").GET().build();
		assertEquals(401, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
	}

	@Test
	void anonymousDevelopersCanLoadTheConsoleAndItsAssets() throws Exception {
		for (var path : new String[] {"/dev/index.html", "/dev/developer.css", "/dev/developer.js"}) {
			var request = requestTo(path).GET().build();
			assertEquals(200, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode(), path);
		}
	}

	private int post(String path, String json) throws Exception {
		var request = requestTo(path)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json))
				.build();
		return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private HttpRequest.Builder requestTo(String path) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("Accept", "application/json");
	}
}
