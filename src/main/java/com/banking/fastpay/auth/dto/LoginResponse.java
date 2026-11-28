package com.banking.fastpay.auth.dto;

public record LoginResponse(String accessToken, String tokenType, long expiresInSeconds) {

	@Override
	public String toString() {
		return "LoginResponse[accessToken=redacted, tokenType=" + tokenType
				+ ", expiresInSeconds=" + expiresInSeconds + "]";
	}
}
