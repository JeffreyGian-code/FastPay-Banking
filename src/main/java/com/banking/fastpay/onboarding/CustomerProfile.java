package com.banking.fastpay.onboarding;

import java.time.LocalDate;

record CustomerProfile(String firstName, String middleName, String lastName, LocalDate dateOfBirth,
		Gender gender, Occupation occupation, String addressLine, String city, String stateCode,
		String countryCode, String postalCode) {

	enum Gender { MALE, FEMALE }

	enum Occupation { SALARIED, SELF_EMPLOYED, STUDENT, RETIRED, UNEMPLOYED, HOMEMAKER, OTHER }

	@Override
	public String toString() {
		return "CustomerProfile[redacted]";
	}
}
