package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import com.banking.fastpay.onboarding.CustomerProfile.Gender;
import com.banking.fastpay.onboarding.CustomerProfile.Occupation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class OnboardingValidation {
	private static final String NAME_PART = "(?:\\p{L}\\p{M}*)+";
	private static final Pattern NAME = Pattern.compile(NAME_PART + "(?:(?:\\p{Zs}+|[-'’‐])" + NAME_PART + ")*");
	private static final Pattern EDGE_WHITESPACE = Pattern.compile("(?U)^\\s++|(?<!\\s)\\s++$");
	private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
	private static final Pattern MPIN = Pattern.compile("[0-9]{6}");
	private static final Pattern REPEATED_DIGIT = Pattern.compile("([0-9])\\1{5}");
	private final PostalDirectory postalDirectory;

	OnboardingValidation(PostalDirectory postalDirectory) {
		this.postalDirectory = postalDirectory;
	}

	CustomerProfile validate(OnboardingRequest request, LocalDate today) {
		if (request == null) {
			throw ApiException.invalid("Provide an onboarding request.");
		}
		String firstName = name(request.firstName(), "first name");
		String middleName = request.middleName() == null ? null : name(request.middleName(), "middle name");
		String lastName = name(request.lastName(), "last name");
		LocalDate birthDate = birthDate(request.dateOfBirth(), today);
		Gender gender = enumValue(Gender.class, request.gender(), "gender");
		Occupation occupation = enumValue(Occupation.class, request.occupation(), "occupation");
		String address = required(request.addressLine(), 255, "residential address");
		if (address.codePoints().anyMatch(character ->
				Character.isISOControl(character) && character != '\r' && character != '\n' && character != '\t')) {
			throw ApiException.invalid("Enter a valid residential address.");
		}
		String city = required(request.city(), 150, "city or locality");
		boolean addressMatches = postalDirectory.lookup(request.countryCode(), request.stateCode(), request.postalCode())
				.stream().anyMatch(locality -> locality.name().equals(city));
		if (!addressMatches) {
			throw ApiException.invalid("Choose a locality that matches the state and postal PIN.");
		}
		PrivacyPolicy.CURRENT.requireAcknowledgement(request.privacyAcknowledged(), request.policyVersion());
		validateMpin(request.mpin(), request.confirmMpin());
		return new CustomerProfile(firstName, middleName, lastName, birthDate, gender, occupation, address,
				city, request.stateCode(), request.countryCode(), request.postalCode());
	}

	private String name(String raw, String field) {
		String value = required(raw, 100, field);
		if (!NAME.matcher(value).matches()) {
			throw ApiException.invalid("Enter a valid " + field + ".");
		}
		return value;
	}

	private String required(String raw, int limit, String field) {
		String value = raw == null ? "" : EDGE_WHITESPACE.matcher(raw).replaceAll("");
		if (value.isEmpty() || value.codePointCount(0, value.length()) > limit) {
			throw ApiException.invalid("Enter a " + field + " of at most " + limit + " characters.");
		}
		return value;
	}

	private LocalDate birthDate(String value, LocalDate today) {
		LocalDate date;
		try {
			date = value != null && DATE.matcher(value).matches() ? LocalDate.parse(value) : null;
		} catch (DateTimeParseException exception) {
			date = null;
		}
		if (date == null || date.getYear() < 1000 || date.isAfter(today)) {
			throw ApiException.invalid("Enter a valid date of birth.");
		}
		if (Period.between(date, today).getYears() < 18) {
			throw new ApiException(HttpStatus.FORBIDDEN, "AGE_INELIGIBLE", "You must be at least 18 years old.");
		}
		return date;
	}

	private <T extends Enum<T>> T enumValue(Class<T> type, String value, String field) {
		if (value != null) {
			try {
				return Enum.valueOf(type, value);
			} catch (IllegalArgumentException ignored) {
				// Return only the field name.
			}
		}
		throw ApiException.invalid("Choose a supported " + field + ".");
	}

	private void validateMpin(String mpin, String confirmation) {
		if (mpin == null || confirmation == null || !MPIN.matcher(mpin).matches()
				|| !MPIN.matcher(confirmation).matches()) {
			throw ApiException.invalid("Enter and confirm a six-digit MPIN using digits 0–9.");
		}
		if (!mpin.equals(confirmation)) {
			throw ApiException.invalid("The MPIN entries must match.");
		}
		if (REPEATED_DIGIT.matcher(mpin).matches() || "012345678901234".contains(mpin)
				|| "987654321098765".contains(mpin)) {
			throw ApiException.invalid("Choose an MPIN without six repeated or consecutive digits.");
		}
	}
}
