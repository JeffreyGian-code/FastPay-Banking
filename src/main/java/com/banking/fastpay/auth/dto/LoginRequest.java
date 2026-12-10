package com.banking.fastpay.auth.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

public record LoginRequest(
		@NotBlank(message = "Email is required.")
		@Email(message = "Enter a valid email address.")
		@Size(max = 254, message = "Email must be at most 254 characters long.") String email,
		@NotEmpty(message = "Password is required.") String password) {

	public LoginRequest {
		email = CredentialInput.normalizeEmail(email);
	}

	@JsonCreator
	public static LoginRequest fromJson(@JsonProperty("email") JsonNode email,
			@JsonProperty("password") JsonNode password) {
		return new LoginRequest(CredentialInput.text(email), CredentialInput.text(password));
	}

	@JsonIgnore
	@AssertTrue(message = "Password must be at most 72 bytes in UTF-8.")
	public boolean isPasswordWithinBcryptLimit() {
		return CredentialInput.fitsBcrypt(password);
	}

	@Override
	public String toString() {
		return "LoginRequest[redacted]";
	}
}
