package com.banking.fastpay.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class ApiRequestFilter extends OncePerRequestFilter {
	private final JsonMapper json;

	ApiRequestFilter(JsonMapper json) {
		this.json = json;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith(request.getContextPath() + "/fastpay/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		response.setHeader(ApiErrors.REQUEST_ID_HEADER, ApiErrors.requestId(request));
		try {
			chain.doFilter(request, response);
		} catch (ServletException | RuntimeException failure) {
			if (response.isCommitted()) {
				throw failure;
			}
			response.resetBuffer();
			ApiErrors.write(json, request, response, ApiErrors.internalFailure(request, failure));
		}
	}
}
