package com.banking.fastpay.onboarding;

import com.banking.fastpay.api.ApiException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
class PostalDirectory {
	static final String COUNTRY = "IN";
	private final List<State> states;
	private final Map<String, State> statesByCode = new HashMap<>();
	private final Map<String, List<Locality>> localitiesByPin = new HashMap<>();

	PostalDirectory(@Value("classpath:postal/states.tsv") Resource stateFile,
			@Value("${fastpay.onboarding.postal-directory:classpath:postal/offices.tsv.gz}") Resource officeFile)
			throws IOException {
		if (!(officeFile instanceof ClassPathResource) && !officeFile.isFile()) {
			throw new IOException("The postal directory must be a local resource.");
		}
		try (var reader = new BufferedReader(new InputStreamReader(stateFile.getInputStream(), StandardCharsets.UTF_8))) {
			for (String line; (line = reader.readLine()) != null;) {
				String[] fields = line.split("\t", -1);
				statesByCode.put(fields[0], new State(fields[0], fields[1]));
			}
		}
		states = statesByCode.values().stream().sorted(Comparator.comparing(State::name)).toList();
		try (var stream = officeFile.getInputStream();
				var directory = officeFile.getFilename() != null && officeFile.getFilename().endsWith(".gz")
						? new GZIPInputStream(stream) : stream;
				var reader = new BufferedReader(new InputStreamReader(directory, StandardCharsets.UTF_8))) {
			for (String line; (line = reader.readLine()) != null;) {
				String[] fields = line.split("\t", -1);
				if (fields.length != 3 || !validPin(fields[0]) || !statesByCode.containsKey(fields[1])
						|| fields[2].isBlank() || fields[2].codePointCount(0, fields[2].length()) > 150) {
					throw new IOException("Invalid postal reference data.");
				}
				localitiesByPin.computeIfAbsent(fields[0], pin -> new ArrayList<>())
						.add(new Locality(fields[1], fields[2]));
			}
		}
		if (states.isEmpty() || localitiesByPin.isEmpty()) {
			throw new IOException("Postal reference data is empty.");
		}
	}

	List<State> states() {
		return states;
	}

	List<Locality> lookup(String countryCode, String stateCode, String postalCode) {
		if (!COUNTRY.equals(countryCode) || stateCode == null || !statesByCode.containsKey(stateCode)
				|| !validPin(postalCode)) {
			throw ApiException.invalid("Choose India, a supported state and a valid six-digit postal PIN.");
		}
		return localitiesByPin.getOrDefault(postalCode, List.of()).stream()
				.filter(locality -> locality.stateCode().equals(stateCode)).toList();
	}

	private boolean validPin(String postalCode) {
		return postalCode != null && postalCode.matches("[1-9][0-9]{5}");
	}

	record State(String code, String name) {
	}

	record Locality(String stateCode, String name) {
	}
}
