package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import com.fasterxml.jackson.annotation.JsonCreator;
import tools.jackson.databind.JsonNode;

record OnboardingRequest(String firstName, String middleName, String lastName, String dateOfBirth,
		String gender, String occupation, String addressLine, String countryCode, String stateCode,
		String postalCode, String city, boolean privacyAcknowledged, boolean analyticsConsent,
		String policyVersion, String mpin, String confirmMpin) {

	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	static OnboardingRequest fromJson(JsonNode body) {
		if (body == null || !body.isObject()) {
			throw ApiException.invalid("Provide an onboarding request object.");
		}
		return new OnboardingRequest(
				text(body, "firstName"), text(body, "middleName"), text(body, "lastName"),
				text(body, "dateOfBirth"), text(body, "gender"), text(body, "occupation"),
				text(body, "addressLine"), text(body, "countryCode"), text(body, "stateCode"),
				text(body, "postalCode"), text(body, "city"), decision(body, "privacyAcknowledged"),
				decision(body, "analyticsConsent"), text(body, "policyVersion"), text(body, "mpin"),
				text(body, "confirmMpin"));
	}

	private static String text(JsonNode body, String field) {
		JsonNode value = body.path(field);
		if (value.isMissingNode() || value.isNull()) {
			return null;
		}
		if (!value.isTextual()) {
			throw ApiException.invalid(field + " must be a string.");
		}
		return value.stringValue();
	}

	private static boolean decision(JsonNode body, String field) {
		JsonNode value = body.path(field);
		if (value.isMissingNode()) {
			return false;
		}
		if (!value.isBoolean()) {
			throw ApiException.invalid(field + " must be a boolean.");
		}
		return value.booleanValue();
	}

	@Override
	public String toString() {
		return "OnboardingRequest[redacted]";
	}
}
