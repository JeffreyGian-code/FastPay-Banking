# FastPay core banking

FastPay supports INR balance lookup, transfers between customer accounts, and paginated transaction history. All three routes require the existing FastPay bearer token. Development and test operators can fund accounts with a local command.

## API

| Method and path | Success | Behavior |
| --- | --- | --- |
| `GET /fastpay/accounts/me/balance` | `200` | Returns `accountNumber`, `balance`, and `currency` from the caller's account, including frozen or closed accounts. |
| `POST /fastpay/transfers` | `200` | Returns `transactionReference`, `recipientAccountNumber`, `amount`, `currency`, `status`, and `createdAt` after commit. |
| `GET /fastpay/transactions?page=0&size=20` | `200` | Returns `transactions`, `page`, `size`, `totalElements`, and `totalPages`. |

Amounts and balances are JSON strings with two decimal places. Timestamps are ISO 8601 UTC. Each history item contains `transactionReference`, `direction`, `counterpartyAccountNumber`, `amount`, `currency`, `status`, and `createdAt`. A customer receiving development funds sees an `INCOMING` item with the treasury's account number. History includes both directions, sorted by posting time and then internal transaction ID, newest first. Both the page and its totals come from one MySQL snapshot. Pages past the end return an empty list. Successful responses and API errors carry `Cache-Control: no-store`.

```bash
curl -H "Authorization: Bearer $FASTPAY_TOKEN" \
  http://localhost:8080/fastpay/accounts/me/balance

curl -H "Authorization: Bearer $FASTPAY_TOKEN" \
  -H 'Idempotency-Key: transfer-4ccfd10d-5198-4d0e-aa4a-615cb00db807' \
  --json '{"recipientAccountNumber":"KP8R32H7MN5A","amount":"500.00"}' \
  http://localhost:8080/fastpay/transfers

curl -H "Authorization: Bearer $FASTPAY_TOKEN" \
  'http://localhost:8080/fastpay/transactions?page=0&size=20'
```

