-- An empty schedule has no grant segments on which to retain its revision.
-- Safe to re-run; same engine and collation as mch_store_end_grant.
CREATE TABLE IF NOT EXISTS mch_store_end_grant_revision (
    tenant_no VARCHAR(32) NOT NULL COMMENT '租户',
    store_no VARCHAR(32) NOT NULL COMMENT '门店',
    entitlement_code VARCHAR(64) NOT NULL COMMENT '权益编码',
    revision BIGINT NOT NULL COMMENT '已应用到的排期版本',
    task_no VARCHAR(64) NOT NULL COMMENT '应用该版本的任务号',
    PRIMARY KEY (tenant_no, store_no, entitlement_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店每项权益已应用的排期版本：空排期没有开通段可记版本，靠这一行挡住迟到的旧任务';
