package com.banking.fastpay.onboarding;

import com.banking.fastpay.onboarding.AccountAccess.AccountStatus;
import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/fastpay")
class OnboardingController {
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

	record Reference(List<PostalDirectory.State> states, PrivacyPolicy privacyPolicy, String businessTimezone) {
	}
}
