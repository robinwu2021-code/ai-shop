-- 订单改造 V2（TDD-订单改造V2V3-餐饮结帐与先付）：餐饮后付一桌结帐合成一张门店订单，订单行记来源批次。
-- 交易库由发布脚本 49 做。
ALTER TABLE ord_item
  ADD COLUMN source_batch_no varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源批次：行业结帐汇总行来自哪一次加菜（餐饮 fnb_order_batch.batch_no，订单改造 V2）；其余为空';
