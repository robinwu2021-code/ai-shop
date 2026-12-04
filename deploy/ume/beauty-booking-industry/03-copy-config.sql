-- 资源、班表、技能三张配置表从交易库同实例复制一次（TDD-美业预约收口行业库 §2.9，用户 2026-12-04 Q2）。由 gen.py 生成，不要手改。
-- __SOURCE__ 由 run.sh 换成源库名（81 是 n_trade_full）；目标是当前库。id 不带，由目标自增；占用与预约不搬，
-- 所以资源上指向占用的 open_occupation_no 置空。run.sh 先核对源表有这些列、目标三张表为空，再在一个事务里执行。
START TRANSACTION;
INSERT INTO `rsv_resource` (`tenant_no`, `entity_no`, `resource_no`, `store_no`, `resource_type`, `personnel_no`, `name`, `capacity`, `status`, `open_occupation_no`, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by`)
  SELECT `tenant_no`, `entity_no`, `resource_no`, `store_no`, `resource_type`, `personnel_no`, `name`, `capacity`, `status`, NULL, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by` FROM `__SOURCE__`.`rsv_resource`;
INSERT INTO `rsv_schedule_rule` (`tenant_no`, `entity_no`, `rule_no`, `rule_type`, `resource_no`, `store_no`, `timezone`, `weekday_mask`, `start_minute`, `end_minute`, `end_day_offset`, `valid_from`, `valid_to`, `local_date`, `available`, `intervals`, `reason`, `status`, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by`)
  SELECT `tenant_no`, `entity_no`, `rule_no`, `rule_type`, `resource_no`, `store_no`, `timezone`, `weekday_mask`, `start_minute`, `end_minute`, `end_day_offset`, `valid_from`, `valid_to`, `local_date`, `available`, `intervals`, `reason`, `status`, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by` FROM `__SOURCE__`.`rsv_schedule_rule`;
INSERT INTO `rsv_personnel_skill` (`tenant_no`, `entity_no`, `skill_no`, `personnel_no`, `store_no`, `goods_no`, `sku_no`, `level_code`, `valid_from`, `valid_to`, `status`, `verified_by`, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by`)
  SELECT `tenant_no`, `entity_no`, `skill_no`, `personnel_no`, `store_no`, `goods_no`, `sku_no`, `level_code`, `valid_from`, `valid_to`, `status`, `verified_by`, `deleted`, `version`, `created_at`, `created_by`, `updated_at`, `updated_by` FROM `__SOURCE__`.`rsv_personnel_skill`;
COMMIT;
