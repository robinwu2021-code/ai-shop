-- 目标库 n_industry：删掉没有代码读写的 fnb_banquet_plan（0 行）。
-- 先决条件见 README §4：启动校验仍要求这张表，代码没改之前删了会起不来。还没有执行过。
SET NAMES utf8mb4;

DROP TABLE `fnb_banquet_plan`;
