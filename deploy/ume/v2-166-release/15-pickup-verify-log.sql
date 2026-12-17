CREATE TABLE IF NOT EXISTS ful_verify_log
(
    id BIGINT NOT NULL AUTO_INCREMENT,
    sub_order_no VARCHAR(64) DEFAULT NULL,
    pickup_no VARCHAR(64) NOT NULL,
    verify_code VARCHAR(16) NOT NULL,
    verify_type VARCHAR(16) NOT NULL DEFAULT 'SCAN',
    operator_no VARCHAR(64) NOT NULL COMMENT '操作人 userNo —— 代核销必须能追到人',
    result VARCHAR(24) NOT NULL COMMENT 'SUCCESS 或失败原因',
    at BIGINT NOT NULL,
    tenant_no VARCHAR(32) NOT NULL DEFAULT 'MAIN',
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_pickup_at (pickup_no,at),
    KEY idx_sub_order (sub_order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='核销日志（append-only）';
