-- 会员营销指令防重表退役（库-15）：pmt_command_dedup
--
-- 【人工执行，有删表，删了只能从备份恢复】不在任何自动跑的迁移目录里，也不要整份丢给 mysql 跑：
-- 第 1 段看完、第 2 段备份核完、得到确认，再把第 3 段的注释去掉执行。执行账号要有 DROP 权限（root）。
--
-- 为什么能删：活动建草稿、发布、改状态、运营停用的防重回执，代码-10（提交 9a6368b94d）起写平台统一防重
-- sys_idempotent（RequestIdempotencyPort），代码里已没有这张表的读写。旧回执不搬：它只用来挡同一次请求的重试。
-- 在会员营销库里执行（先 USE n_member）。旧正式主库 ai_shop_ume 里的同名表只当只读来源，不在这里删。
--
-- 先决（缺一条就停）：
--   1. 连这个库的所有实例都已换上含代码-10 的包，并观察满一个发版周期：旧包发布活动时会写这张表，删了就发布失败。
--   2. 确认不再退回代码-10 之前的包。
--   3. 发布脚本 65-member-usage-ledger.sql 会改这张表的默认值：还没跑过它的环境，先跑它再删表。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.0 当前库，应当是 n_member
SELECT DATABASE() AS current_db;

-- 1.1 表在不在。不在就不用往下做
SELECT table_name, table_rows FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name = 'pmt_command_dedup';

-- 1.2 准确行数和最后写入时间。最后写入晚于换包时间，说明还有旧包在写，停下来
SELECT COUNT(*) AS total_rows, SUM(result_status = 'PENDING') AS pending_rows, MAX(updated_at) AS last_write
FROM pmt_command_dedup;

-- 1.3 别的对象还在引用它吗：外键、视图、触发器、存储过程。应当没有结果
SELECT 'FK' AS kind, table_name AS name FROM information_schema.key_column_usage
WHERE referenced_table_schema = DATABASE() AND referenced_table_name = 'pmt_command_dedup'
UNION ALL
SELECT 'VIEW', table_name FROM information_schema.views
WHERE table_schema = DATABASE() AND view_definition LIKE '%pmt_command_dedup%'
UNION ALL
SELECT 'TRIGGER', trigger_name FROM information_schema.triggers
WHERE trigger_schema = DATABASE() AND action_statement LIKE '%pmt_command_dedup%'
UNION ALL
SELECT 'ROUTINE', routine_name FROM information_schema.routines
WHERE routine_schema = DATABASE() AND routine_definition LIKE '%pmt_command_dedup%';

-- ---------------------------------------------------------------- 2 备份（在 shell 里跑，不是 SQL）
-- 0 行也要备份，留住结构。
--   mysqldump --single-transaction --triggers --skip-extended-insert n_member pmt_command_dedup > n_member-command-dedup-<时间>.sql
-- 核对：CREATE TABLE 条数 = 1，INSERT INTO 条数 = 1.2 的 total_rows。对不上不许往下走。
--   grep -c '^CREATE TABLE' <文件>； grep -c '^INSERT INTO' <文件>； shasum -a 256 <文件>

-- ---------------------------------------------------------------- 3 删表（默认注释掉；备份核过、得到确认再放开）
-- DROP TABLE pmt_command_dedup;

-- ---------------------------------------------------------------- 4 删后核对与收尾
-- 重跑 1.1，应当没有结果。再看应用日志一小时，不应出现这张表的 doesn't exist。
-- 同一次提交里补：n_member 加一份删表迁移（V1 冻结，新建的库仍会建出它），设计 ddl/07、ddl-target/07 去掉它。
-- 回退：用第 2 段的备份文件导回。
