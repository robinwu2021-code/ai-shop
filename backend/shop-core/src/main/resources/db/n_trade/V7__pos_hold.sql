-- 云端挂单表进模块迁移（TDD-云端挂单表进模块迁移，零售任务 T1.4）。列、键与 deploy/ume/v2-166-release/14-pos-hold.sql 逐项相同，只多了注释。
-- 手工执行过那份脚本的库里表已经在：IF NOT EXISTS 让本迁移在那里什么都不做，表和数据原样保留（注释也不会补上）。
CREATE TABLE IF NOT EXISTS ord_pos_hold (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '租户编号',
  `entity_no` varchar(32) NOT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) NOT NULL COMMENT '门店编号',
  `hold_no` varchar(40) NOT NULL COMMENT '挂单号（H 开头）：由挂单人编号和请求的 Idempotency-Key 算出，同一请求重发得到同一张单',
  `request_hash` char(64) NOT NULL COMMENT '挂单请求（币别与商品行）的 SHA-256 摘要，判定同 key 不同请求',
  `currency` char(3) NOT NULL COMMENT '币别',
  `amount_minor` bigint NOT NULL COMMENT '挂单金额（最小货币单位），按挂单时服务端的价格算出',
  `items` json NOT NULL COMMENT '商品行快照（数组，每行 skuNo、title、quantity、unitPriceMinor）',
  `status` varchar(12) NOT NULL COMMENT '状态：OPEN 待取、CLAIMED 已认领、PAID 已收款；认领租约到期还没收款的，读出时按待取算',
  `expires_at` datetime(3) NOT NULL COMMENT '挂单失效时间（挂出后 15 分钟）',
  `cashier_no` varchar(64) DEFAULT NULL COMMENT '认领的收银员（登录人编号）；待取时为空',
  `claim_hash` char(64) DEFAULT NULL COMMENT '认领令牌的 SHA-256 摘要；待取时为空',
  `lease_end` datetime(3) DEFAULT NULL COMMENT '认领租约到期时间（认领后 3 分钟，不晚于失效时间）；待取时为空',
  `store_order_no` varchar(64) DEFAULT NULL COMMENT '收款时建的门店订单号；未收款为空',
  `record_no` varchar(64) DEFAULT NULL COMMENT '现金收款记录号；未收款为空',
  `created_by` varchar(64) NOT NULL COMMENT '挂单人（登录人编号）',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_hold` (`tenant_no`, `entity_no`, `store_no`, `hold_no`),
  KEY `idx_store_queue` (`tenant_no`, `entity_no`, `store_no`, `status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='云端挂单：店员挂出、收银员限时认领后收现金（零售 RTL-D09）';
