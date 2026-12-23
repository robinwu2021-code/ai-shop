-- 不建零售单的后付堂食批次由餐饮自己占库存、出库、放回，进度记在批次上
ALTER TABLE `fnb_order_batch`
  ADD COLUMN `stock_status` varchar(16) DEFAULT NULL COMMENT '餐饮自己占库存走到哪一步：HOLDING 正在占、HELD 已占、ACCEPTED 已受理不会到期、WITHDRAWING 正在放回、WITHDRAWN 已全部放回；由零售占库存的批次为空' AFTER `next_recovery_at`,
  ADD COLUMN `stock_change_no` bigint NOT NULL DEFAULT '0' COMMENT '出库、放回的变动次数，每次上菜或退菜加 1；补做完成时与读到的一致才算做完' AFTER `stock_status`,
  ADD COLUMN `stock_next_at` datetime(3) DEFAULT NULL COMMENT '下次补做库存的时间；没有要补的为空' AFTER `stock_change_no`,
  ADD KEY `ix_order_batch_stock` (`stock_next_at`, `id`),
  ADD CONSTRAINT `ck_fnb_order_batch_stock` CHECK (`stock_status` IS NULL OR `stock_status` IN ('HOLDING','HELD','ACCEPTED','WITHDRAWING','WITHDRAWN'));
