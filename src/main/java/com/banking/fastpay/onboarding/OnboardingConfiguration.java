package com.banking.fastpay.onboarding;

import com.banking.fastpay.auth.AuthenticatedUser;
import java.time.Clock;
import java.time.ZoneId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class OnboardingConfiguration {
	static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	@Bean
	Clock onboardingClock() {
		return Clock.systemUTC();
	}

	@Bean
	WebMvcConfigurer accountCreationLimits(OnboardingRateLimit rateLimit) {
		return new WebMvcConfigurer() {
			@Override
			public void addInterceptors(InterceptorRegistry registry) {
				registry.addInterceptor(new HandlerInterceptor() {
					@Override
					public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
						if ("POST".equals(request.getMethod())) {
							rateLimit.consume(AuthenticatedUser.current().userId());
						}
						return true;
					}
				}).addPathPatterns("/fastpay/accounts");
			}
		};
	}
}
