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

public record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotEmpty String password) {

	public LoginRequest {
		email = CredentialInput.normalizeEmail(email);
	}

	@JsonCreator
	public static LoginRequest fromJson(@JsonProperty("email") JsonNode email,
			@JsonProperty("password") JsonNode password) {
		return new LoginRequest(text(email), text(password));
	}

	private static String text(JsonNode node) {
		return node != null && node.isString() ? node.stringValue() : null;
	}

	@JsonIgnore
	@AssertTrue
	public boolean isPasswordWithinBcryptLimit() {
		return CredentialInput.fitsBcrypt(password);
	}

	@Override
	public String toString() {
		return "LoginRequest[redacted]";
	}
}
