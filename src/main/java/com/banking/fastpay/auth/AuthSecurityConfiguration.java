package com.banking.fastpay.auth;

import com.banking.fastpay.api.ApiErrors;
import com.banking.fastpay.api.ApiException;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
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
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.handler.HandlerMappingIntrospector;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class AuthSecurityConfiguration {
	private static final String[] DEVELOPER_ASSETS = {
			"/dev/index.html", "/dev/developer.css", "/dev/developer.js"
	};
	private static final String[] PROTECTED_READS = {
			"/fastpay/users/me", "/fastpay/accounts/me", "/fastpay/onboarding/reference", "/fastpay/locations/postal-codes",
			"/fastpay/accounts/me/balance", "/fastpay/transactions"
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
	WebSecurityCustomizer requestRejections(JsonMapper json) {
		return security -> security.requestRejectedHandler((request, response, exception) ->
				ApiErrors.write(json, request, response, ApiException.invalid("Invalid request details.")));
	}

	@Bean
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain securityFilterChain(HttpSecurity http, UserRepository users, LoginRateLimit rateLimit,
			JsonMapper json, HandlerMappingIntrospector mvc, Environment environment,
			@Value("${fastpay.api.max-request-body-bytes}") int maxBodyBytes) throws Exception {
		var register = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.REGISTER_PATH);
		var login = PathPatternRequestMatcher.pathPattern(HttpMethod.POST,
				AuthController.BASE_PATH + AuthController.LOGIN_PATH);
		var accounts = PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/fastpay/accounts");
		var transfers = PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/fastpay/transfers");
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
		AuthenticationEntryPoint unauthorized = (request, response, exception) ->
				ApiErrors.write(json, request, response, ApiErrors.authenticationRequired());
		AccessDeniedHandler forbidden = (request, response, exception) ->
				ApiErrors.write(json, request, response, ApiErrors.accessDenied());

		return http
				.addFilter(corsFilter(mvc, json))
				.csrf(AbstractHttpConfigurer::disable)
				.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
				.addFilterAfter(new ApiPostFilter(login, rateLimit, json, maxBodyBytes, register, accounts, transfers),
						AuthorizationFilter.class)
				.authorizeHttpRequests(requests -> {
					if (environment.acceptsProfiles(Profiles.of("!prod & !production"))) {
						requests.requestMatchers(HttpMethod.GET, DEVELOPER_ASSETS).permitAll()
								.requestMatchers(HttpMethod.HEAD, DEVELOPER_ASSETS).permitAll();
					}
					requests.requestMatchers(new AndRequestMatcher(new DispatcherTypeRequestMatcher(DispatcherType.ERROR),
									PathPatternRequestMatcher.pathPattern("/error"))).permitAll()
							.requestMatchers(register, login).permitAll()
							.requestMatchers(EndpointRequest.to("health")).permitAll()
							.requestMatchers(HttpMethod.GET, PROTECTED_READS).authenticated()
							.requestMatchers(HttpMethod.HEAD, PROTECTED_READS).authenticated()
							.requestMatchers(accounts, transfers).authenticated()
							.anyRequest().denyAll();
				})
				.oauth2ResourceServer(oauth -> oauth
						.bearerTokenResolver(request -> register.matches(request) || login.matches(request)
								? null : bearerTokens.resolve(request))
						.authenticationEntryPoint(unauthorized)
						.accessDeniedHandler(forbidden)
						.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthentication)))
				.build();
	}

	private CorsFilter corsFilter(HandlerMappingIntrospector mvc, JsonMapper json) {
		var filter = new CorsFilter(mvc);
		filter.setCorsProcessor(new DefaultCorsProcessor() {
			@Override
			public boolean processRequest(CorsConfiguration configuration, HttpServletRequest request,
					HttpServletResponse response) throws IOException {
				boolean allowed = super.processRequest(configuration, request, response);
				if (!allowed) {
					ApiErrors.write(json, request, response, ApiErrors.accessDenied());
				}
				return allowed;
			}

			@Override
			protected void rejectRequest(ServerHttpResponse response) {
				response.setStatusCode(HttpStatus.FORBIDDEN);
			}
		});
		return filter;
	}
}
