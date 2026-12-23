-- 店里自己收的转账、外接刷卡机、其他的退款权限（TDD-线下非现金收款的退款 §2.3）。只有数据，不建表，不给任何岗位授权；店主走通配。
-- ui_ready=0：Pocket 还没有入口。可重复执行。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'mch:pay:external:refund','BIZ_ROLE_PERMS','线下收款退款（非现金）','mch:pay:external:refund','IMPLEMENTED',0,'NONE','ACTION',821,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='mch:pay:external:refund');
