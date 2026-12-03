-- 拼团表改名并换库（TDD-会员营销库收敛 P6-C1）：mkt_group_buy → pmt_group，mkt_group_member → pmt_group_member。
-- 代码把拼团 Mapper 路由到会员营销库（n_member）后，读写的是 n_member 里的 pmt_group / pmt_group_member。
-- 本文件待用户审批后在 n_member 执行；Flyway 只跑主库，不会自动执行。**只做核对与数据补拷，不删旧表**（旧表 drop 在 contract 脚本里，另行审批）。

-- 0. 只读核对：n_member 的新表在不在、有多少行、有哪些唯一键
SELECT TABLE_NAME FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('pmt_group', 'pmt_group_member');
SELECT COUNT(*) AS group_rows FROM pmt_group;
SELECT COUNT(*) AS member_rows FROM pmt_group_member;
SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('pmt_group', 'pmt_group_member')
 GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE;

-- 1. 在旧库（主库，mkt_group_buy 所在处）只读核对：行数，以及 (group_no, user_no) 是否有重复
--    以下两句**在旧库执行**，不是 n_member。重复数必须为 0，否则 pmt_group_member 的 uk_group_user 会建不上、数据拷不进。
-- SELECT COUNT(*) AS old_group_rows FROM mkt_group_buy;
-- SELECT COUNT(*) AS old_member_rows FROM mkt_group_member;
-- SELECT COUNT(*) AS dup_group_user FROM (SELECT group_no, user_no FROM mkt_group_member GROUP BY group_no, user_no HAVING COUNT(*) > 1) t;
-- SELECT COUNT(*) AS dup_sub_order FROM (SELECT sub_order_no FROM mkt_group_member WHERE sub_order_no IS NOT NULL GROUP BY sub_order_no HAVING COUNT(*) > 1) t;

-- 2. 旧库有数据时才需要补拷（跨库用 dump 导出再导入；两库不在同一实例时不能直接 INSERT … SELECT）。
--    列一一对应，字段清单见 docs/technical/design/数据库设计/字段/07-会员营销库.md 的 pmt_group / pmt_group_member。
--    旧库行数为 0 则无需任何数据动作。

-- 3. 执行后核对（n_member）：行数应等于旧库行数
-- SELECT COUNT(*) FROM pmt_group; SELECT COUNT(*) FROM pmt_group_member;
