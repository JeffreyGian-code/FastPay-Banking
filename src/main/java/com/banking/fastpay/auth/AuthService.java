package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class AuthService {
	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final Validator validator;

	AuthService(UserRepository users, PasswordEncoder passwordEncoder, Validator validator) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.validator = validator;
	}

	RegistrationResult register(RegisterRequest request) {
		var violations = validator.validate(request);
		if (!violations.isEmpty()) {
			throw new ConstraintViolationException(violations);
		}

		String email = request.email();
		if (users.existsByEmail(email)) {
			return RegistrationResult.ALREADY_REGISTERED;
		}

		var user = new User(email, passwordEncoder.encode(request.password()), LocalDateTime.now(ZoneOffset.UTC));
		try {
			users.save(user);
		} catch (DataIntegrityViolationException exception) {
			// A concurrent registration can insert this email after the first lookup.
			if (users.existsByEmail(email)) {
				return RegistrationResult.ALREADY_REGISTERED;
			}
			throw exception;
		}

		return RegistrationResult.COMPLETED;
	}

	LoginResponse login(LoginRequest request) {
		throw new NotImplementedException();
	}

	enum RegistrationResult {
		ALREADY_REGISTERED,
		COMPLETED
	}

	static final class NotImplementedException extends RuntimeException {
	}
}
