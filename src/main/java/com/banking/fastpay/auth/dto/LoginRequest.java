package com.banking.fastpay.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

public record LoginRequest(@NotBlank String email, @NotEmpty String password) {

	@Override
	public String toString() {
		return "LoginRequest[redacted]";
	}
}
