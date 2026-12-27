-- 服务单码与加项使用完整业务编号。open_key 在待确认时复制 work_order_no。
-- 只调整新行的版本默认值，历史版本不回填。V13–V15 后执行，可重复。
SET NAMES utf8mb4;

ALTER TABLE `bty_customer_allergy`
  MODIFY COLUMN `version` bigint NOT NULL DEFAULT '0' COMMENT '版本，每改一次加一';

ALTER TABLE `bty_work_order_pass`
  MODIFY COLUMN `pass_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '码的编号，不是码本身',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '能看的那一张服务单',
  MODIFY COLUMN `version` bigint NOT NULL DEFAULT '0' COMMENT '版本';

ALTER TABLE `bty_item_proposal`
  MODIFY COLUMN `proposal_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '待确认加项号',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加到哪一张服务单',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务单所属的预约',
  MODIFY COLUMN `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加的服务',
  MODIFY COLUMN `goods_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加的服务所属商品，显示名称用',
  MODIFY COLUMN `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '店员指定的技师，没指定为空',
  MODIFY COLUMN `requested_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的技师，没指定为空',
  MODIFY COLUMN `start_at` datetime(3) DEFAULT NULL COMMENT '店员指定的开始时间（UTC），没指定为空，接在正在做的后面',
  MODIFY COLUMN `planned_end_at` datetime(3) NOT NULL COMMENT '发起时预计这一项做完的时刻（UTC）',
  MODIFY COLUMN `open_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '等确认时填服务单号，其余为空：一张服务单同时只有一条',
  MODIFY COLUMN `status` varchar(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'PENDING 等确认、CONFIRMED 已加、DECLINED 不加、EXPIRED 过期、WITHDRAWN 店员收回',
  MODIFY COLUMN `version` bigint NOT NULL DEFAULT '0' COMMENT '版本';
