-- Combined with the V1 ownership check, this rejects ownerless reserve rows before any other DDL.
ALTER TABLE accounts ADD CONSTRAINT chk_accounts_customer CHECK (kind = 'CUSTOMER');

ALTER TABLE accounts
    DROP FOREIGN KEY fk_accounts_user,
    DROP CHECK chk_accounts_owner,
    MODIFY user_id BIGINT NOT NULL,
    ADD COLUMN account_type VARCHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'SAVINGS',
    ADD CONSTRAINT chk_accounts_type CHECK (account_type = 'SAVINGS');

ALTER TABLE accounts ADD CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (id);

CREATE TABLE customer_profiles (
    user_id BIGINT NOT NULL PRIMARY KEY,
    first_name VARCHAR(100) NOT NULL,
    middle_name VARCHAR(100),
    last_name VARCHAR(100) NOT NULL,
    date_of_birth DATE NOT NULL,
    gender VARCHAR(6) NOT NULL,
    occupation VARCHAR(20) NOT NULL,
    address_line VARCHAR(255) NOT NULL,
    city VARCHAR(150) NOT NULL,
    state_code CHAR(2) NOT NULL,
    country_code CHAR(2) NOT NULL,
    postal_code CHAR(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_customer_profiles_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE user_consents (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    consent_type VARCHAR(20) NOT NULL,
    policy_version VARCHAR(32) NOT NULL,
    granted BOOLEAN NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_user_consents_user FOREIGN KEY (user_id) REFERENCES users (id),
    INDEX ix_user_consents_history (user_id, consent_type, recorded_at)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE account_credentials (
    account_id BIGINT NOT NULL PRIMARY KEY,
    mpin_hash VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_account_credentials_account FOREIGN KEY (account_id) REFERENCES accounts (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE onboarding_rate_limits (
    user_id BIGINT NOT NULL PRIMARY KEY,
    window_start BIGINT NOT NULL,
    attempts INT NOT NULL,
    CONSTRAINT fk_onboarding_rate_limits_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB;
