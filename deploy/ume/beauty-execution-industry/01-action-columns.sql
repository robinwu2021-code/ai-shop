-- 美业服务执行防重两列（TDD-美业服务执行开工完工 §2.4，用户原则「业务库不建防重表，防重走应用层 + 业务行」）。
-- 目标：.61 n_industry 的 bty_service_task、bty_work_order。只加可空列、不改已有列、不动数据；
-- 同时把两张表 status 列的注释改成真实的状态取值（清单 M4）。
-- **2026-12-10 已在 .61 执行（见 README）。** 必须先于带开工完工的新包执行：实体多了这两列，MyBatis-Plus 生成的查询会列出它们，
-- 库里没有时连现有的工单读取都会报「Unknown column」。
-- 执行前先跑 README 里的「执行前核对」；两列都不存在才执行本文件，执行后跑「执行后核对」。

ALTER TABLE `bty_service_task`
  MODIFY `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：PENDING 待开工、IN_SERVICE 服务中、PAUSED 已暂停、DONE 已完工、VOIDED 已作废',
  ADD COLUMN `action_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次执行动作（开工、暂停、完成步骤、完工）的幂等键摘要：同键重放按它核对，不另建防重表' AFTER `execution_snapshot`,
  ADD COLUMN `action_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次执行动作（开工、暂停、完成步骤、完工）的参数摘要' AFTER `action_key_hash`;

ALTER TABLE `bty_work_order`
  MODIFY `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：OPEN 已开单、IN_SERVICE 服务中、FINISHED 服务完成（范围已冻结）、CLOSED 已关单',
  ADD COLUMN `action_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的幂等键摘要：同键重放按它核对，不另建防重表' AFTER `frozen_scope`,
  ADD COLUMN `action_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的参数摘要' AFTER `action_key_hash`;
