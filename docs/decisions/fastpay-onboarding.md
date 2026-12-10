# Customer onboarding and savings accounts

Registration creates the login identity. A signed-in customer can open one Indian rupee savings account with a zero balance and an initial status of `ACTIVE`. Spring Security verifies the user before onboarding runs. The services use the authenticated user's ID for account reads and onboarding writes and read account status from MySQL on every status or dashboard request.

## API

Every endpoint below requires `Authorization: Bearer <accessToken>`. Newly opened accounts receive a server-generated, immutable, 12-character `accountNumber` using the alphabet `ABCDEFGHJKMNPQRSTUVWXYZ23456789`.

| Method and path | Successful response |
| --- | --- |
| `GET /fastpay/users/me` | `200` with `accountExists`, `onboardingStatus` and `accountStatus`. A user without an account receives `false`, `REQUIRED` and `null`. Any existing account returns `true`, `COMPLETED` and its current status, which can be `ACTIVE`, `FROZEN` or `CLOSED`. |
| `GET /fastpay/onboarding/reference` | `200` with `states` as a list of `{code, name}`, `privacyPolicy` as `{version, notice}`, and `businessTimezone` as `Asia/Kolkata`. |
| `GET /fastpay/locations/postal-codes?countryCode=IN&stateCode=DL&postalCode=110001` | `200` with a list of `{stateCode, name}` locality options. A well-formed query with zero matches returns an empty list. |
| `POST /fastpay/accounts` | `201` with `accountNumber`, `accountType`, `currency`, `status` and `balance`. |
| `GET /fastpay/accounts/me` | `200` with the same account fields for the caller's active account. Returns `403` for users without an active account. |

Send a single JSON object when the two onboarding steps are complete. Populate `city` with the exact locality name from the postal lookup and `policyVersion` with the version returned by the reference endpoint.

```json
{
  "firstName": "Asha",
  "middleName": null,
  "lastName": "Sharma",
  "dateOfBirth": "1995-07-14",
  "gender": "FEMALE",
  "occupation": "SALARIED",
  "addressLine": "10 Example Road",
  "countryCode": "IN",
  "stateCode": "DL",
  "postalCode": "110001",
  "city": "New Delhi GPO",
  "privacyAcknowledged": true,
  "analyticsConsent": false,
  "policyVersion": "2026-12-09",
  "mpin": "027819",
  "confirmMpin": "027819"
}
```

- `firstName` and `lastName` are required. Omit `middleName` or send `null` when absent. Names allow Unicode letters and combining marks, spaces, hyphens and apostrophes. Each trimmed name must contain between 1 and 100 characters. The trimmed residential address is required and limited to 255 characters.
- `gender` accepts `MALE` or `FEMALE`. `occupation` accepts `SALARIED`, `SELF_EMPLOYED`, `STUDENT`, `RETIRED`, `UNEMPLOYED`, `HOMEMAKER` or `OTHER`.
- Age is calculated from the validated ISO date of birth using the server clock and the India business calendar. Customers become eligible on their 18th birthday. For a February 29 birth, the minimum-age threshold falls on March 1 in a non-leap year.
- `privacyAcknowledged` must be `true` for the current version. `analyticsConsent` defaults to `false`. Both decisions are recorded against that version and the same server UTC timestamp. Publish a new version when the policy changes and retain previously published text for historical consent records.
- MPIN entries must be JSON strings of six ASCII digits and must match. The weak-PIN rule rejects six identical digits and ascending or descending consecutive runs, including runs that wrap between nine and zero.
- Ownership, public ID, type, status, currency, balance and timestamps come from the server. The request decoder reads only the onboarding fields in the contract.

