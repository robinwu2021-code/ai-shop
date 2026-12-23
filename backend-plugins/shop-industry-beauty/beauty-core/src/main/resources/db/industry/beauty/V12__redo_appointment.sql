-- 批准了的补做能免费排一次（TDD-美业核心流程补齐-第二批 5.29）：售后记下它排的那笔预约。只加一个可空列和唯一键，
-- 不动现有数据；旧包不认识它，照跑。新包启动时核对这一列，要先执行。

SET NAMES utf8mb4;

ALTER TABLE `bty_service_aftersale`
  ADD COLUMN `redo_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '补做排的那笔预约，这笔预约的原项目不收钱；没排过为空，重排时改成新的一笔' AFTER `redone_by`,
  ADD UNIQUE KEY `uk_bty_service_aftersale_redo` (`tenant_no`, `entity_no`, `redo_appointment_no`);
