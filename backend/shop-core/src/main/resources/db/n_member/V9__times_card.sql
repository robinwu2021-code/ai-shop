-- 次卡指向卖它的规格（功能-20，TDD-次卡定义售卖扣次退次 §2.1）。售价就是规格的价格，不另存。
ALTER TABLE `ent_template`
  ADD COLUMN `sale_sku_no` varchar(32) DEFAULT NULL COMMENT '次卡：卖它的规格号，付清后按它发卡；其余类别为空' AFTER `activity_no`,
  ADD KEY `ix_template_sale_sku` (`tenant_no`, `sale_sku_no`);
