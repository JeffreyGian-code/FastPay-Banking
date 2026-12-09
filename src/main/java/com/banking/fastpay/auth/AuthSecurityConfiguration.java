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
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
class AuthSecurityConfiguration {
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
	SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		var register = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.REGISTER_PATH);
		var login = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.LOGIN_PATH);
		var bearerTokens = new DefaultBearerTokenResolver();
		AuthenticationEntryPoint unauthorized = (request, response, exception) -> {
			response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
			response.setStatus(HttpStatus.UNAUTHORIZED.value());
		};

		return http
				.csrf(AbstractHttpConfigurer::disable)
				.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(unauthorized))
				.authorizeHttpRequests(requests -> requests
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers(register, login).permitAll()
						.requestMatchers(HttpMethod.GET,
								"/dev/index.html", "/dev/developer.css", "/dev/developer.js").permitAll()
						.requestMatchers(EndpointRequest.to("health")).permitAll()
						.anyRequest().authenticated())
				.oauth2ResourceServer(oauth -> oauth
						.bearerTokenResolver(request -> register.matches(request) || login.matches(request)
								? null : bearerTokens.resolve(request))
						.authenticationEntryPoint(unauthorized)
						.jwt(Customizer.withDefaults()))
				.build();
	}
}
