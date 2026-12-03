CREATE TABLE users (
    id             UUID PRIMARY KEY,
    email          VARCHAR(254) NOT NULL,
    full_name      VARCHAR(100) NOT NULL,
    password_hash  VARCHAR(100) NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email)
);

ALTER TABLE accounts
    ADD COLUMN owner_id UUID NOT NULL REFERENCES users(id);
CREATE INDEX idx_accounts_owner ON accounts(owner_id);

ALTER TABLE transfers
    ADD COLUMN initiated_by UUID NOT NULL REFERENCES users(id);
ALTER TABLE transfers DROP CONSTRAINT uq_transfers_idempotency_key;
ALTER TABLE transfers
    ADD CONSTRAINT uq_transfers_user_idempotency_key UNIQUE (initiated_by, idempotency_key);