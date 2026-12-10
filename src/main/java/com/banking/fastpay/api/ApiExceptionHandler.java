package com.banking.fastpay.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler(ApiException.class)
	ResponseEntity<ApiErrors.ErrorBody> expectedFailure(ApiException error, HttpServletRequest request) {
		return new ResponseEntity<>(ApiErrors.body(request, error), ApiErrors.headers(request, error), error.status);
	}

	@ExceptionHandler(BadCredentialsException.class)
	ResponseEntity<ApiErrors.ErrorBody> invalidCredentials(HttpServletRequest request) {
		return expectedFailure(new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
				"Incorrect email or password."), request);
	}

	@ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
	ResponseEntity<ApiErrors.ErrorBody> authenticationRequired(HttpServletRequest request) {
		return expectedFailure(ApiErrors.authenticationRequired(), request);
	}

	@ExceptionHandler(AccessDeniedException.class)
	ResponseEntity<ApiErrors.ErrorBody> accessDenied(HttpServletRequest request) {
		return expectedFailure(ApiErrors.accessDenied(), request);
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiErrors.ErrorBody> unexpectedFailure(Exception exception, HttpServletRequest request) {
		return expectedFailure(ApiErrors.internalFailure(request, exception), request);
	}

	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
			HttpStatusCode status, WebRequest webRequest) {
		var request = ((ServletWebRequest) webRequest).getRequest();
		var error = switch (status.value()) {
			case 400 -> ApiException.invalid(validationMessage(exception));
			case 404 -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "The resource was not found.");
			case 405 -> new ApiException(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "The method is not supported.");
			case 406 -> new ApiException(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE", "Use an acceptable response type.");
			case 413 -> ApiException.bodyTooLarge();
			case 415 -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "Use a supported content type.");
			case 503 -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "The service is temporarily unavailable.");
			default -> ApiErrors.internalFailure(request, exception);
		};
		var responseHeaders = new HttpHeaders();
		responseHeaders.putAll(headers);
		responseHeaders.putAll(ApiErrors.headers(request, error));
		return super.handleExceptionInternal(exception, ApiErrors.body(request, error), responseHeaders, error.status, webRequest);
	}

	private String validationMessage(Exception exception) {
		if (exception instanceof MethodArgumentNotValidException invalid) {
			String messages = invalid.getBindingResult().getAllErrors().stream()
					.map(DefaultMessageSourceResolvable::getDefaultMessage)
					.filter(Objects::nonNull)
					.distinct()
					.sorted()
					.collect(Collectors.joining("\n"));
			if (!messages.isBlank()) {
				return messages;
			}
		}
		return "Invalid request details.";
	}
}
