CREATE TABLE accounts (
    id          UUID PRIMARY KEY,
    owner_name  VARCHAR(100)  NOT NULL,
    currency    VARCHAR(3)    NOT NULL,
    balance     NUMERIC(19,2) NOT NULL DEFAULT 0,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT chk_accounts_balance_non_negative CHECK (balance >= 0)
);