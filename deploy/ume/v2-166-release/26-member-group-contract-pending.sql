-- 26（待发布，不可逆）：拼团旧表 mkt_group_buy、mkt_group_member 退役（执行方案 E1，TDD-会员营销库收敛 P6-C1）。
-- 前置，缺一不执行：
--   1. 拼团新表 n_member.pmt_group、pmt_group_member 已在 166 稳定运行一个发布周期（拼团读写只走新表，代码里已无旧表引用）；
--   2. 旧库（主库，旧表所在处）与 n_member 的行数一致，且没有只存在于旧表的团（下面第 0 步三条核对全部为 0）；
--      注意：18-member-group-expand.sql 目前只有核对语句，**没有 INSERT ... SELECT 补拷语句**。若旧表有数据而新表没有，
--      要先另写补拷脚本并经用户批准，不能直接执行本文件；
--   3. 已备份两张旧表（mysqldump 结构 + 数据）；
--   4. 用户批准。
-- 本文件不在 Flyway 目录里，不会随发布自动执行。执行后同批要做的代码侧清理（本文件不做）：
--   - 新增一个 Flyway 迁移 drop 两张旧表（测试库的旧表来自 Flyway 基线 V1、V335、V336、V365，不 drop 则 MediaRefCoverageTest 的豁免删不掉）；
--   - 删 backend/shop-app/src/test/java/ai/neargo/shop/arch/MediaRefCoverageTest.java 里 `mkt_group_buy.cover` 一行；
--   - 删 known-unregistered-value-domains.txt 里 `mkt_group_buy.status` 一行。
-- 回退：只能从备份恢复。

-- 0. 核对（主库，全部必须为 0；任何一条非 0 则停止）
-- 旧表有而新表没有的团
SELECT COUNT(*) AS old_only_groups FROM mkt_group_buy g
 WHERE NOT EXISTS (SELECT 1 FROM n_member.pmt_group p WHERE p.group_no = g.group_no COLLATE utf8mb4_0900_ai_ci);
-- 旧表有而新表没有的成团成员
SELECT COUNT(*) AS old_only_members FROM mkt_group_member m
 WHERE NOT EXISTS (SELECT 1 FROM n_member.pmt_group_member p
                    WHERE p.group_no = m.group_no COLLATE utf8mb4_0900_ai_ci AND p.user_no = m.user_no COLLATE utf8mb4_0900_ai_ci);
-- 旧表仍在写入（最近一小时有更新），说明还有进程在用旧表
SELECT COUNT(*) AS recently_written FROM mkt_group_buy WHERE updated_at > NOW() - INTERVAL 1 HOUR;

-- 1. 执行（0 全部为 0、已备份、已批准之后；先 RENAME 留一个周期再 DROP 更稳妥）
-- RENAME TABLE mkt_group_buy TO zz_retired_mkt_group_buy, mkt_group_member TO zz_retired_mkt_group_member;
-- DROP TABLE zz_retired_mkt_group_buy, zz_retired_mkt_group_member;
