package com.banking.fastpay.banking;

import com.banking.fastpay.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/fastpay")
class BankingController {
	private final BankingQueries queries;
	private final Payments payments;

	BankingController(BankingQueries queries, Payments payments) {
		this.queries = queries;
		this.payments = payments;
	}

	@GetMapping("/accounts/me/balance")
	ResponseEntity<BankingQueries.Balance> balance() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.balance());
	}

	@PostMapping(path = "/transfers", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<BankingRepository.Receipt> transfer(@RequestBody JsonNode body, HttpServletRequest request) {
		var keys = Collections.list(request.getHeaders("Idempotency-Key"));
		if (keys.size() != 1) {
			throw ApiException.invalid("Provide one Idempotency-Key header.");
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(payments.transfer(body, keys.getFirst()));
	}

	@GetMapping("/transactions")
	ResponseEntity<BankingQueries.HistoryPage> history(@RequestParam(name = "page", required = false) String page,
			@RequestParam(name = "size", required = false) String size) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.history(page, size));
	}
}
