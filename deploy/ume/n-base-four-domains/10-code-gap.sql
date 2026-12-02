-- n_base 补齐代码已在用、而 .61 上从未建过的列（2026-12-02 81 冒烟发现）
-- 来源：
--   1. mch_store_end_grant：db/n_platform/V3__mall_end_activation.sql 原样（设计上要在 n_platform V1、V2 之后执行，
--      .61 从没跑过；商城开通端会话 POST /biz/stores/{storeNo}/end-sessions 写 client_id → 503 Unknown column）
--   2. sys_approval.version：LightApprovalPortImpl 经 common 句柄（= n_base）INSERT / UPDATE version，n_base 的设计版没有这一列
-- 不在本文件：sys_audit_log 的旧列（staff_no …）与 pmt_* 等「主库（旧表）」——那是主数据源该连完整旧库的问题，
--   不往 n_base 里补（见 docs/handoff/n-base-window-2026-12-02/n_base上线交接.md）。
-- 何时跑：任何时候，在线可跑（表很小：mch_store_end_grant 28 行）。不可重复执行（ADD COLUMN）；看到 code gap patched 即完成。
-- 回退：
--   ALTER TABLE sys_approval DROP COLUMN version;
--   ALTER TABLE mch_store_end_grant DROP COLUMN client_id, DROP INDEX idx_operation,
--     DROP INDEX uk_0, ADD KEY uk_0 (tenant_no,grant_no), DROP INDEX uk_1, ADD KEY uk_1 (tenant_no,period_no,entitlement_code,schedule_revision,segment_seq);
USE `n_base`;

-- 预检：两个要改成唯一的索引上不能有重复，否则 ALTER 失败（2026-12-02 .61 查过为 0）
DROP TEMPORARY TABLE IF EXISTS nf_g1; CREATE TEMPORARY TABLE nf_g1 (ok TINYINT, CONSTRAINT nf_ok_end_grant_unique CHECK (ok = 1));
INSERT INTO nf_g1 SELECT (SELECT COUNT(*) FROM (SELECT 1 FROM mch_store_end_grant GROUP BY tenant_no, grant_no HAVING COUNT(*) > 1) a)
                       + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_store_end_grant
                            GROUP BY tenant_no, period_no, entitlement_code, schedule_revision, segment_seq HAVING COUNT(*) > 1) b) = 0;

ALTER TABLE mch_store_end_grant
    ADD COLUMN client_id VARCHAR(128) NULL COMMENT '开通时绑定的客户端',
    MODIFY operation_ref_no VARCHAR(64) COMMENT '商城订单或运营操作号',
    MODIFY end_code VARCHAR(64) COMMENT '业务端编码',
    MODIFY entitlement_code VARCHAR(64) COMMENT '权益编码',
    MODIFY created_by VARCHAR(64) COMMENT '创建人',
    MODIFY updated_by VARCHAR(64) COMMENT '更新人',
    ADD KEY idx_operation (tenant_no,operation_ref_no),
    DROP INDEX uk_0,
    ADD UNIQUE KEY uk_0 (tenant_no,grant_no),
    DROP INDEX uk_1,
    ADD UNIQUE KEY uk_1 (tenant_no,period_no,entitlement_code,schedule_revision,segment_seq);

ALTER TABLE sys_approval
    ADD COLUMN version bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1';

SELECT 'code gap patched' AS result;
