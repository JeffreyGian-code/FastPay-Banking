# FastPay v1 data model

FastPay needs three MySQL InnoDB tables for registration, login, balance lookup, and internal transfer history. `users` holds customer identities and credentials, `accounts` holds current balances, and `transfers` records completed movements. Assume one customer account per registered user, INR as the simulator currency, and zero opening balances for customers.

```mermaid
erDiagram
    users |o..o| accounts : owns
    accounts ||..o{ transfers : sends
    accounts ||..o{ transfers : receives
```

Registration creates a user and their customer account in one transaction. A customer account has exactly one owner. A simulator reserve account has no user owner. Each transfer has exactly one source and one destination.

## Tables and constraints

All columns are `NOT NULL` except `accounts.user_id` for reserve accounts. Use signed `BIGINT` identity primary keys internally, random UUIDs stored as `CHAR(36)` for public account and transfer references, and `DATETIME(6)` timestamps written in UTC. Use exact comparisons for canonical identifiers. Use foreign keys with default restrictive behavior to preserve historical references.

### `users`

| Column | MySQL type | Rule |
| --- | --- | --- |
| `id` | `BIGINT` | Primary key |
| `email` | `VARCHAR(254)` | Unique canonical login identifier |
| `password_hash` | `VARCHAR(255)` | Encoded password from Spring Security's configured password encoder |
| `created_at` | `DATETIME(6)` | Registration time |

Apply the same email normalization at registration and login. Trim surrounding whitespace, validate the address, and lowercase using `Locale.ROOT` as the application's login policy. Compare stored normalized values with a binary collation so uniqueness follows that policy. Let the unique constraint resolve concurrent registrations for the same email. Keep the encoded password out of API responses and logs.

### `accounts`

| Column | MySQL type | Rule |
| --- | --- | --- |
| `id` | `BIGINT` | Primary key |
| `public_id` | `CHAR(36)` | Unique account reference shared with the sender |
| `user_id` | `BIGINT` | Nullable foreign key to `users.id`, unique for customer ownership |
| `kind` | `VARCHAR(20)` | `CUSTOMER` or `SIMULATOR_RESERVE` |
| `status` | `VARCHAR(10)` | `ACTIVE`, `FROZEN`, or `CLOSED` |
| `currency` | `CHAR(3)` | `INR` in v1, immutable once opened |
| `balance` | `DECIMAL(19,2)` | Default `0.00`, check `balance >= 0` |
| `created_at` | `DATETIME(6)` | Account opening time |

Add a table check requiring `user_id IS NOT NULL` for `CUSTOMER` and `user_id IS NULL` for `SIMULATOR_RESERVE`. Add checks for the allowed status and currency. Treat ownership and kind as immutable. Only `ACTIVE` accounts participate in transfers. The service can close an account only at zero balance and retains its row for history. Any status change must use the same account lock as transfer posting.

### `transfers`

| Column | MySQL type | Rule |
| --- | --- | --- |
| `id` | `BIGINT` | Primary key and history pagination tiebreaker |
| `public_id` | `CHAR(36)` | Unique receipt and lookup reference |
| `source_account_id` | `BIGINT` | Foreign key to `accounts.id` |
| `destination_account_id` | `BIGINT` | Foreign key to `accounts.id` |
| `amount` | `DECIMAL(19,2)` | Check `amount > 0` |
| `currency` | `CHAR(3)` | `INR` in v1, copied from the accounts at posting |
| `posted_at` | `DATETIME(6)` | Posting time |

Add checks for distinct source and destination IDs and for the allowed currency. Each row represents a completed transfer. Insert it in the same transaction as the balance changes and expose no update or delete operation for posted rows. Rejected requests leave no transfer row. Omit explicit foreign-key referential actions on columns used by checks. MySQL checks can enforce rules within a row, while the service enforces rules involving both accounts. [MySQL 8.4 check constraints](https://dev.mysql.com/doc/refman/8.4/en/create-table-check-constraints.html)

Index `(source_account_id, posted_at, id)` and `(destination_account_id, posted_at, id)`. Fetch outgoing and incoming rows with `UNION ALL` and paginate newest first using `(posted_at, id)` as the cursor. Derive direction from the account's role in the transfer. Authorize history and receipt lookups through account ownership, since a public UUID only identifies a record.

## Transfer posting

1. Resolve the source from the authenticated user's account and look up the recipient by `public_id`. Parse the amount as a Java `BigDecimal`. Require a positive value representable exactly at two decimal places and within `DECIMAL(19,2)` bounds.
2. In one service transaction, lock the two account rows by primary key in ascending ID order using `SELECT ... FOR UPDATE` or the JPA pessimistic write equivalent. Read the balances and statuses from the locked rows. [MySQL 8.4 locking reads](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html)
3. Verify that the source still belongs to the caller, the accounts are distinct and active, both are customer accounts for a public transfer, and their currencies match. Require enough funds in the source and verify that the resulting destination balance fits the column's precision.
4. Subtract the amount from the source, add it to the destination, and insert one transfer row. Commit all three writes together. A rejection or rollback must leave both balances and transfer history as they were.

Customer balances begin at zero. A development or test fixture can initialize a reserve with a documented starting supply and fund customers by posting reserve-to-customer transfers through a trusted fixture path. That path uses the same atomic debit, credit, and transfer record. Public transfers can move funds only between customer accounts.

## Roadmap extensions

- **Level 6, idempotency.** Add a `transfer_requests` table with a unique `(user_id, idempotency_key)`, request fingerprint, status, and final outcome, with a transfer foreign key for successful posts. Commit a successful outcome with its transfer. Until this exists, submitting a fresh request after an ambiguous timeout can post a second transfer.
- **Level 8, ledger.** Backfill one signed debit and one equal credit per historical transfer, using the transfer ID to make the backfill repeatable. Record the original reserve supply as an opening posting with a system counterpart. Reconcile the reconstructed balances before switching to ledger-backed balances, and continue updating the stored balance projection in the same transaction as new postings. Post corrections as new reversing movements.

The first Flyway migration should create these three tables and their constraints. The implementation should verify the migration and exercise duplicate registration, atomic rollback, concurrent debits, and both sides of transfer history against MySQL 8.4. See the [FastPay engineering roadmap](../../roadmap.md).
