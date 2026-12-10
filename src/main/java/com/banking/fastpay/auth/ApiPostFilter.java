package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiErrors;
import com.banking.fastpay.api.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class ApiPostFilter extends OncePerRequestFilter {
	private final PathPatternRequestMatcher login;
	private final PathPatternRequestMatcher register;
	private final PathPatternRequestMatcher accounts;
	private final LoginRateLimit rateLimit;
	private final JsonMapper json;
	private final int maxBodyBytes;

	ApiPostFilter(PathPatternRequestMatcher login, PathPatternRequestMatcher register,
			PathPatternRequestMatcher accounts, LoginRateLimit rateLimit, JsonMapper json, int maxBodyBytes) {
		if (maxBodyBytes < 1 || maxBodyBytes > 1024 * 1024) {
			throw new IllegalArgumentException("Invalid API request body size limit.");
		}
		this.login = login;
		this.register = register;
		this.accounts = accounts;
		this.rateLimit = rateLimit;
		this.json = json;
		this.maxBodyBytes = maxBodyBytes;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !login.matches(request) && !register.matches(request) && !accounts.matches(request);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		byte[] body;
		try {
			if (login.matches(request)) {
				rateLimit.consumeIp(request.getRemoteAddr());
			}
			if (request.getContentLengthLong() > maxBodyBytes) {
				throw ApiException.bodyTooLarge();
			}
			// Also bound bodies without a declared length, including chunked requests.
			body = request.getInputStream().readNBytes(maxBodyBytes + 1);
			if (body.length > maxBodyBytes) {
				throw ApiException.bodyTooLarge();
			}
		} catch (ApiException error) {
			ApiErrors.write(json, request, response, error);
			return;
		} catch (IOException error) {
			ApiErrors.write(json, request, response, ApiException.invalid("The request body could not be read."));
			return;
		}
		chain.doFilter(new BufferedRequest(request, body), response);
	}

	private static final class BufferedRequest extends HttpServletRequestWrapper {
		private final ServletInputStream input;

		BufferedRequest(HttpServletRequest request, byte[] body) {
			super(request);
			var source = new ByteArrayInputStream(body);
			this.input = new ServletInputStream() {
				@Override
				public int read() {
					return source.read();
				}

				@Override
				public int read(byte[] bytes, int offset, int length) {
					return source.read(bytes, offset, length);
				}

				@Override
				public boolean isFinished() {
					return source.available() == 0;
				}

				@Override
				public boolean isReady() {
					return true;
				}

				@Override
				public void setReadListener(ReadListener listener) {
					throw new IllegalStateException("API request bodies are read synchronously.");
				}
			};
		}

		@Override
		public ServletInputStream getInputStream() {
			return input;
		}

		@Override
		public BufferedReader getReader() throws IOException {
			String charset = getCharacterEncoding();
			return new BufferedReader(charset == null
					? new InputStreamReader(input, StandardCharsets.UTF_8) : new InputStreamReader(input, charset));
		}
	}
}
