-- 结构已批准（用户 2026-12-23），执行另批，不得自行执行。审查单：06-审查单.md
-- 目标库 n_trade_full；只加一个可空列，不改已有数据。先执行本脚本，再上带这一列的实体。
-- 不能重复执行：第二次报 1060（列已存在），不改任何东西。等锁超过 5 秒报 1205 退出，同样什么都没改。
SET NAMES utf8mb4;
SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;
ALTER TABLE `prd_stock_lock`
    ADD COLUMN `claim_qty` decimal(18,6) DEFAULT NULL
        COMMENT '限量占用的小数数量（称重菜）；空表示数量就是 qty' AFTER `qty`,
    ALGORITHM=INSTANT;
