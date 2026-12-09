package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.validation.Valid;
import java.util.stream.Collectors;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = AuthController.BASE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
class AuthController {
	static final String BASE_PATH = "/fastpay/auth";
	static final String REGISTER_PATH = "/register";
	static final String LOGIN_PATH = "/login";

	private final AuthService authService;

	AuthController(AuthService authService) {
		this.authService = authService;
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
	ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
		return ResponseEntity.ok(authService.login(request));
	}

	@ExceptionHandler(AuthService.NotImplementedException.class)
	ResponseEntity<Void> authNotImplemented() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
	}
}
