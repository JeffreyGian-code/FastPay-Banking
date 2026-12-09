package com.banking.fastpay.auth;

import com.banking.fastpay.auth.dto.LoginResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
class AccessTokenService {
	private final JwtEncoder encoder;
	private final JwtProperties properties;

	AccessTokenService(JwtEncoder encoder, JwtProperties properties) {
		this.encoder = encoder;
		this.properties = properties;
	}

	LoginResponse issue(long userId) {
		Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		var claims = JwtClaimsSet.builder()
				.subject(Long.toString(userId))
				.issuer(properties.issuer())
				.audience(List.of(properties.audience()))
				.issuedAt(issuedAt)
				.expiresAt(issuedAt.plus(properties.lifetime()))
				.build();
		var headers = JwsHeader.with(MacAlgorithm.HS256).build();
		var token = encoder.encode(JwtEncoderParameters.from(headers, claims));
		return new LoginResponse(token.getTokenValue(), "Bearer", properties.lifetime().toSeconds());
	}
}
