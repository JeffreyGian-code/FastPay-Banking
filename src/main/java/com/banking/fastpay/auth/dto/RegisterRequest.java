package com.banking.fastpay.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

public record RegisterRequest(
		@NotBlank String email,
		@NotEmpty String password,
		@NotEmpty String confirmPassword) {

	@Override
	public String toString() {
		return "RegisterRequest[redacted]";
	}
}
