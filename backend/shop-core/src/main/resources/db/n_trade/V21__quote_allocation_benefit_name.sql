-- 优惠名称（TDD-试算与报价统一 §6.11）：下单时活动、券、等级叫什么，记在分摊上。只加一列，不回填旧单。
ALTER TABLE `ord_price_quote_allocation`
  ADD COLUMN `benefit_name` varchar(128) DEFAULT NULL
      COMMENT '下单时的优惠名称快照：活动名、券名、等级名，活动改名不跟着变；人工优惠为空，原因在 reason' AFTER `bearer_entity_no`,
  ALGORITHM=INSTANT;
