-- 美业接零售试算与记履约（TDD-美业接零售试算与记履约 §3）。
-- 走试算的送审行记下试算单与支付组号（重放建单、记履约要用），以及已向零售记到的履约份数。
-- 没启用试算的门店、预约线上付的行，这七列都为空。

ALTER TABLE `bty_service_submission`
  ADD COLUMN `quote_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单号；重放建单必须带原试算单',
  ADD COLUMN `quote_digest` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单的确认摘要',
  ADD COLUMN `quote_expires_at` datetime(3) DEFAULT NULL COMMENT '试算单到期时刻（UTC）；过期后零售不会再按它建单',
  ADD COLUMN `pay_group_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售支付组号；有值表示按试算建的单，完工要记履约',
  ADD COLUMN `fulfilled_qty` decimal(20,6) DEFAULT NULL COMMENT '已向零售记到的累计完成份数；小于已完工份数就要补记',
  ADD COLUMN `fulfilled_version` bigint DEFAULT NULL COMMENT '最近一次报履约后的零售子单版本；零售现在的版本与它不同（部分退款等）就要重报，让零售再判能否完成',
  ADD COLUMN `fulfilled_at` datetime(3) DEFAULT NULL COMMENT '零售订单已完成或已终结的时刻（UTC）；有值就不再记',
  ADD KEY `idx_bty_service_submission_fulfillment` (`tenant_no`,`trade_state`,`fulfilled_at`,`trade_observed_at`);