The transfer body has exactly two fields. The recipient number uses 12 characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`. Send a positive amount as a plain decimal string with up to 17 integer digits and two fractional digits. The server supplies the sender, currency, status, and timestamps.

Send one idempotency key with 1–128 characters from `A–Z`, `a–z`, `0–9`, and `._~-`. Keys are case-sensitive and scoped to a user. After a timeout, network failure, or ambiguous server error, retry with the same key and payload. Equivalent decimal strings such as `500` and `500.00` share the same request fingerprint. A successful retry returns the original receipt even if the account status or transfer limit has since changed. A different valid payload with the same successful key returns `409`. Failed attempts roll back their reservation.

| HTTP status | Error codes |
| --- | --- |
| `400` | `INVALID_INPUT` for malformed fields, key, pagination, or self-transfer |
| `401` | `AUTHENTICATION_REQUIRED` |
| `403` | `ACCOUNT_REQUIRED` for balance or history without an account, `ACTIVE_ACCOUNT_REQUIRED` for an ineligible sender |
| `409` | `IDEMPOTENCY_CONFLICT` |
| `413` | `REQUEST_TOO_LARGE` |
| `422` | `RECIPIENT_UNAVAILABLE` for a nonexistent, ineligible or over-capacity recipient, `INSUFFICIENT_BALANCE`, or `TRANSFER_LIMIT_EXCEEDED` |
| `429` | `RATE_LIMITED` with `Retry-After` in seconds |
| `500` | `INTERNAL_ERROR` for unexpected failures |
| `503` | `TRANSFER_TEMPORARILY_UNAVAILABLE` after bounded retries of MySQL locking failures |

## Fund a local account

Start your local MySQL instance, open a customer account through the standard onboarding flow, and copy its account number from the dashboard. From the repository root, run this one-shot process under an operator account with access to the local FastPay configuration and database. Replace the example account number and use a fresh funding key for each intended credit.

```powershell
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.arguments=--spring.profiles.active=dev --fastpay.banking.dev-funding.enabled=true --fund-account=KP8R32H7MN5A --fund-amount=500.00 --fund-key=local-funding-001'
```

On macOS and Linux, use `./mvnw` with the same arguments. The command runs without an HTTP listener, logs the committed transaction reference, and exits. The regular application can continue running. Rerun the command with the same key and arguments if the receipt is lost. Funding keys are scoped to the recipient owner and kept in a separate key namespace from customer transfer keys.

The first valid funding request creates a single ownerless treasury with an immutable INR 1,000,000.00 opening balance recorded on its account row. Treasury initialization commits separately to make the opening record auditable even if the subsequent payment fails. Each funding payment debits that finite balance and credits the customer through the same posting and ledger logic as ordinary transfers. Subsequent requests use the existing treasury. Normal accounts always open at INR 0.00.

Funding is disabled by default. It requires both an explicit enable flag and the `dev` or `test` profile. Either `prod` or `production` disables it, including when combined with `dev` or `test`. The runner is excluded from web applications. Control deployment profiles, credentials, and command access through the operator environment. A customer token grants no funding privileges.

## Posting and persistence

FastPay keeps its existing Spring Boot modular monolith, JDBC data access, JWT validation, and default-deny route rules. The banking HTTP layer passes validated request data to the business services. Balance and history derive ownership from the security context. The posting service resolves ownership and checks account eligibility from locked database rows.

Before V4, the database already had exact INR balances, committed-transfer history indexes, and account-number protections. V2 limited all accounts to the customer kind. The posting path required a treasury exception, ledger and idempotency persistence, rate limits, and explicit rules for the newly authorized routes. The existing JDBC, transaction manager, Actuator, and MySQL Testcontainers dependencies support these changes.

One fresh MySQL transaction reserves the user and key, locks the account rows in ascending primary-key order, checks the limit and both resulting balances, writes the two balances, creates the transfer and two matching ledger entries, and attaches the receipt to the reservation. Commit completes before the service returns success. A completed reservation points to an immutable transfer whose retained recipient account number, amount, currency, status and UTC timestamp reconstruct the original response. Keeping the reservation and receipt indefinitely preserves replay behavior. MySQL deadlocks and row lock timeouts retry the entire transaction up to three attempts with jittered backoff.

`V4__CORE_BANKING.sql` extends `accounts` with an immutable opening balance and a unique treasury slot, and extends `transfers` with type and status. It adds `ledger_entries`, `transfer_requests`, and `banking_rate_limits`. Restrictive foreign keys preserve historical accounts. Unique direction per transfer, positive amounts, INR checks, non-negative balances, and immutability triggers protect the records. The existing source and destination history indexes serve both history directions. A legacy transfer receives a matching debit and credit, and each legacy opening balance is derived as the stored balance minus the net movement in those transfers. The Flyway history records when this baseline was established. An old opening balance describes the migration baseline because earlier releases recorded no original opening events.

Before upgrading an existing database, back it up and pause writers. Check that the derived opening balance below fits `DECIMAL(19,2)`. Investigate any returned account before applying V4. MySQL commits DDL separately, so use the backup and inspect the Flyway history if the migration stops midway. The migration user requires trigger-creation privileges. Apply the migration with strict MySQL SQL mode.

```sql
WITH movements AS (
    SELECT source_account_id AS account_id, -amount AS delta FROM transfers
    UNION ALL
    SELECT destination_account_id, amount FROM transfers
), net AS (
    SELECT account_id, SUM(delta) AS amount FROM movements GROUP BY account_id
)
SELECT a.id, a.balance - COALESCE(net.amount, 0) AS derived_opening_balance
FROM accounts a LEFT JOIN net ON net.account_id = a.id
HAVING derived_opening_balance < 0 OR derived_opening_balance > 99999999999999999.99;
```

## Configuration and monitoring

| Spring property | Default |
| --- | --- |
| `fastpay.banking.transfer-limit` | INR 100,000.00 per customer transfer |
| `fastpay.banking.history.max-page-size` | 100, with a configurable range of 1 to 1,000 |
| `fastpay.banking.rate-limit.reads` | 120 balance and history requests combined per user per window |
| `fastpay.banking.rate-limit.transfers` | 20 transfer attempts per user per window |
| `fastpay.banking.rate-limit.window-seconds` | 60 seconds |
| `fastpay.banking.reconciliation.cron` | `0 */15 * * * *` in UTC |
| `fastpay.banking.dev-funding.enabled` | `false` |

Rate limits use MySQL and are shared across FastPay instances. Sender eligibility, limit, and balance errors take precedence over recipient availability errors. Parameterized recipient lookups share one error for absent, restricted and over-capacity recipients. Financial audit records contain event fields, internal actor IDs for customer transfers, and transaction references for committed movements. Request bodies, keys, tokens, and account balances stay out of these logs.

Reconciliation reads a single repeatable-read snapshot. It compares each stored balance to the recorded opening balance plus signed ledger movements, and compares each transfer with its expected debit and credit. A discrepancy emits a structured `reconciliation_discrepancy` error with mismatch counts. A failed run emits `reconciliation_failed`. Reconciliation leaves financial records untouched.

| Micrometer meter | Dimensions |
| --- | --- |
| `fastpay.transfers.requests` | `outcome=success,duplicate,failure` for requests reaching the posting service |
| `fastpay.transfers.lock_failures` | `reason=deadlock,timeout` per failed attempt |
| `fastpay.transfers.processing` | Transfer processing timer |
| `fastpay.reconciliation.runs` | `outcome=clean,discrepancy,error` |

Route reconciliation error events or increases in the discrepancy and error counters to the deployment's alert destination. Export application meters through the deployment's monitoring integration. The existing public Actuator exposure remains limited to health.

## Operational limits

- Successful idempotency reservations are retained indefinitely. History uses offset pagination with a stable order within each snapshot. Concurrent new postings can shift offsets between separate requests.
- Reconciliation scans financial records. Its interval and database capacity determine the cost at scale.
- The MySQL session lock-wait timeout controls how long an individual row lock can wait. The service bounds the number of attempts. Configure the timeout to fit the deployment's request deadline.
- Balance changes use the posting module. A privileged SQL operator can bypass application authorization and perform direct balance writes. Restrict database credentials and use reconciliation alerts to surface divergence.
- Running the command assumes a trusted operator with local configuration and database access. Deploy production with the `prod` or `production` profile and keep production credentials out of development environments.

## Files changed

| Location | Files |
| --- | --- |
| `src/main/java/com/banking/fastpay/banking/` | `BankingController.java`, `BankingQueries.java`, `BankingRepository.java`, `Payments.java`, `PaymentRequest.java`, `DevelopmentFunding.java`, `BankingRateLimit.java`, `BankingWebConfiguration.java`, `BankingReconciliation.java` |
| `src/main/java/com/banking/fastpay/` | `FastPayApplication.java`, `auth/ApiPostFilter.java`, `auth/AuthSecurityConfiguration.java`, `onboarding/AccountNumberGenerator.java`, `onboarding/AccountRepository.java` |
| `src/main/resources/` | `application.properties`, `db/migration/V4__CORE_BANKING.sql` |
| `src/test/java/com/banking/fastpay/` | `banking/BankingIntegrationTests.java`, `banking/DevelopmentFundingTests.java`, `banking/PaymentRequestTests.java`, `onboarding/OnboardingMigrationTests.java` |
| Documentation | `README.md`, `docs/core-banking.md`, `docs/decisions/fastpay-auth-api.md`, `docs/decisions/fastpay-data-model.md` |

## Verification

```powershell
mvn -ntp '-Dspring.test.context.cache.maxSize=2' test -l target/core-banking-final.log
git diff --check
```

The full suite passed 234 tests with zero failures, errors, or skips on JDK 25 and MySQL 8.4 Testcontainers. It includes 19 banking integration tests, 17 payment validation and funding configuration tests, the legacy migration test, and the existing registration, authentication, onboarding, account, and security regression suites.

The database tests inject failures after both balance writes and during transfer, ledger, and idempotency persistence. They exercise concurrent spending, opposite transfers, receipt replay, ledger immutability, reconciliation, and the one-shot funding command. They exercise a native InnoDB lock timeout and use a MySQL trigger to inject the deadlock error for deterministic retry-exhaustion coverage.
