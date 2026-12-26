-- 店长授权单绑单号与减额（TDD-餐饮开业后五项规则 §6）。库：n_base，MySQL 9，手工执行；
-- 执行稿是 deploy/ume/n-base-four-domains/31-manager-grant-amount.sql，改动相同，可以重复跑。
-- 先执行这份再换包：新包签发授权单会写这一列，没有它，退款、赠菜的授权也一起失败。旧包不认得它，先加没有影响。
ALTER TABLE `mch_manager_grant`
  ADD COLUMN `amount_minor` bigint DEFAULT NULL COMMENT '批准的减额上限，最小货币单位；空=没绑单号与减额' AFTER `order_no`,
  MODIFY COLUMN `order_no` varchar(64) DEFAULT NULL COMMENT '绑定的单号（餐饮打折：帐单、批次或购物车号）；离线补报为关联单号',
  ALGORITHM=INSTANT;
