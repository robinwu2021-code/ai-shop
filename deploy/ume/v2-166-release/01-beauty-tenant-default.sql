-- 目标库 n_industry。美业服务步骤的租户号补默认值 MAIN（与行业库其余表一致；餐饮 11 张见 industry-release/07）。
-- 实体基类的 tenantNo 不在插入填充里，为空时插入语句不带这一列；没有默认值就写不进去。
-- 只改默认值、不重建表，可重复执行；回退：ALTER TABLE bty_service_step ALTER COLUMN tenant_no DROP DEFAULT;
ALTER TABLE bty_service_step ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
