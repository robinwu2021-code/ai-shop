-- An empty schedule has no grant segments on which to retain its revision.
CREATE TABLE mch_store_end_grant_revision (
    tenant_no VARCHAR(32) NOT NULL,
    store_no VARCHAR(32) NOT NULL,
    entitlement_code VARCHAR(64) NOT NULL,
    revision BIGINT NOT NULL,
    task_no VARCHAR(64) NOT NULL,
    PRIMARY KEY (tenant_no, store_no, entitlement_code)
);
