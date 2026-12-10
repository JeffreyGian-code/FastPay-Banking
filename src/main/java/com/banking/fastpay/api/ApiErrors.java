package com.banking.fastpay.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

public final class ApiErrors {
	public static final String REQUEST_ID_HEADER = "X-Request-Id";
	private static final String REQUEST_ID_ATTRIBUTE = ApiErrors.class.getName() + ".requestId";
	private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

	private ApiErrors() {
	}

	static String requestId(HttpServletRequest request) {
		if (request.getAttribute(REQUEST_ID_ATTRIBUTE) instanceof String id) {
			return id;
		}
		String id = "req-" + UUID.randomUUID();
		request.setAttribute(REQUEST_ID_ATTRIBUTE, id);
		return id;
	}

	static ErrorBody body(HttpServletRequest request, ApiException error) {
		return new ErrorBody(error.code, error.getMessage(), requestId(request));
	}

	static HttpHeaders headers(HttpServletRequest request, ApiException error) {
		var headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setCacheControl("no-store");
		headers.set(REQUEST_ID_HEADER, requestId(request));
		if (error.retryAfter > 0) {
			headers.set(HttpHeaders.RETRY_AFTER, Long.toString(error.retryAfter));
		}
		if (error.status == HttpStatus.UNAUTHORIZED) {
			headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		}
		return headers;
	}

	public static void write(JsonMapper json, HttpServletRequest request, HttpServletResponse response,
			ApiException error) throws IOException {
		response.setStatus(error.status.value());
		headers(request, error).forEach((name, values) -> response.setHeader(name, values.getFirst()));
		if (!"HEAD".equals(request.getMethod())) {
			json.writeValue(response.getOutputStream(), body(request, error));
		}
	}

	public static ApiException authenticationRequired() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required.");
	}

	public static ApiException accessDenied() {
		return new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied.");
	}

	public static ApiException internalFailure(HttpServletRequest request, Throwable failure) {
		// Exception text and cause chains may contain SQL, credentials or untrusted input.
		LOG.error("FastPay request {} failed ({})", requestId(request), failure.getClass().getName());
		return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The request could not be completed.");
	}

	public record ErrorBody(String code, String message, String requestId) {
	}
}
