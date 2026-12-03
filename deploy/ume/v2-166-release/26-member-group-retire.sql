-- 26：拼团旧表 mkt_group_buy、mkt_group_member 退役（执行方案 E1，与 Flyway V733 同内容）。
-- 为什么要单独一份：81、166 都是 spring.flyway.enabled=false，V733 不会随应用启动执行，旧表要按本文件手工删。
-- 库：主库（旧表所在处），不是 n_member。待用户审批后执行；可重复执行。
-- 用户 12-03 确认：系统未上线、联调重构阶段，旧表联调数据不迁移。拼团读写已只走 n_member.pmt_group、pmt_group_member。
-- 回退：只能从备份恢复；执行前先 mysqldump 两张表（结构 + 数据）。

-- 0. 先确认当前库就是旧表所在的主库：返回 0 行说明此库没有这两张表，本脚本不适用，停止（81 的 n_base 即如此）
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN ('mkt_group_buy', 'mkt_group_member');
-- 0b. 表在时记录行数（只看，不拦；非 0 也照删，数据不迁移）
SELECT 'mkt_group_buy' AS t, COUNT(*) AS n FROM mkt_group_buy
UNION ALL SELECT 'mkt_group_member', COUNT(*) FROM mkt_group_member;

-- 1. 删表
DROP TABLE IF EXISTS mkt_group_member;
DROP TABLE IF EXISTS mkt_group_buy;

-- 2. 执行后核对：应返回 0 行
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN ('mkt_group_buy', 'mkt_group_member');
