package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import com.banking.fastpay.auth.dto.RegisterResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
	ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
		if (!request.password().equals(request.confirmPassword())) {
			return ResponseEntity.badRequest().build();
		}

		return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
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