Validation errors return `400 INVALID_INPUT`, an ineligible customer returns `403 AGE_INELIGIBLE`, and an existing account or stale privacy version returns `409` with `ACCOUNT_ALREADY_EXISTS` or `STALE_PRIVACY_POLICY`. Authentication failures return `401 AUTHENTICATION_REQUIRED` with a Bearer challenge before onboarding runs. An oversized body returns `413 REQUEST_TOO_LARGE` before the onboarding service runs. A rate-limited request returns `429 RATE_LIMITED` with a `Retry-After` duration in seconds. Unexpected application and database failures return a generic `500 INTERNAL_ERROR`. If creation times out or the response is lost, query `GET /fastpay/users/me` before retrying. [API error contract](../frontend-integration.md#errors-and-retry-behavior)

## Database upgrade

V2 preserves the `users`, `accounts` and `transfers` tables, requires `accounts.user_id`, and recreates the owner foreign key after changing nullability. Historical customer accounts receive the `SAVINGS` type and are treated as existing accounts even if their onboarding records predate this feature.

V3 assigns unique account numbers to historical accounts by encoding their row order by internal ID. It enforces format, uniqueness and non-nullability, reserves the backfilled numbers, installs immutability and reservation triggers, and then drops the account UUID column. Internal IDs, ownership, balances, statuses, timestamps and existing foreign keys are preserved. Pause writes and back up before V3 because MySQL DDL commits independently. The migration user needs permission to create triggers. When binary logging is enabled, provision the trigger-creation permissions or server setting before applying V3. Local Compose enables `log_bin_trust_function_creators`.

On an existing database, pause application writes and take a backup before running Flyway. Inspect the current `accounts` definition and use the following query to identify V1 reserve rows that require an operational decision before the upgrade.

```sql
SHOW CREATE TABLE accounts;
SELECT COUNT(*) AS incompatible_accounts
FROM accounts
WHERE user_id IS NULL OR kind <> 'CUSTOMER';
```

V2 checks the customer kind before making other schema changes. The V1 ownership constraint ties the reserve kind to an absent owner, so the combination blocks the migration on an incompatible row without modifying it. Resolve incompatible records through a separately approved migration plan. MySQL commits schema statements separately, so inspect the schema and Flyway history before retrying a failed upgrade.

| Table | Purpose |
| --- | --- |
| `customer_profiles` | One profile per user. Stores names, DOB, gender, occupation, validated address and UTC creation and update timestamps. |
| `user_consents` | Append-only consent history linked to the user. Stores the decision type, policy version, boolean decision and UTC recording timestamp. |
| `account_credentials` | One MPIN hash and two UTC timestamps per account. |
| `onboarding_rate_limits` | One rate-limit counter per user, with a UTC epoch window start. Operational counters are independent of onboarding records. |

The service validates every request and hashes the MPIN before inserting onboarding records. Each attempt uses a fresh transaction for the account, number reservation, profile, both consent decisions and credential. An account-number collision rolls back the attempt and triggers a new number, up to five attempts total. The database's unique owner constraint resolves races, and the corresponding duplicate-key violation becomes a conflict. Other persistence failures roll back all onboarding writes. The dashboard uses the active-account check on the server.

## Deployment and credentials

- Set `FASTPAY_MPIN_PEPPER` to at least 32 cryptographically random bytes encoded with standard Base64. Use a separate value from `FASTPAY_JWT_SIGNING_KEY` and keep both in a secret manager for deployed environments. The launcher generates independent local values. Retain the pepper securely for the lifetime of the hashes that use it. MPIN verification, reset and pepper rotation are out of scope.
- MPIN hashing uses HMAC-SHA-256 keyed by the pepper, then BCrypt with cost 12 and a fresh salt for each credential. The hash carries a scheme version. The API keeps MPINs, their confirmation and hashes out of responses, and logs a fixed message on unexpected failures. Keep HTTP payload logging, JDBC bind tracing, and request-body collection by proxies and monitoring tools disabled.
- Serve deployed traffic only over HTTPS at the ingress, or configure HTTPS at the application server. Bind any plaintext upstream to the private network. For public deployment, enforce request body size and ingress rate limits. The application rate-limits authenticated account creation attempts per user across instances using MySQL. Configure the defaults of five attempts per 60-second fixed window with `FASTPAY_ONBOARDING_RATE_LIMIT_ATTEMPTS` and `FASTPAY_ONBOARDING_RATE_LIMIT_WINDOW_SECONDS`. Other endpoint-specific throttling remains a deployment concern.
- The developer console keeps unfinished form data and tokens in page memory and clears MPIN fields on submission and on leaving the MPIN step. Its copy button intentionally puts the login response on the clipboard for manual paste. Restrict access to the developer console in deployed environments.

## Postal data

The application reads a bundled local snapshot containing 157,072 unique postal office records across 19,300 PINs and 36 states and union territories. The UI uses official post office names as locality choices. The lookup checks the postal directory for the submitted country, state, PIN and locality. The dataset covers postal offices and cannot validate individual street addresses.

The import discards unused columns, trims office names, assigns state codes and deduplicates the exact PIN, state and office tuples. Refresh the offline files with `python tools/import_postal_directory.py path/to/india-post.csv` using a Department of Posts CSV with the same columns. The bundled dataset is a 2024 snapshot. The source hash, attribution and mirror are recorded alongside the data. Tests use a small deterministic local fixture. [Postal directory attribution](../../src/main/resources/postal/NOTICE.md)
