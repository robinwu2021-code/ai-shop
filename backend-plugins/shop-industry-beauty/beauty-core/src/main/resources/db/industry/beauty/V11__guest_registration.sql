-- 散客登记归行业库（TDD-散客登记迁行业库 §2.3）：只加一张表，并把登记动作补进接待操作的注释。
-- 不依赖 V10（V10 删的列与这里无关）：正式库会先执行本脚本、换包，跑稳后再执行 V10。
-- 与换包前的包共存；可以重跑。必须在换包之前执行，否则新包启动核对缺表，起不来。

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `ind_guest_registration` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属门店',
  `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '散客号，对外标识',
  `display_name` varchar(80) DEFAULT NULL COMMENT '散客自报的称呼',
  `contact_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '联系方式密文（AES-GCM），不存明文',
  `claim_token_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领令牌的摘要，认领时比对',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：REGISTERED 已登记、CLAIMED 已认领',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人编号',
  `actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人账号类型：MCH 商户账号、USR 平台账号',
  `claimed_user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '认领到的账号；未认领为空',
  `claimed_at` datetime(3) DEFAULT NULL COMMENT '认领时间；未认领为空',
  `claim_actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员编号；未认领为空',
  `claim_actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员账号类型；未认领为空',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '登记时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '登记版本：已登记为 1，已认领为 2',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常、1 已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ind_guest_registration_no` (`tenant_no`, `guest_no`),
  KEY `idx_ind_guest_registration_claim` (`tenant_no`, `claimed_user_no`, `status`, `entity_no`, `store_no`, `guest_no`),
  CONSTRAINT `ck_ind_guest_registration_status` CHECK (
    (`status` = 'REGISTERED' AND `version` = 1 AND `claimed_user_no` IS NULL AND `claimed_at` IS NULL
      AND `claim_actor_no` IS NULL AND `claim_actor_kind` IS NULL)
    OR (`status` = 'CLAIMED' AND `version` = 2 AND `claimed_user_no` IS NOT NULL AND `claimed_at` IS NOT NULL
      AND `claim_actor_no` IS NOT NULL AND `claim_actor_kind` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='散客登记与一次性认领';

ALTER TABLE `bty_reception_operation`
  MODIFY COLUMN `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作：CHECK_IN 到店签到、RECEIVE_WALK_IN 直客接待、OPEN_WORK_ORDER 开工单、RECEPTION_EXCEPTION 接待异常处理、REGISTER_GUEST 散客登记、CLAIM_GUEST 临客认领';
