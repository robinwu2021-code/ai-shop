-- 旧券表与过渡表退役（库-07，依据见 docs/technical/TDD-会员营销通用能力-旧包拆分.md §2.4）
--
-- 【人工执行，有删表，删了只能从备份恢复】不在任何自动跑的迁移目录里，也不要整份丢给 mysql 跑：
-- 第 1 段看完、第 2 段备份核完、得到确认，再把第 3 段的注释去掉，逐条执行。执行账号要有 DROP 权限（root）。
--
-- 范围 16 张，代码都不再读写；数据已定不迁：
--   旧券第一代  mkt_coupon、mkt_coupon_issue、mkt_user_coupon
--   旧券第二代  pmt_coupon、pmt_coupon_version、pmt_coupon_scope、pmt_coupon_issue、pmt_user_coupon
--   迁移过渡    pmt_migration_source、pmt_migration_decision、pmt_migration_return、pmt_pay_coupon_projection
--   已并走      pmt_apply（→ ent_usage、pmt_reservation）、pmt_enrollment_goods（→ pmt_activity_scope）、
--               pmt_recharge_tier、pmt_preset_template（目录在代码里）
--
-- 只针对现用的库：主库 n_base、会员营销库 n_member。旧正式主库 ai_shop_ume 只当只读来源，不在这里删。
-- 别的环境主库叫别的名字时，把 n_base 换掉。
--
-- 先决（缺一条就停）：
--   1. 连这两个库的所有实例都已换上含本提交的包。旧包还会查 pmt_coupon、pmt_apply 等，删了就报表不存在；
--      且本提交之前的包，启动时的柜台活动围栏核对点名 pmt_enrollment_goods，删了那项能力会判为不可用。
--   2. deploy/ume/v2-166-release/65-member-usage-ledger.sql 已执行：它的第 3 步要改 pmt_preset_template。
--   3. 主库若还由 db/migration 序列管理，先跑到最新再删：历史迁移里有改这些表的语句，删早了后面的会失败。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 表在哪个库、大概多少行（table_rows 是估算，准数看 1.2）
SELECT table_schema, table_name, table_rows FROM information_schema.tables
WHERE table_schema IN ('n_base', 'n_member') AND table_name IN
      ('mkt_coupon', 'mkt_coupon_issue', 'mkt_user_coupon', 'pmt_coupon', 'pmt_coupon_version', 'pmt_coupon_scope',
       'pmt_coupon_issue', 'pmt_user_coupon', 'pmt_migration_source', 'pmt_migration_decision', 'pmt_migration_return',
       'pmt_pay_coupon_projection', 'pmt_apply', 'pmt_enrollment_goods', 'pmt_recharge_tier', 'pmt_preset_template')
ORDER BY table_schema, table_name;

