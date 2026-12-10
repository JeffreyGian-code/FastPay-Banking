package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import com.banking.fastpay.auth.AuthenticatedUser;
import com.banking.fastpay.onboarding.AccountRepository.AccountDetails;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AccountCreationService {
	private static final int MAX_NUMBER_ATTEMPTS = 5;
	private final AccountRepository accounts;
	private final JdbcClient jdbc;
	private final OnboardingValidation validation;
	private final MpinHasher mpinHasher;
	private final Clock clock;
	private final AccountNumberGenerator accountNumbers;
	private final TransactionTemplate creationTransaction;

	AccountCreationService(AccountRepository accounts, JdbcClient jdbc, OnboardingValidation validation,
			MpinHasher mpinHasher, Clock clock, AccountNumberGenerator accountNumbers,
			PlatformTransactionManager transactionManager) {
		this.accounts = accounts;
		this.jdbc = jdbc;
		this.validation = validation;
		this.mpinHasher = mpinHasher;
		this.clock = clock;
		this.accountNumbers = accountNumbers;
		this.creationTransaction = new TransactionTemplate(transactionManager);
		this.creationTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	public AccountDetails create(OnboardingRequest request) {
		long userId = AuthenticatedUser.current().userId();
		if (accounts.findByUser(userId).isPresent()) {
			throw existingAccount();
		}

		var now = clock.instant();
		var profile = validation.validate(request, now.atZone(OnboardingConfiguration.BUSINESS_ZONE).toLocalDate());
		String mpinHash = mpinHasher.hash(request.mpin());
		var recordedAt = LocalDateTime.ofInstant(now, ZoneOffset.UTC);

		for (int attempt = 1; ; attempt++) {
			String accountNumber = accountNumbers.generate();
			try {
				return Objects.requireNonNull(creationTransaction.execute(transaction ->
						persist(userId, request, accountNumber, profile, mpinHash, recordedAt)));
			} catch (DuplicateKeyException exception) {
				if (attempt == MAX_NUMBER_ATTEMPTS || !isAccountNumberCollision(exception)) {
					throw exception;
				}
			}
		}
	}

	private AccountDetails persist(long userId, OnboardingRequest request, String accountNumber,
			CustomerProfile profile, String mpinHash, LocalDateTime recordedAt) {
		insertAccount(userId, accountNumber, recordedAt);
		var account = accounts.findByUser(userId).orElseThrow();
		insertProfile(userId, profile, recordedAt);
		insertConsent(userId, "PRIVACY_POLICY", true, recordedAt);
		insertConsent(userId, "ANALYTICS", request.analyticsConsent(), recordedAt);
		jdbc.sql("""
				INSERT INTO account_credentials (account_id, mpin_hash, created_at, updated_at) VALUES (?, ?, ?, ?)
				""").params(account.id(), mpinHash, recordedAt, recordedAt).update();
		return account.details();
	}

	private void insertAccount(long userId, String accountNumber, LocalDateTime createdAt) {
		try {
			jdbc.sql("""
					INSERT INTO accounts (user_id, account_number, kind, account_type, status, currency, balance, created_at)
					VALUES (?, ?, 'CUSTOMER', 'SAVINGS', 'ACTIVE', 'INR', 0.00, ?)
					""").params(userId, accountNumber, createdAt).update();
		} catch (DuplicateKeyException exception) {
			if (violatesKey(exception, "uq_accounts_user_id")) {
				throw existingAccount();
			}
			throw exception;
		}
	}

	private static ApiException existingAccount() {
		return new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_EXISTS", "An account already exists.");
	}

	private boolean isAccountNumberCollision(DuplicateKeyException exception) {
		return violatesKey(exception, "uq_accounts_account_number")
				|| violatesKey(exception, "uq_issued_account_number");
	}

	private boolean violatesKey(DuplicateKeyException exception, String key) {
		String message = exception.getMostSpecificCause().getMessage();
		return message != null && (message.endsWith("." + key + "'") || message.endsWith("'" + key + "'"));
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
