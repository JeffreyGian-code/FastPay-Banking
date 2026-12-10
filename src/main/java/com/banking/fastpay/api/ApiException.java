package com.banking.fastpay.api;

import org.springframework.http.HttpStatus;

public final class ApiException extends RuntimeException {
	final HttpStatus status;
	final String code;
	final long retryAfter;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, 0);
	}

	private ApiException(HttpStatus status, String code, String message, long retryAfter) {
		super(message);
		this.status = status;
		this.code = code;
		this.retryAfter = retryAfter;
	}

	public static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
	}

	public static ApiException rateLimited(String message, long retryAfter) {
		return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", message, retryAfter);
	}

	public static ApiException bodyTooLarge() {
		return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "REQUEST_TOO_LARGE", "The request body is too large.");
	}

	public HttpStatus status() {
		return status;
	}
}
