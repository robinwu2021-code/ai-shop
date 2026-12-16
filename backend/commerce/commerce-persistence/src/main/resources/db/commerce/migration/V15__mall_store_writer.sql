CREATE TABLE IF NOT EXISTS mall_store_writer (
    tenant_no VARCHAR(32) NOT NULL,
    store_no VARCHAR(64) NOT NULL,
    provider ENUM('EMBEDDED','PLATSTORE') NOT NULL,
    epoch BIGINT NOT NULL,
    state ENUM('ACTIVE','PAUSED') NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (tenant_no,store_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- An unacknowledged command survives process loss and holds the store in drain until reconciled.
CREATE TABLE IF NOT EXISTS mall_store_writer_ticket (
    ticket_no CHAR(36) NOT NULL,
    executor_instance VARCHAR(255) NOT NULL,
    tenant_no VARCHAR(32) NOT NULL,
    store_no VARCHAR(64) NOT NULL,
    epoch BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (ticket_no),
    KEY ix_drain (tenant_no,store_no,epoch)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS mall_store_writer_change (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_no VARCHAR(32) NOT NULL,
    store_no VARCHAR(64) NOT NULL,
    provider ENUM('EMBEDDED','PLATSTORE') NOT NULL,
    epoch BIGINT NOT NULL,
    state ENUM('ACTIVE','PAUSED') NOT NULL,
    operator_no VARCHAR(64) NOT NULL,
    reconciled_ticket CHAR(36),
    reconciliation_ref VARCHAR(128),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY ix_store (tenant_no,store_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

INSERT IGNORE INTO mall_store_writer(tenant_no,store_no,provider,epoch,state,updated_by)
SELECT DISTINCT tenant_no,store_no,'EMBEDDED',1,'ACTIVE','migration' FROM mall_order;

-- The original schema stored unplaced quotes in a separate table.
INSERT IGNORE INTO mall_store_writer(tenant_no,store_no,provider,epoch,state,updated_by)
SELECT DISTINCT q.tenant_no,q.store_no,'EMBEDDED',1,'ACTIVE','migration' FROM mall_quote q
LEFT JOIN mall_store_writer w ON w.tenant_no=q.tenant_no AND w.store_no=q.store_no
WHERE w.tenant_no IS NULL;
