-- 14：n_trade_full 补齐审计列（用户 2026-12-01「改 DDL 补齐」）。
-- 原因：重写方案下交易库实体统一继承 BaseEntity（id、tenant_no、审计四列、version、deleted）；设计 DDL 有 4 张表缺列，
--       MyBatis-Plus 按基类字段拼列会报「列不存在」。设计 DDL（scripts/gen-retail-ddl.py 的 ensure_audit、05-n_trade.sql）已同步。
-- 影响：只加列、都带默认值，现有读写不受影响；表都是小表，ADD COLUMN 为即时变更。
-- 不可重复执行（列已存在会报错）。已于 2026-12-01 06:18:46Z 在 .61 执行（见 README 执行记录）。
-- 回退：
--   ALTER TABLE n_trade_full.prd_sku_barcode DROP COLUMN `version`;
--   ALTER TABLE n_trade_full.ord_split_share DROP COLUMN `deleted`;
--   ALTER TABLE n_trade_full.ord_visit_attendee DROP COLUMN `deleted`;
--   ALTER TABLE n_trade_full.ord_refund_obligation DROP COLUMN `version`, DROP COLUMN `deleted`, DROP COLUMN `tenant_no`;

ALTER TABLE n_trade_full.prd_sku_barcode
  ADD COLUMN `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1' AFTER `deleted`;

ALTER TABLE n_trade_full.ord_split_share
  ADD COLUMN `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除' AFTER `paid_at`;

ALTER TABLE n_trade_full.ord_visit_attendee
  ADD COLUMN `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除' AFTER `left_at`;

ALTER TABLE n_trade_full.ord_refund_obligation
  ADD COLUMN `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号' AFTER `id`,
  ADD COLUMN `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除' AFTER `finished_at`,
  ADD COLUMN `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1' AFTER `deleted`;

-- 执行前后核对（执行前应为 0 行；执行后应为 6 行）：
-- SELECT table_name, column_name FROM information_schema.columns
--  WHERE table_schema = 'n_trade_full'
--    AND (table_name, column_name) IN (('prd_sku_barcode','version'), ('ord_split_share','deleted'), ('ord_visit_attendee','deleted'),
--         ('ord_refund_obligation','tenant_no'), ('ord_refund_obligation','deleted'), ('ord_refund_obligation','version'));
