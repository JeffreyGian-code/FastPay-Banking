package com.banking.fastpay.auth.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.CodePointLength;
import tools.jackson.databind.JsonNode;

public record RegisterRequest(
		@NotBlank(message = "Email is required.")
		@Size(max = 254, message = "Email must be at most 254 characters long.")
		@Email(message = "Enter a valid email address.") String email,
		@NotEmpty(message = "Password is required.")
		@CodePointLength(min = 6, message = "Password must be at least 6 characters long.")
		@Pattern(regexp = "(?s)(?=.*\\p{Lu})(?=.*\\p{Ll})(?:[^\\p{L}]*\\p{L}){4}.*",
				message = "Password must contain at least 4 letters, including an uppercase and a lowercase letter.")
		String password,
		@NotEmpty(message = "Confirm password is required.") String confirmPassword) {

	public RegisterRequest {
		email = CredentialInput.normalizeEmail(email);
	}

	@JsonCreator
	public static RegisterRequest fromJson(@JsonProperty("email") JsonNode email,
			@JsonProperty("password") JsonNode password, @JsonProperty("confirmPassword") JsonNode confirmation) {
		return new RegisterRequest(CredentialInput.text(email), CredentialInput.text(password),
				CredentialInput.text(confirmation));
	}

	@JsonIgnore
	@AssertTrue(message = "Password must be at most 72 bytes in UTF-8.")
	public boolean isPasswordWithinBcryptLimit() {
		return CredentialInput.fitsBcrypt(password);
	}

	@JsonIgnore
	@AssertTrue(message = "Confirm password must be at most 72 bytes in UTF-8.")
	public boolean isConfirmationWithinBcryptLimit() {
		return CredentialInput.fitsBcrypt(confirmPassword);
	}

	@JsonIgnore
	@AssertTrue(message = "Passwords do not match.")
	public boolean isPasswordsMatching() {
		return password == null || password.isEmpty() || confirmPassword == null || confirmPassword.isEmpty()
				|| password.equals(confirmPassword);
	}

	@Override
	public String toString() {
		return "RegisterRequest[redacted]";
	}
}
