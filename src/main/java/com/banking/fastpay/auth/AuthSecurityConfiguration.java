package com.banking.fastpay.auth;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
class AuthSecurityConfiguration {
	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		var register = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.REGISTER_PATH);
		var login = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.LOGIN_PATH);

		return http
				.csrf(csrf -> csrf.ignoringRequestMatchers(register, login))
				.authorizeHttpRequests(requests -> requests
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers(register, login).permitAll()
						.requestMatchers(HttpMethod.GET,
								"/dev/index.html", "/dev/developer.css", "/dev/developer.js").permitAll()
						.requestMatchers(EndpointRequest.to("health")).permitAll()
						.anyRequest().authenticated())
				.httpBasic(Customizer.withDefaults())
				.formLogin(Customizer.withDefaults())
				.build();
	}
}
