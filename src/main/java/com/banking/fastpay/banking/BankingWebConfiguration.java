package com.banking.fastpay.banking;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class BankingWebConfiguration implements WebMvcConfigurer {
	private final BankingRateLimit rateLimit;

	BankingWebConfiguration(BankingRateLimit rateLimit) {
		this.rateLimit = rateLimit;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
				rateLimit.consume("POST".equals(request.getMethod()));
				return true;
			}
		}).addPathPatterns("/fastpay/accounts/me/balance", "/fastpay/transactions", "/fastpay/transfers");
	}
}
