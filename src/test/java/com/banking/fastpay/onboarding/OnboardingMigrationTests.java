package com.banking.fastpay.onboarding;

import java.math.BigDecimal;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

import static com.banking.fastpay.onboarding.AccountNumberGeneratorTests.FORMAT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnboardingMigrationTests {
	@Test
	void migrationPreservesOwnedAccountsAndStopsBeforeChangingAnOwnerlessLegacyAccount() {
		try (var mysql = new MySQLContainer("mysql:8.4").withDatabaseName("fastpay_migration_test")
				.withCommand("--log-bin-trust-function-creators=1")) {
			mysql.start();
			var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
			var jdbc = new JdbcTemplate(source);
			Flyway.configure().dataSource(source).target("1").load().migrate();
			jdbc.update("INSERT INTO users (email, password_hash, created_at) VALUES ('legacy@example.com', 'fixture', UTC_TIMESTAMP(6))");
			long owner = jdbc.queryForObject("SELECT id FROM users WHERE email='legacy@example.com'", Long.class);
			String owned = UUID.randomUUID().toString();
			String reserve = UUID.randomUUID().toString();
			jdbc.update("""
					INSERT INTO accounts (public_id,user_id,kind,status,currency,balance,created_at)
					VALUES (?,?,'CUSTOMER','FROZEN','INR',12.34,UTC_TIMESTAMP(6)),
					(?,NULL,'SIMULATOR_RESERVE','ACTIVE','INR',56.78,UTC_TIMESTAMP(6))
					""", owned, owner, reserve);
			var previousAccounts = jdbc.queryForList("SELECT * FROM accounts ORDER BY id");
			var flyway = Flyway.configure().dataSource(source).load();
			assertThatThrownBy(flyway::migrate).isInstanceOf(FlywayException.class)
					.hasMessageContaining("chk_accounts_customer");
			assertThat(jdbc.queryForList("SELECT * FROM accounts ORDER BY id")).isEqualTo(previousAccounts);
			assertThat(jdbc.queryForObject("""
					SELECT IS_NULLABLE FROM information_schema.columns
					WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='user_id'
					""", String.class)).isEqualTo("YES");

			// Remove only the synthetic reserve from this disposable test database.
			jdbc.update("DELETE FROM accounts WHERE public_id=?", reserve);
			flyway.repair();
			assertThat(Flyway.configure().dataSource(source).target("2").load().migrate().migrationsExecuted).isOne();
			jdbc.update("INSERT INTO users (email, password_hash, created_at) VALUES ('other@example.com', 'fixture', UTC_TIMESTAMP(6))");
			long other = jdbc.queryForObject("SELECT id FROM users WHERE email='other@example.com'", Long.class);
			jdbc.update("""
					INSERT INTO accounts (public_id,user_id,kind,status,currency,balance,created_at)
					VALUES (?,?,'CUSTOMER','ACTIVE','INR',56.78,UTC_TIMESTAMP(6))
					""", reserve, other);
			long ownedId = jdbc.queryForObject("SELECT id FROM accounts WHERE user_id=?", Long.class, owner);
			long otherId = jdbc.queryForObject("SELECT id FROM accounts WHERE user_id=?", Long.class, other);
			jdbc.update("""
					INSERT INTO transfers (public_id,source_account_id,destination_account_id,amount,currency,posted_at)
					VALUES (?,?,?,2.50,'INR',UTC_TIMESTAMP(6))
					""", UUID.randomUUID().toString(), ownedId, otherId);
			jdbc.update("""
					INSERT INTO account_credentials (account_id,mpin_hash,created_at,updated_at)
					VALUES (?,'fixture',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
					""", ownedId);
			var legacyAccounts = jdbc.queryForList("SELECT * FROM accounts ORDER BY id");
			var transfers = jdbc.queryForList("SELECT * FROM transfers");
			var credentials = jdbc.queryForList("SELECT * FROM account_credentials");

			var versionThree = Flyway.configure().dataSource(source).target("3").load();
			assertThat(versionThree.migrate().migrationsExecuted).isOne();
			assertThat(versionThree.migrate().migrationsExecuted).isZero();
			var migratedAccounts = jdbc.queryForList("SELECT * FROM accounts ORDER BY id");
			assertThat(migratedAccounts).hasSize(2).extracting(row -> (String) row.get("account_number"))
					.doesNotHaveDuplicates().allSatisfy(number -> assertThat(number).matches(FORMAT));
			for (int index = 0; index < legacyAccounts.size(); index++) {
				var legacy = legacyAccounts.get(index);
				legacy.remove("public_id");
				assertThat(migratedAccounts.get(index)).containsAllEntriesOf(legacy).doesNotContainKey("public_id");
			}
			assertThat(migratedAccounts.getFirst()).containsEntry("balance", new BigDecimal("12.34"));
			assertThat(jdbc.queryForList("SELECT * FROM transfers")).isEqualTo(transfers);
			assertThat(jdbc.queryForList("SELECT * FROM account_credentials")).isEqualTo(credentials);
			assertThat(jdbc.queryForObject("""
					SELECT IS_NULLABLE FROM information_schema.columns
					WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='user_id'
					""", String.class)).isEqualTo("NO");
			assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET user_id=? WHERE id=?", owner + 100L, ownedId))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThatThrownBy(() -> jdbc.update("DELETE FROM accounts WHERE id=?", otherId))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThatThrownBy(() -> jdbc.update("UPDATE account_credentials SET account_id=? WHERE account_id=?",
					otherId + 100L, ownedId))
					.isInstanceOf(DataIntegrityViolationException.class);

			assertThat(flyway.migrate().migrationsExecuted).isOne();
			assertThat(flyway.migrate().migrationsExecuted).isZero();
			assertThat(jdbc.queryForMap("SELECT balance, opening_balance FROM accounts WHERE id=?", ownedId))
					.containsEntry("balance", new BigDecimal("12.34")).containsEntry("opening_balance", new BigDecimal("14.84"));
			assertThat(jdbc.queryForMap("SELECT balance, opening_balance FROM accounts WHERE id=?", otherId))
					.containsEntry("balance", new BigDecimal("56.78")).containsEntry("opening_balance", new BigDecimal("54.28"));
			assertThat(jdbc.queryForList("SELECT * FROM ledger_entries")).hasSize(2);
			assertThat(jdbc.queryForMap("SELECT * FROM transfers")).containsAllEntriesOf(transfers.getFirst())
					.containsEntry("transaction_type", "TRANSFER").containsEntry("status", "SUCCESS");
		}
	}
}
