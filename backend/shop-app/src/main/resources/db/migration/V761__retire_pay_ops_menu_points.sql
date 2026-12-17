-- 旧「支付运营」8 个页面已删（订单领域开发方案第 6 期 G2）：下游 near-pay 接口早已下线，功能在支付中心页签与 near-pay 运营端。
-- 只摘菜单入口，不删点位：这些点位还承载着角色的权限码（pay:log:view、sec:key:view 等），删掉会连授权一起丢。
UPDATE sys_function_point SET point_type='ACTION', href=NULL, group_name='页面内操作', updated_at=NOW()
 WHERE point_code IN (
   'OPS_FINANCE__PAY_ORDERS',
   'OPS_FINANCE__PAY_EXCEPTIONS',
   'OPS_FINANCE__PAY_REFUNDS',
   'OPS_FINANCE__PAY_NOTIFIES',
   'OPS_FINANCE__PAY_REQUEST_LOGS',
   'OPS_FINANCE__PAY_QR_CODES',
   'OPS_FINANCE__PAY_APPS',
   'OPS_FINANCE__PAY_PLATFORM_KEYS');
