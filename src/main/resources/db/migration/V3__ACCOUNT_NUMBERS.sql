ALTER TABLE accounts
    ADD COLUMN account_number VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NULL;

-- Encode a unique row rank in 12 hexadecimal positions, replacing digits with allowed letters.
-- Keep the UUID until the format, uniqueness and completeness checks have succeeded.
UPDATE accounts a
JOIN (SELECT id, HEX(ROW_NUMBER() OVER (ORDER BY id)) AS code FROM accounts) legacy ON legacy.id = a.id
SET a.account_number = CASE WHEN CHAR_LENGTH(legacy.code) <= 12 THEN
    REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
    LPAD(legacy.code, 12, '0'),
    '0', 'G'), '1', 'H'), '2', 'J'), '3', 'K'), '4', 'M'),
    '5', 'N'), '6', 'P'), '7', 'Q'), '8', 'R'), '9', 'S')
END;

ALTER TABLE accounts
    MODIFY COLUMN account_number VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    ADD CONSTRAINT uq_accounts_account_number UNIQUE (account_number),
    ADD CONSTRAINT chk_accounts_account_number CHECK (
        CHAR_LENGTH(account_number) = 12 AND account_number REGEXP '^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{12}$'
    );

-- Keep issued numbers reserved even if an account row is deleted.
CREATE TABLE issued_account_numbers (
    account_number VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT uq_issued_account_number UNIQUE (account_number)
) ENGINE=InnoDB;

INSERT INTO issued_account_numbers (account_number) SELECT account_number FROM accounts;

CREATE TRIGGER reserve_account_number AFTER INSERT ON accounts
FOR EACH ROW INSERT INTO issued_account_numbers (account_number) VALUES (NEW.account_number);

DELIMITER //
CREATE TRIGGER protect_account_number BEFORE UPDATE ON accounts
FOR EACH ROW
BEGIN
    IF NOT (CAST(NEW.account_number AS BINARY) <=> CAST(OLD.account_number AS BINARY)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Account numbers are immutable';
    END IF;
END//
DELIMITER ;

ALTER TABLE accounts DROP INDEX uq_accounts_public_id, DROP COLUMN public_id;
