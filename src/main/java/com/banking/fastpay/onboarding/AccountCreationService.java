package com.banking.fastpay.onboarding;

import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountCreationService {
	private final AccountRepository accounts;
	private final JdbcClient jdbc;
	private final OnboardingValidation validation;
	private final MpinHasher mpinHasher;
	private final Clock clock;

	AccountCreationService(AccountRepository accounts, JdbcClient jdbc, OnboardingValidation validation,
			MpinHasher mpinHasher, Clock clock) {
		this.accounts = accounts;
		this.jdbc = jdbc;
		this.validation = validation;
		this.mpinHasher = mpinHasher;
		this.clock = clock;
	}

	@Transactional
	public AccountDetails create(long userId, OnboardingRequest request) {
		if (!accounts.hasUser(userId)) {
			throw OnboardingProblem.unauthenticated();
		}
		if (accounts.findByUser(userId).isPresent()) {
			throw OnboardingProblem.existingAccount();
		}

		var now = clock.instant();
		var profile = validation.validate(request, now.atZone(OnboardingConfiguration.BUSINESS_ZONE).toLocalDate());
		String mpinHash = mpinHasher.hash(request.mpin());
		var recordedAt = LocalDateTime.ofInstant(now, ZoneOffset.UTC);

		insertAccount(userId, UUID.randomUUID().toString(), recordedAt);
		var account = accounts.findByUser(userId).orElseThrow();
		insertProfile(userId, profile, recordedAt);
		insertConsent(userId, "PRIVACY_POLICY", true, recordedAt);
		insertConsent(userId, "ANALYTICS", request.analyticsConsent(), recordedAt);
		jdbc.sql("""
				INSERT INTO account_credentials (account_id, mpin_hash, created_at, updated_at) VALUES (?, ?, ?, ?)
				""").params(account.id(), mpinHash, recordedAt, recordedAt).update();
		return account.details();
	}

	private void insertAccount(long userId, String publicId, LocalDateTime createdAt) {
		try {
			jdbc.sql("""
					INSERT INTO accounts (user_id, public_id, kind, account_type, status, currency, balance, created_at)
					VALUES (?, ?, 'CUSTOMER', 'SAVINGS', 'ACTIVE', 'INR', 0.00, ?)
					""").params(userId, publicId, createdAt).update();
		} catch (DuplicateKeyException exception) {
			// This insert can also fail on the public identifier constraint.
			String message = exception.getMostSpecificCause().getMessage();
			if (message != null && (message.endsWith(".uq_accounts_user_id'")
					|| message.endsWith("'uq_accounts_user_id'"))) {
				throw OnboardingProblem.existingAccount();
			}
			throw exception;
		}
	}

	private void insertProfile(long userId, CustomerProfile profile, LocalDateTime createdAt) {
		jdbc.sql("""
				INSERT INTO customer_profiles (user_id, first_name, middle_name, last_name, date_of_birth,
				gender, occupation, address_line, city, state_code, country_code, postal_code, created_at, updated_at)
				VALUES (:id, :first, :middle, :last, :dob, :gender, :occupation, :address, :city, :state, :country,
				:pin, :created, :updated)
				""").param("id", userId).param("first", profile.firstName()).param("middle", profile.middleName())
				.param("last", profile.lastName()).param("dob", profile.dateOfBirth()).param("gender", profile.gender().name())
				.param("occupation", profile.occupation().name()).param("address", profile.addressLine())
				.param("city", profile.city()).param("state", profile.stateCode()).param("country", profile.countryCode())
				.param("pin", profile.postalCode()).param("created", createdAt).param("updated", createdAt).update();
	}

	private void insertConsent(long userId, String type, boolean granted, LocalDateTime recordedAt) {
		jdbc.sql("""
				INSERT INTO user_consents (user_id, consent_type, policy_version, granted, recorded_at)
				VALUES (?, ?, ?, ?, ?)
				""").params(userId, type, PrivacyPolicy.CURRENT.version(), granted, recordedAt).update();
	}
}
