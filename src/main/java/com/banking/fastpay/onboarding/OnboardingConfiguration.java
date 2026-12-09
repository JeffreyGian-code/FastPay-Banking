package com.banking.fastpay.onboarding;

import java.time.Clock;
import java.time.ZoneId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class OnboardingConfiguration {
	static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
	static final String ACCOUNT_OWNER = "fastpay.accountOwner";

	@Bean
	Clock onboardingClock() {
		return Clock.systemUTC();
	}

	@Bean
	WebMvcConfigurer accountCreationLimits(AccountAccess access, OnboardingRateLimit rateLimit) {
		return new WebMvcConfigurer() {
			@Override
			public void addInterceptors(InterceptorRegistry registry) {
				registry.addInterceptor(new HandlerInterceptor() {
					@Override
					public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
						if ("POST".equals(request.getMethod())) {
							var authentication = SecurityContextHolder.getContext().getAuthentication();
							var jwt = authentication instanceof JwtAuthenticationToken token ? token.getToken() : null;
							long userId = access.requireUser(jwt);
							rateLimit.consume(userId);
							request.setAttribute(ACCOUNT_OWNER, userId);
						}
						return true;
					}
				}).addPathPatterns("/fastpay/accounts");
			}
		};
	}
}