-- 1.2 准确行数。.61 在 2026-12-01 的清单里只有 mkt_coupon（0 行，当时在 n_platform，后并进 n_base）与
--     n_member.pmt_preset_template（1 行）。和这个对不上，或哪张表行数不为 0 又说不清来历，就停下来问。
SET SESSION group_concat_max_len = 100000;
SELECT COALESCE(GROUP_CONCAT(CONCAT('SELECT ''', table_schema, '.', table_name, ''' AS tbl, COUNT(*) AS row_count FROM `',
        table_schema, '`.`', table_name, '`') ORDER BY table_schema, table_name SEPARATOR ' UNION ALL '),
    'SELECT ''一张都没有'' AS tbl, 0 AS row_count') INTO @count_sql
FROM information_schema.tables
WHERE table_schema IN ('n_base', 'n_member') AND table_name IN
      ('mkt_coupon', 'mkt_coupon_issue', 'mkt_user_coupon', 'pmt_coupon', 'pmt_coupon_version', 'pmt_coupon_scope',
       'pmt_coupon_issue', 'pmt_user_coupon', 'pmt_migration_source', 'pmt_migration_decision', 'pmt_migration_return',
       'pmt_pay_coupon_projection', 'pmt_apply', 'pmt_enrollment_goods', 'pmt_recharge_tier', 'pmt_preset_template');
PREPARE count_rows FROM @count_sql;
EXECUTE count_rows;
DEALLOCATE PREPARE count_rows;

-- 1.3 别的对象还在引用它们吗：外键、视图、别的表上的触发器、存储过程。四条都应当没有结果
SELECT table_schema, table_name, constraint_name, referenced_table_name FROM information_schema.key_column_usage
WHERE referenced_table_schema IN ('n_base', 'n_member') AND referenced_table_name REGEXP
      '^(mkt_coupon|mkt_coupon_issue|mkt_user_coupon|pmt_coupon.*|pmt_user_coupon|pmt_migration_.*|pmt_pay_coupon_projection|pmt_apply|pmt_enrollment_goods|pmt_recharge_tier|pmt_preset_template)$';
SELECT table_schema, table_name FROM information_schema.views
WHERE table_schema IN ('n_base', 'n_member') AND view_definition REGEXP
      'mkt_coupon|mkt_user_coupon|pmt_coupon|pmt_user_coupon|pmt_migration_|pmt_pay_coupon_projection|pmt_apply|pmt_enrollment_goods|pmt_recharge_tier|pmt_preset_template';
SELECT trigger_schema, trigger_name, event_object_table FROM information_schema.triggers
WHERE trigger_schema IN ('n_base', 'n_member')
  AND event_object_table NOT REGEXP
      '^(mkt_coupon|mkt_coupon_issue|mkt_user_coupon|pmt_coupon.*|pmt_user_coupon|pmt_migration_.*|pmt_pay_coupon_projection|pmt_apply|pmt_enrollment_goods|pmt_recharge_tier|pmt_preset_template)$'
  AND action_statement REGEXP
      'mkt_coupon|mkt_user_coupon|pmt_coupon|pmt_user_coupon|pmt_migration_|pmt_pay_coupon_projection|pmt_apply|pmt_enrollment_goods|pmt_recharge_tier|pmt_preset_template';
SELECT routine_schema, routine_name FROM information_schema.routines
WHERE routine_schema IN ('n_base', 'n_member') AND routine_definition REGEXP
      'mkt_coupon|mkt_user_coupon|pmt_coupon|pmt_user_coupon|pmt_migration_|pmt_pay_coupon_projection|pmt_apply|pmt_enrollment_goods|pmt_recharge_tier|pmt_preset_template';

-- ---------------------------------------------------------------- 2 备份（在 shell 里跑，不是 SQL）
-- 只列 1.1 查到的表；0 行的也要备份，留住结构。
--   mysqldump --single-transaction --triggers --skip-extended-insert n_base   <n_base 里查到的表>   > n_base-legacy-coupon-<时间>.sql
--   mysqldump --single-transaction --triggers --skip-extended-insert n_member <n_member 里查到的表> > n_member-legacy-coupon-<时间>.sql
-- 核对：CREATE TABLE 条数 = 表数，INSERT INTO 条数 = 1.2 的行数合计。对不上不许往下走。
--   grep -c '^CREATE TABLE' <文件>； grep -c '^INSERT INTO' <文件>； shasum -a 256 <文件>

-- ---------------------------------------------------------------- 3 删表（默认注释掉；备份核过、得到确认再放开）
-- 表自带的触发器（V603 建在 pmt_enrollment_goods 上的三个）随表一起删。
-- DROP TABLE IF EXISTS n_base.mkt_user_coupon, n_base.mkt_coupon_issue, n_base.mkt_coupon;
-- DROP TABLE IF EXISTS n_base.pmt_user_coupon, n_base.pmt_coupon_issue, n_base.pmt_coupon_scope, n_base.pmt_coupon_version, n_base.pmt_coupon;
-- DROP TABLE IF EXISTS n_base.pmt_migration_return, n_base.pmt_migration_decision, n_base.pmt_migration_source, n_base.pmt_pay_coupon_projection;
-- DROP TABLE IF EXISTS n_base.pmt_apply, n_base.pmt_enrollment_goods, n_base.pmt_recharge_tier, n_base.pmt_preset_template;
-- DROP TABLE IF EXISTS n_member.pmt_user_coupon, n_member.pmt_coupon_issue, n_member.pmt_coupon_scope, n_member.pmt_coupon_version, n_member.pmt_coupon;
-- DROP TABLE IF EXISTS n_member.mkt_user_coupon, n_member.mkt_coupon_issue, n_member.mkt_coupon;
-- DROP TABLE IF EXISTS n_member.pmt_migration_return, n_member.pmt_migration_decision, n_member.pmt_migration_source, n_member.pmt_pay_coupon_projection;
-- DROP TABLE IF EXISTS n_member.pmt_apply, n_member.pmt_enrollment_goods, n_member.pmt_recharge_tier, n_member.pmt_preset_template;

-- ---------------------------------------------------------------- 4 删后核对
-- 重跑 1.1，应当没有结果。再看应用日志一小时，不应出现这些表的 doesn't exist。
-- 回退：用第 2 段的备份文件导回对应的库。
