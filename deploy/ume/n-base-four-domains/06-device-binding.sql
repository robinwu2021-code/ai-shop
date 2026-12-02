-- n_base 四域 · 设备当前门店（TDD-n_base四域落地 WP5；09-API设计 §4 POST /biz/devices/current/store、DELETE /biz/devices/current）
-- 在 02-migrate.sql 之后、启动 166 新版本之前执行；只新建一张空表，不碰存量数据。可重复执行（IF NOT EXISTS）。
-- 回退：DROP TABLE `mch_device_binding`;（表里只有切店记录，丢了 App 下次切店会重建）
USE `n_base`;

CREATE TABLE IF NOT EXISTS `mch_device_binding` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `device_id` varchar(64) NOT NULL COMMENT '设备号（请求头 X-Device-Id，App 安装时生成）',
  `actor_no` varchar(64) NOT NULL COMMENT '最近一次改绑的登录人（USR:用户号 / MCH:账号号）',
  `entity_no` varchar(32) DEFAULT NULL COMMENT '当前门店所属主体；解绑后为空',
  `store_no` varchar(32) DEFAULT NULL COMMENT '当前门店；解绑后为空',
  `status` varchar(16) NOT NULL COMMENT '状态：BOUND 已绑定 / UNBOUND 已解绑',
  `request_key` varchar(128) DEFAULT NULL COMMENT '最近一次改绑的幂等键（请求头 Idempotency-Key）；同键换门店拒绝',
  `bound_at` datetime(3) DEFAULT NULL COMMENT '最近一次绑定时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_device_binding_device` (`tenant_no`, `device_id`),
  KEY `ix_device_binding_store` (`tenant_no`, `store_no`)
) COMMENT='设备当前门店：一台设备一行，记它现在绑在哪家店、谁绑的';

SELECT 'device binding ready' AS result;
