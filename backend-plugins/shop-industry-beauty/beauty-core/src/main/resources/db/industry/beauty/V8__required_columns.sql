-- 美业库表第二批之一（TDD-美业库表第二批 §2）：补齐 trade_paid_amount、43 列补必填、改正注释。
-- 不删任何东西，和现在的包 7e271b7e8 共存；可以重跑。
-- 执行前后都跑一次下面的空值核对，每行 null_rows 都应为 0。有空值时 ALTER 报错停下，不会替人填值。

SET NAMES utf8mb4;
-- 保证严格模式：不严格时 MySQL 会把空值悄悄改成空串
SET SESSION sql_mode = CONCAT_WS(',', NULLIF(@@SESSION.sql_mode, ''), 'STRICT_TRANS_TABLES');

SELECT 'bty_appointment' AS tbl, COUNT(*) AS null_rows FROM `bty_appointment` WHERE `entity_no` IS NULL OR `appointment_no` IS NULL OR `store_no` IS NULL OR `status` IS NULL OR `start_at` IS NULL OR `end_at` IS NULL UNION ALL
SELECT 'bty_appointment_item' AS tbl, COUNT(*) AS null_rows FROM `bty_appointment_item` WHERE `entity_no` IS NULL OR `appointment_item_no` IS NULL OR `appointment_no` IS NULL OR `status` IS NULL UNION ALL
SELECT 'bty_appointment_revision' AS tbl, COUNT(*) AS null_rows FROM `bty_appointment_revision` WHERE `entity_no` IS NULL OR `store_no` IS NULL OR `status` IS NULL OR `start_at` IS NULL OR `end_at` IS NULL UNION ALL
SELECT 'rsv_booking' AS tbl, COUNT(*) AS null_rows FROM `rsv_booking` WHERE `entity_no` IS NULL OR `hold_no` IS NULL OR `store_no` IS NULL OR `source_type` IS NULL OR `source_no` IS NULL OR `status` IS NULL UNION ALL
SELECT 'rsv_booking_unit' AS tbl, COUNT(*) AS null_rows FROM `rsv_booking_unit` WHERE `entity_no` IS NULL OR `unit_no` IS NULL OR `hold_no` IS NULL OR `store_no` IS NULL OR `resource_no` IS NULL OR `bucket_no` IS NULL OR `start_at` IS NULL OR `end_at` IS NULL OR `status` IS NULL UNION ALL
SELECT 'rsv_resource_bucket' AS tbl, COUNT(*) AS null_rows FROM `rsv_resource_bucket` WHERE `entity_no` IS NULL OR `bucket_no` IS NULL OR `resource_no` IS NULL OR `start_at` IS NULL OR `end_at` IS NULL OR `status` IS NULL UNION ALL
SELECT 'rsv_schedule_rule' AS tbl, COUNT(*) AS null_rows FROM `rsv_schedule_rule` WHERE `entity_no` IS NULL OR `rule_no` IS NULL OR `store_no` IS NULL OR `start_minute` IS NULL OR `end_minute` IS NULL OR `valid_from` IS NULL OR `status` IS NULL;

-- 旧列是现在的包在读的那一列；两列都写之前的行只有旧列。更新时间保持不变
UPDATE `bty_service_submission` SET `trade_paid_amount` = `trade_paid_minor`, `updated_at` = `updated_at`
WHERE `trade_paid_amount` IS NULL AND `trade_paid_minor` IS NOT NULL;

ALTER TABLE `bty_appointment`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约单号',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约',
  MODIFY COLUMN `start_at` datetime(3) NOT NULL COMMENT '预约开始时间',
  MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '预约结束时间',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单号；还没开单、或开的单撤销后为空。唯一键只约束已开单的行';

ALTER TABLE `bty_appointment_item`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  MODIFY COLUMN `appointment_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约项目行编号',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约单号',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '状态：CONFIRMED 已确认、CANCELLED 已取消';

ALTER TABLE `bty_appointment_revision`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  MODIFY COLUMN `preview_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '草稿/预览编号；现在每次修订都写，允许为空是给早先没有预览号的行。唯一键只约束有编号的行',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃',
  MODIFY COLUMN `start_at` datetime(3) NOT NULL COMMENT '本版的开始时间',
  MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '本版的结束时间',
  MODIFY COLUMN `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同一门店同一动作同一键只受理一次；还没受理的草稿、系统发起的修订为空。唯一键只约束有键的行';

ALTER TABLE `bty_work_order`
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来自哪张预约；不经预约开的工单为空。唯一键只约束有预约的行';

ALTER TABLE `rsv_booking`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约占用编号，业务唯一',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '业务门店编号',
  MODIFY COLUMN `source_type` varchar(32) NOT NULL COMMENT '为哪类单占的：APPOINTMENT 预约单 / CHECK 到店单（开台台账）',
  MODIFY COLUMN `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约单号或到店单号',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期',
  MODIFY COLUMN `current_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`is_current` = 1) then `source_no` end)) STORED COMMENT '当前占用的仲裁键：当前行等于来源编号，否则为空；唯一键只约束当前行';

ALTER TABLE `rsv_booking_unit`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  MODIFY COLUMN `unit_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用单元编号，业务唯一',
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（rsv_booking）',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用的资源编号（技师、房间、设备或桌台）',
  MODIFY COLUMN `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用的时段容量编号',
  MODIFY COLUMN `start_at` datetime(3) NOT NULL COMMENT '所占时段开始（冗余自时段，便于按资源查日程）',
  MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '所占时段结束',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放';

ALTER TABLE `rsv_personnel_skill`
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定可服务的门店；为空表示本主体各店通用';

ALTER TABLE `rsv_resource`
  MODIFY COLUMN `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '技师对应的人员编号；房间、座位、设备为空。唯一键只约束技师';

ALTER TABLE `rsv_resource_bucket`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  MODIFY COLUMN `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '时段容量编号，业务唯一',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号；技师可跨店，他的时段容量为空',
  MODIFY COLUMN `start_at` datetime(3) NOT NULL COMMENT '时段开始（UTC）',
  MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '时段结束（UTC，不含）',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '时段状态：OPEN 可约 / CLOSED 已关闭';

ALTER TABLE `rsv_schedule_rule`
  MODIFY COLUMN `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  MODIFY COLUMN `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '班表规则编号，业务唯一',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '作业门店编号',
  MODIFY COLUMN `start_minute` int NOT NULL COMMENT '本地开始分钟（0–1439）',
  MODIFY COLUMN `end_minute` int NOT NULL COMMENT '本地结束分钟',
  MODIFY COLUMN `valid_from` date NOT NULL COMMENT '规则首个生效日（含）；请假、停约的第一天',
  MODIFY COLUMN `valid_to` date DEFAULT NULL COMMENT '规则最后生效日（含）；请假、停约的最后一天，每周规则没有截止日为空',
  MODIFY COLUMN `local_date` date DEFAULT NULL COMMENT '单日例外的日期；美业不用、恒为空：请假、停约用 valid_from～valid_to 记首末日。按每周规则取班时只取本列为空的行',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '规则状态：ACTIVE 生效 / INACTIVE 停用';
