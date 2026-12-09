package com.banking.fastpay.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.hibernate.validator.constraints.CodePointLength;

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
		if (email != null) {
			email = email.strip().toLowerCase(Locale.ROOT);
		}
	}

	@JsonIgnore
	@AssertTrue(message = "Password must be at most 72 bytes in UTF-8.")
	public boolean isPasswordWithinBcryptLimit() {
		return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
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
