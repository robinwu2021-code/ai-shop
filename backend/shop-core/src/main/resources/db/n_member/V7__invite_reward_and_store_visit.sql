-- 邀请奖改为好友首单付清满期限再发（代码-12，TDD-会员营销通用能力-归因邀请与迁表 §2.2）。
-- reward_on 默认 REGISTER：已有的行，以及换包期间旧程序写进来的行，奖励都在登记时发过，新任务不会再碰它们。
ALTER TABLE `pmt_invite`
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '状态：INVITED 已邀请 / QUALIFIED 首单已付清待发奖 / REWARDED 已发奖励 / INVALID 无效',
  ADD COLUMN `reward_on` varchar(10) NOT NULL DEFAULT 'REGISTER' COMMENT '发奖时机：REGISTER 好友登记时已发（旧数据，不再补发）/ FIRST_PAID 好友首单付清满期限后发',
  ADD COLUMN `first_paid_order_no` varchar(64) DEFAULT NULL COMMENT '好友付清时间最早的门店订单号',
  ADD COLUMN `first_paid_at` datetime(3) DEFAULT NULL COMMENT '那张单的付清时间（UTC），发奖期限从这里算',
  ADD COLUMN `reward_retry_at` datetime(3) DEFAULT NULL COMMENT '发奖失败后下一次重试的时间（UTC），没失败过为空',
  ADD KEY `idx_pmt_invite_reward_due` (`reward_on`, `status`, `first_paid_at`);

-- 到店访问（库-10，同上 §2.3）：表留在会员营销库；时间列 visited_at 存 UTC，取代旧表的毫秒列 at。
CREATE TABLE `mkt_store_visit` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `visit_no` varchar(64) NOT NULL COMMENT '到店访问编号',
  `entity_no` varchar(64) NOT NULL COMMENT '商家主体号',
  `store_code` varchar(64) DEFAULT NULL COMMENT '扫的是哪个店铺码',
  `store_no` varchar(64) DEFAULT NULL COMMENT '门店号；一主体一码年代的历史行为空',
  `user_no` varchar(64) DEFAULT NULL COMMENT '登录用户；空 = 匿名访客，漏斗第一层靠它区分',
  `device_id` varchar(64) DEFAULT NULL COMMENT '端上生成并保存的设备号，匿名访客按它去重',
  `ip` varchar(64) DEFAULT NULL COMMENT '来源地址',
  `ua_hash` varchar(64) DEFAULT NULL COMMENT '浏览器标识的摘要，不存原文',
  `visited_at` datetime(3) NOT NULL COMMENT '扫码时间（UTC）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_visit_no` (`visit_no`),
  KEY `idx_store_visit_entity_at` (`entity_no`, `visited_at`),
  KEY `idx_store_visit_store_at` (`store_no`, `visited_at`),
  KEY `idx_store_visit_device_at` (`device_id`, `visited_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='到店访问：扫店铺码落地即记一行，匿名也记，只追加';
