-- 小票原因码列宽（TDD-小票原因码列宽）：biz_print_fact.block_code 原来 32 位，代码最长写 40 位
-- （print.sourceRefundCompositionUnsupported），严格模式下插入报错，同事务的付款确认、售后退款一起回滚。加宽到 64，与旧迁移 V583、V589 一致。只改列宽，不改数据。
ALTER TABLE biz_print_fact
  MODIFY COLUMN `block_code` varchar(64) DEFAULT NULL COMMENT '不能渲染的原因码';
