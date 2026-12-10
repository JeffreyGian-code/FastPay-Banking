package com.banking.fastpay.banking;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class BankingReconciliation {
	private static final Logger LOG = LoggerFactory.getLogger(BankingReconciliation.class);
	private final JdbcClient jdbc;
	private final MeterRegistry meters;
	private final TransactionTemplate snapshot;

	BankingReconciliation(JdbcClient jdbc, MeterRegistry meters, PlatformTransactionManager transactions) {
		this.jdbc = jdbc;
		this.meters = meters;
		this.snapshot = new TransactionTemplate(transactions);
		this.snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.snapshot.setReadOnly(true);
	}

	@Scheduled(cron = "${fastpay.banking.reconciliation.cron:0 */15 * * * *}", zone = "UTC")
	void scheduledCheck() {
		try {
			verify();
		} catch (RuntimeException failure) {
			meters.counter("fastpay.reconciliation.runs", "outcome", "error").increment();
			LOG.atError().addKeyValue("event", "reconciliation_failed")
					.addKeyValue("failureType", failure.getClass().getSimpleName()).log("Banking reconciliation could not run");
		}
	}

	Report verify() {
		var report = Objects.requireNonNull(snapshot.execute(status -> new Report(balanceMismatches(), transferMismatches())));
		String outcome = report.clean() ? "clean" : "discrepancy";
		meters.counter("fastpay.reconciliation.runs", "outcome", outcome).increment();
		if (!report.clean()) {
			LOG.atError().addKeyValue("event", "reconciliation_discrepancy")
					.addKeyValue("balanceMismatches", report.balanceMismatches())
					.addKeyValue("transferMismatches", report.transferMismatches()).log("Banking reconciliation found discrepancies");
		}
		return report;
	}

	private long balanceMismatches() {
		return jdbc.sql("""
				SELECT COUNT(*) FROM accounts a
				LEFT JOIN (
				    SELECT account_id, SUM(CASE WHEN direction = 'INCOMING' THEN amount ELSE -amount END) AS net
				    FROM ledger_entries GROUP BY account_id
				) ledger ON ledger.account_id = a.id
				WHERE a.balance <> a.opening_balance + COALESCE(ledger.net, 0)
				""").query(Long.class).single();
	}

	private long transferMismatches() {
		return jdbc.sql("""
				SELECT COUNT(*)
				FROM transfers t
				LEFT JOIN ledger_entries debit ON debit.transfer_id = t.id AND debit.direction = 'OUTGOING'
				LEFT JOIN ledger_entries credit ON credit.transfer_id = t.id AND credit.direction = 'INCOMING'
				WHERE debit.id IS NULL OR credit.id IS NULL
				    OR debit.account_id <> t.source_account_id OR credit.account_id <> t.destination_account_id
				    OR debit.amount <> t.amount OR credit.amount <> t.amount
				    OR debit.currency <> t.currency OR credit.currency <> t.currency
				    OR debit.created_at <> t.posted_at OR credit.created_at <> t.posted_at
				""").query(Long.class).single();
	}

	record Report(long balanceMismatches, long transferMismatches) {
		boolean clean() {
			return balanceMismatches == 0 && transferMismatches == 0;
		}
	}
}
