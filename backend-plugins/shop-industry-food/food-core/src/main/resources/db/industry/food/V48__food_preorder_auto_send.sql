-- 预约的客人到店开台后自动把预点的菜送厨房（docs/technical/TDD-餐饮预约单自动送厨.md）。
-- 行业库单独部署时，由 deploy/ume/food-tables/15 建带这三列的同一张表。
ALTER TABLE `fnb_reservation_preorder`
  ADD COLUMN `send_attempts` int NOT NULL DEFAULT 0 COMMENT '自动送厨试过几次',
  ADD COLUMN `send_next_at` datetime(3) DEFAULT NULL COMMENT '下次最早什么时候再试（UTC）；正在送的这一次也靠它占住，空 = 还没试过',
  ADD COLUMN `send_error` varchar(64) DEFAULT NULL COMMENT '上次没送成的原因：错误码名',
  ADD KEY `ix_reservation_preorder_send` (`status`,`send_next_at`);
