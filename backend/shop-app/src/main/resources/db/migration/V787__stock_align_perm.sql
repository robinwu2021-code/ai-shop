-- 门店可售量对齐的权限码 biz:stock:align（TDD-店长门店可售量对齐）。只登记功能点，不建表；可重复执行。
-- 店长的授权在 n_base：deploy/ume/n-base-four-domains/28-stock-align-perm.sql 与 db/n_base/V10__manager_stock_align.sql。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:stock:align','BIZ_ROLE_PERMS','盘点后对齐全店可售量','biz:stock:align','IMPLEMENTED',1,'INLINE','ACTION',850,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:stock:align');
