-- Pause application writes during this migration. MySQL commits DDL separately.
ALTER TABLE accounts
    ADD COLUMN opening_balance DECIMAL(19,2) NOT NULL DEFAULT 0.00,
    ADD CONSTRAINT chk_accounts_opening_balance CHECK (opening_balance >= 0);

-- Preserve stored balances and recover the opening baseline from existing posted transfers.
UPDATE accounts a
LEFT JOIN (
    SELECT account_id, SUM(delta) AS net
    FROM (
        SELECT source_account_id AS account_id, -amount AS delta FROM transfers
        UNION ALL
        SELECT destination_account_id, amount FROM transfers
    ) movements
    GROUP BY account_id
) history ON history.account_id = a.id
SET a.opening_balance = a.balance - COALESCE(history.net, 0);

ALTER TABLE accounts
    DROP FOREIGN KEY fk_accounts_user,
    DROP CHECK chk_accounts_customer,
    DROP CHECK chk_accounts_type,
    MODIFY user_id BIGINT NULL,
    ADD COLUMN treasury_slot TINYINT GENERATED ALWAYS AS (CASE WHEN kind = 'SIMULATOR_RESERVE' THEN 1 END) VIRTUAL,
    ADD CONSTRAINT uq_accounts_treasury UNIQUE (treasury_slot),
    ADD CONSTRAINT chk_accounts_banking_kind CHECK (
        (kind = 'CUSTOMER' AND user_id IS NOT NULL AND account_type = 'SAVINGS')
        OR (kind = 'SIMULATOR_RESERVE' AND user_id IS NULL AND account_type = 'TREASURY')
    );

ALTER TABLE accounts ADD CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE transfers
    ADD COLUMN transaction_type VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'TRANSFER',
    ADD COLUMN status VARCHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'SUCCESS',
    ADD CONSTRAINT chk_transfers_type CHECK (transaction_type IN ('TRANSFER', 'DEV_FUNDING')),
    ADD CONSTRAINT chk_transfers_status CHECK (status = 'SUCCESS');

CREATE TABLE ledger_entries (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    transfer_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    direction VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    amount DECIMAL(19,2) NOT NULL,
    currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_ledger_transfer_direction UNIQUE (transfer_id, direction),
    CONSTRAINT fk_ledger_transfer FOREIGN KEY (transfer_id) REFERENCES transfers (id),
    CONSTRAINT fk_ledger_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    INDEX ix_ledger_account (account_id),
    CONSTRAINT chk_ledger_direction CHECK (direction IN ('INCOMING', 'OUTGOING')),
    CONSTRAINT chk_ledger_amount CHECK (amount > 0),
    CONSTRAINT chk_ledger_currency CHECK (currency = 'INR')
) ENGINE = InnoDB;

INSERT INTO ledger_entries (transfer_id, account_id, direction, amount, currency, created_at)
SELECT id, source_account_id, 'OUTGOING', amount, currency, posted_at FROM transfers
UNION ALL
SELECT id, destination_account_id, 'INCOMING', amount, currency, posted_at FROM transfers;

CREATE TABLE transfer_requests (
    user_id BIGINT NOT NULL,
    idempotency_key VARCHAR(129) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fingerprint BINARY(32) NOT NULL,
    transfer_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT uq_request_transfer UNIQUE (transfer_id),
    CONSTRAINT fk_request_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_request_transfer FOREIGN KEY (transfer_id) REFERENCES transfers (id)
) ENGINE = InnoDB;

CREATE TABLE banking_rate_limits (
    user_id BIGINT NOT NULL,
    operation VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    window_start BIGINT NOT NULL,
    attempts INT NOT NULL,
    PRIMARY KEY (user_id, operation),
    CONSTRAINT fk_banking_limit_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT chk_banking_limit_operation CHECK (operation IN ('READ', 'TRANSFER')),
    CONSTRAINT chk_banking_limit_attempts CHECK (attempts > 0)
) ENGINE = InnoDB;

DELIMITER //
CREATE TRIGGER verify_opening_balance BEFORE INSERT ON accounts
FOR EACH ROW
BEGIN
    IF NEW.balance <> NEW.opening_balance
        OR (NEW.kind = 'CUSTOMER' AND NEW.opening_balance <> 0.00) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid opening balance';
    END IF;
END//

CREATE TRIGGER protect_account_banking_identity BEFORE UPDATE ON accounts
FOR EACH ROW
BEGIN
    IF NEW.id <> OLD.id OR NOT (NEW.user_id <=> OLD.user_id) OR NEW.kind <> OLD.kind
        OR NEW.account_type <> OLD.account_type OR NEW.currency <> OLD.currency
        OR NEW.opening_balance <> OLD.opening_balance OR NEW.created_at <> OLD.created_at THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Account identity and opening records are immutable';
    END IF;
END//

CREATE TRIGGER protect_account_opening_record BEFORE DELETE ON accounts
FOR EACH ROW
BEGIN
    IF OLD.opening_balance <> 0.00 OR OLD.balance <> 0.00 OR OLD.kind = 'SIMULATOR_RESERVE' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Account opening records and balances must be retained';
    END IF;
END//

CREATE TRIGGER protect_transfer_update BEFORE UPDATE ON transfers
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted transfers are immutable'//
CREATE TRIGGER protect_transfer_delete BEFORE DELETE ON transfers
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted transfers are immutable'//
CREATE TRIGGER protect_ledger_update BEFORE UPDATE ON ledger_entries
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ledger entries are immutable'//
CREATE TRIGGER protect_ledger_delete BEFORE DELETE ON ledger_entries
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ledger entries are immutable'//

CREATE TRIGGER protect_transfer_request_update BEFORE UPDATE ON transfer_requests
FOR EACH ROW
BEGIN
    IF NEW.user_id <> OLD.user_id OR CAST(NEW.idempotency_key AS BINARY) <> CAST(OLD.idempotency_key AS BINARY)
        OR NEW.fingerprint <> OLD.fingerprint OR NEW.created_at <> OLD.created_at
        OR (OLD.transfer_id IS NOT NULL AND NOT (NEW.transfer_id <=> OLD.transfer_id)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Payment request history is immutable';
    END IF;
END//
CREATE TRIGGER protect_transfer_request_delete BEFORE DELETE ON transfer_requests
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Payment request history is immutable'//
DELIMITER ;
