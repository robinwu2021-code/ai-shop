-- 门店策略发布防重（TDD-美业预约收口行业库 §7 Q8，用户 12-04 定「行业库唯一键」）。
-- 目标：n_industry.ind_config_revision（美业、餐饮共用）。只加两列可空列与一个唯一键，不改已有列、不动数据。
-- 餐饮不填这两列（NULL 不受唯一键约束），行为不变；餐饮的 expected-structure 随之对齐。
-- **2026-12-05 已在 .61 执行**（用户逐步批准 check → apply → copy，见本目录 README）；与 02（rsv 建表）同一次部署、先于换包执行。

-- 由 run.sh apply 在两列都不存在时执行（已加则跳过，半截则停止），执行后核对两列与唯一键。

ALTER TABLE `ind_config_revision`
  ADD COLUMN `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同主体同门店同配置类型同一键只受理一次（防重，取代 n_common 统一防重）；不用此防重的写入为空' AFTER `snapshot_hash`,
  ADD COLUMN `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规范化请求体摘要：同键不同请求体判冲突' AFTER `request_key_hash`,
  ADD UNIQUE KEY `uk_ind_config_revision_request` (`tenant_no`,`entity_no`,`store_no`,`config_kind`,`request_key_hash`);
