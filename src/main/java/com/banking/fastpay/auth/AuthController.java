package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = AuthController.BASE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
class AuthController {
	private static final Logger LOG = LoggerFactory.getLogger(AuthController.class);
	static final String BASE_PATH = "/fastpay/auth";
	static final String REGISTER_PATH = "/register";
	static final String LOGIN_PATH = "/login";

	private final AuthService authService;
	private final LoginService loginService;

	AuthController(AuthService authService, LoginService loginService) {
		this.authService = authService;
		this.loginService = loginService;
	}

	@PostMapping(REGISTER_PATH)
	ResponseEntity<String> register(@Valid @RequestBody RegisterRequest request, BindingResult validation) {
		if (validation.hasErrors()) {
			String messages = validation.getAllErrors().stream()
					.map(DefaultMessageSourceResolvable::getDefaultMessage)
					.collect(Collectors.joining("\n"));
			return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(messages);
		}

		return switch (authService.register(request)) {
			case ALREADY_REGISTERED -> ResponseEntity.status(HttpStatus.CONFLICT)
					.contentType(MediaType.TEXT_PLAIN).body("account already registered");
			case COMPLETED -> ResponseEntity.status(HttpStatus.CREATED)
					.contentType(MediaType.TEXT_PLAIN).body("registration completed");
		};
	}

	@PostMapping(LOGIN_PATH)
	ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, BindingResult validation) {
		if (validation.hasErrors()) {
			return loginError(HttpStatus.BAD_REQUEST, "Enter a valid email and password.");
		}

		try {
			LoginResponse response = loginService.login(request);
			return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
		} catch (BadCredentialsException exception) {
			return loginError(HttpStatus.UNAUTHORIZED, "Incorrect email or password.");
		} catch (RuntimeException exception) {
			LOG.error("Login failed unexpectedly.");
			return loginError(HttpStatus.INTERNAL_SERVER_ERROR, "Login failed.");
		}
	}

	private ResponseEntity<ProblemDetail> loginError(HttpStatus status, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(ProblemDetail.forStatusAndDetail(status, message));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	void invalidJson(HttpServletResponse response) throws IOException {
		response.sendError(HttpStatus.BAD_REQUEST.value());
	}
}
