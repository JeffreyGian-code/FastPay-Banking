package com.banking.fastpay.onboarding;

import com.banking.fastpay.onboarding.AccountAccess.AccountStatus;
import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/fastpay")
class OnboardingController {
	private static final Logger LOG = LoggerFactory.getLogger(OnboardingController.class);
	private final AccountAccess access;
	private final AccountCreationService creation;
	private final PostalDirectory postalDirectory;

	OnboardingController(AccountAccess access, AccountCreationService creation, PostalDirectory postalDirectory) {
		this.access = access;
		this.creation = creation;
		this.postalDirectory = postalDirectory;
	}

	@GetMapping("/users/me")
	ResponseEntity<AccountStatus> userStatus() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(access.status());
	}

	@GetMapping("/accounts/me")
	ResponseEntity<AccountDetails> account() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(access.requireActiveAccount());
	}

	@PostMapping(path = "/accounts", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<AccountDetails> create(@RequestBody OnboardingRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
				.body(creation.create(request));
	}

	@GetMapping("/onboarding/reference")
	Reference reference() {
		return new Reference(postalDirectory.states(), PrivacyPolicy.CURRENT, OnboardingConfiguration.BUSINESS_ZONE.getId());
	}

	@GetMapping("/locations/postal-codes")
	List<PostalDirectory.Locality> localities(@RequestParam String countryCode,
			@RequestParam String stateCode, @RequestParam String postalCode) {
		return postalDirectory.lookup(countryCode, stateCode, postalCode);
	}

	@ExceptionHandler(OnboardingProblem.class)
	ResponseEntity<ProblemDetail> expectedFailure(OnboardingProblem exception) {
		var response = ResponseEntity.status(exception.status).cacheControl(CacheControl.noStore());
		if (exception.retryAfter > 0) {
			response.header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfter));
		}
		return response.body(ProblemDetail.forStatusAndDetail(exception.status, exception.getMessage()));
	}

	@ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class})
	ResponseEntity<ProblemDetail> invalidRequest() {
		return expectedFailure(OnboardingProblem.invalid("Provide valid onboarding request data."));
	}

	@ExceptionHandler(RuntimeException.class)
	ResponseEntity<ProblemDetail> unexpectedFailure() {
		LOG.error("Onboarding or account lookup failed unexpectedly.");
		return expectedFailure(new OnboardingProblem(HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed."));
	}

	record Reference(List<PostalDirectory.State> states, PrivacyPolicy privacyPolicy, String businessTimezone) {
	}
}
