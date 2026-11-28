package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginRequest;
import com.banking.fastpay.auth.dto.LoginResponse;
import com.banking.fastpay.auth.dto.RegisterRequest;
import com.banking.fastpay.auth.dto.RegisterResponse;
import org.springframework.stereotype.Service;

@Service
class AuthService {
	RegisterResponse register(RegisterRequest request) {
		throw new NotImplementedException();
	}

	LoginResponse login(LoginRequest request) {
		throw new NotImplementedException();
	}

	static final class NotImplementedException extends RuntimeException {
	}
}
