package com.banking.fastpay.auth;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;

@Configuration(proxyBeanMethods = false)
class AuthSecurityConfiguration {
	private static final String[] DEVELOPER_ASSETS = {
			"/dev/index.html", "/dev/developer.css", "/dev/developer.js"
	};
	private static final String[] PROTECTED_READS = {
			"/fastpay/users/me", "/fastpay/accounts/me", "/fastpay/onboarding/reference", "/fastpay/locations/postal-codes"
	};

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	AuthenticationManager authenticationManager(UserRepository users, PasswordEncoder passwordEncoder) {
		var provider = new DaoAuthenticationProvider(email -> users.findByEmail(email)
				.map(FastPayPrincipal::new)
				.orElseThrow(() -> new UsernameNotFoundException("Incorrect email or password.")));
		provider.setPasswordEncoder(passwordEncoder);
		return new ProviderManager(provider);
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, UserRepository users) throws Exception {
		var register = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.REGISTER_PATH);
		var login = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.LOGIN_PATH);
		var bearerTokens = new DefaultBearerTokenResolver();
		var jwtAuthentication = new JwtAuthenticationConverter();
		jwtAuthentication.setJwtPrincipalConverter(jwt -> {
			String subject = jwt.getSubject();
			if (subject == null || !subject.matches("[1-9][0-9]{0,18}")) {
				throw new InvalidBearerTokenException("Invalid bearer token.");
			}
			long userId;
			try {
				userId = Long.parseLong(subject);
			} catch (NumberFormatException exception) {
				throw new InvalidBearerTokenException("Invalid bearer token.");
			}
			if (!users.existsById(userId)) {
				throw new InvalidBearerTokenException("Invalid bearer token.");
			}
			return new AuthenticatedUser(userId, jwt.getClaims());
		});
		AuthenticationEntryPoint unauthorized = (request, response, exception) -> {
			response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
			response.setStatus(HttpStatus.UNAUTHORIZED.value());
		};

		return http
				.cors(Customizer.withDefaults())
				.csrf(AbstractHttpConfigurer::disable)
				.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(unauthorized))
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(new AndRequestMatcher(new DispatcherTypeRequestMatcher(DispatcherType.ERROR),
								PathPatternRequestMatcher.pathPattern("/error"))).permitAll()
						.requestMatchers(register, login).permitAll()
						.requestMatchers(HttpMethod.GET, DEVELOPER_ASSETS).permitAll()
						.requestMatchers(HttpMethod.HEAD, DEVELOPER_ASSETS).permitAll()
						.requestMatchers(EndpointRequest.to("health")).permitAll()
						.requestMatchers(HttpMethod.GET, PROTECTED_READS).authenticated()
						.requestMatchers(HttpMethod.HEAD, PROTECTED_READS).authenticated()
						.requestMatchers(HttpMethod.POST, "/fastpay/accounts").authenticated()
						.anyRequest().denyAll())
				.oauth2ResourceServer(oauth -> oauth
						.bearerTokenResolver(request -> register.matches(request) || login.matches(request)
								? null : bearerTokens.resolve(request))
						.authenticationEntryPoint(unauthorized)
						.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthentication)))
				.build();
	}
}
