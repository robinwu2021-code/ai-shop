-- 会员营销库收敛 contract（待发布，不可逆）。
-- 前置：V729、V730 已在目标库执行；承载新逻辑的代码已部署到所有实例；
--       15-member-contract-precheck.sql 的每条结果都为 0；已备份下面三样旧结构。
-- 此文件不在 Flyway 目录里，不会随发布自动执行；确定发布批次后再决定是否改成 Flyway 迁移，
-- 同时删除测试建表脚本（schema-test.sql、schema-mysql-test.sql）中对应的旧表与旧列。

DROP TABLE mbr_reach_recipient;

ALTER TABLE mbr_reach_task
    DROP COLUMN opened_count,
    DROP COLUMN ordered_count,
    DROP COLUMN ordered_amount_minor;

DROP TABLE ent_use_allocation;
