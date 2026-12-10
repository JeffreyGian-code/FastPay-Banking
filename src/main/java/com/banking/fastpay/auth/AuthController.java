package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
	private final LoginService loginService;

	AuthController(AuthService authService, LoginService loginService) {
		this.authService = authService;
		this.loginService = loginService;
	}

	@PostMapping(REGISTER_PATH)
	ResponseEntity<String> register(@Valid @RequestBody RegisterRequest request) {
		if (authService.register(request) == AuthService.RegistrationResult.ALREADY_REGISTERED) {
			throw new ApiException(HttpStatus.CONFLICT, "ALREADY_REGISTERED", "account already registered");
		}
		return ResponseEntity.status(HttpStatus.CREATED).contentType(MediaType.TEXT_PLAIN).body("registration completed");
	}

	@PostMapping(LOGIN_PATH)
	ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(loginService.login(request));
	}
}
