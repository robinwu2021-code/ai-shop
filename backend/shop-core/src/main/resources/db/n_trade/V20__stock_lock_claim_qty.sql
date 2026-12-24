-- 称重菜按重量限量，占用数量是小数，原有 qty 是整数（deploy/ume/food-tables/06，用户 2026-12-23 批准结构）。
-- 已手工执行过 06 的库，把这一版登记成已执行，否则会报列已存在。
ALTER TABLE `prd_stock_lock`
  ADD COLUMN `claim_qty` decimal(18,6) DEFAULT NULL
      COMMENT '限量占用的小数数量（称重菜）；空表示数量就是 qty' AFTER `qty`,
  ALGORITHM=INSTANT;
