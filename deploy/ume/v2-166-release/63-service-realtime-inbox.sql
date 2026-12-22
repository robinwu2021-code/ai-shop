-- 63：实时通知收件箱 rt_inbox（TDD-实时通知模块SSE §2.5）。2026-12-21 23:55:30Z 已在 .61 n_service 执行，不要重跑（记录见 README）。
-- 建在哪个库：代码把 rt_inbox 的 Mapper 绑在通知句柄（notificationSqlSessionFactory）上。
--   166 若配了 shop.modules.notification.datasource（通知句柄绑服务库）→ 在那个库执行，按设计就是 .61 n_service；
--   没配 → 通知句柄跟随主库，在主库执行（与 notify_* 同处；主库开着 Flyway 时 V776 会自己建，就不要再跑本文件）。
--   执行前先核对：SELECT TABLE_SCHEMA FROM information_schema.TABLES WHERE TABLE_NAME IN ('notify_push_token','notify_channel'); 与它们同库。
-- 只建新表，0 行，不碰已有数据；重复执行报「表已存在」，无别的影响。回退：DROP TABLE rt_inbox（先确认模块已关、表里无待推消息）。
-- 只在打开 SHOP_REALTIME_ENABLED=true 前需要；模块默认关时没有任何代码读写这张表。
-- 内容与 backend/shop-app/src/main/resources/db/migration/V776__realtime_inbox.sql 一致（去掉首行注释）。

USE n_service;

CREATE TABLE rt_inbox (
  id bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  inbox_no varchar(32) NOT NULL COMMENT '收件编号，业务主键；推到端上的帧带它，端确认时回传',
  notice_id varchar(64) NOT NULL COMMENT '发送方给的通知幂等键，同一事实重投相同',
  target_key varchar(80) NOT NULL COMMENT '同一通知内的目标键：DEVICE:设备号 / USER:用户号 / ANY / STORE / RECV:收件人；与 notice_id 一起唯一',
  biz_code varchar(32) NOT NULL COMMENT '业务代码，见实时通知登记表',
  entity_no varchar(32) NOT NULL COMMENT '经营主体号',
  store_no varchar(32) NOT NULL COMMENT '门店号',
  target_kind varchar(16) NOT NULL COMMENT '目标：DEVICE 特定设备 / USER 特定用户 / STORE_ANY 门店任一台 / STORE 门店每一台（模板行，不直接推）/ RECEIVER 模板展开给某个收件人的一行',
  target_ref varchar(64) DEFAULT NULL COMMENT '目标值：设备号、用户号或收件人（D:设备号 / U:用户号）；STORE 与 STORE_ANY 为空',
  client_codes varchar(200) NOT NULL DEFAULT '' COMMENT '只投这些端代码，逗号分隔；空串表示该业务允许的全部端',
  payload json NOT NULL COMMENT '消息内容（标题、正文、播报文本等），不超过 4KB',
  level varchar(8) NOT NULL DEFAULT 'NORMAL' COMMENT '提醒级别：NORMAL 普通 / RING 响铃',
  occurred_at datetime(3) NOT NULL COMMENT '业务事实发生时间；端上新鲜度按它算',
  status varchar(16) NOT NULL COMMENT '状态：PENDING 待推 / DELIVERED 已推等确认 / ACKED 已确认 / EXPIRED 已过期',
  delivered_to varchar(64) DEFAULT NULL COMMENT '最近一次推给的收件人（D:设备号 / U:用户号）',
  lease_until datetime(3) DEFAULT NULL COMMENT '确认租约到期时间；过了仍未确认就重推',
  attempts int NOT NULL DEFAULT 0 COMMENT '已推次数',
  result varchar(16) DEFAULT NULL COMMENT '端上执行结果：PLAYED 已播报 / SHOWN 已显示 / SKIPPED_STALE 过时未播 / FAILED 失败',
  acked_at datetime(3) DEFAULT NULL COMMENT '确认时间',
  expires_at datetime(3) NOT NULL COMMENT '过期时间；过期后不再推',
  deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  created_by varchar(32) DEFAULT NULL COMMENT '创建人',
  updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  updated_by varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (id),
  UNIQUE KEY uk_rt_inbox_no (inbox_no),
  UNIQUE KEY uk_rt_inbox_target (notice_id, target_key),
  KEY idx_rt_inbox_store (entity_no, store_no, status, expires_at),
  KEY idx_rt_inbox_expiry (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='实时通知收件箱：门店端消息（MESSAGE 类）推出后等端确认，未确认到期重推、过期作废；一条通知一个目标一行';
