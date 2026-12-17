-- 旧「支付运营」8 个页面已删（订单领域开发方案第 6 期 G2）：下游 near-pay 接口早已下线，功能在支付中心页签与 near-pay 运营端。
-- 只摘菜单入口，不删点位：这些点位还承载着角色的权限码（pay:log:view、sec:key:view 等），删掉会连授权一起丢。
-- 点位码有两套（V657 注）：实库 OPS_PAY_01..08，冻结表 OPS_FINANCE__PAY_*，两套都写。
UPDATE sys_function_point SET point_type='ACTION', href=NULL, group_name='页面内操作', updated_at=NOW()
 WHERE point_code IN (
   'OPS_FINANCE__PAY_ORDERS',
   'OPS_FINANCE__PAY_EXCEPTIONS',
   'OPS_FINANCE__PAY_REFUNDS',
   'OPS_FINANCE__PAY_NOTIFIES',
   'OPS_FINANCE__PAY_REQUEST_LOGS',
   'OPS_FINANCE__PAY_QR_CODES',
   'OPS_FINANCE__PAY_APPS',
   'OPS_FINANCE__PAY_PLATFORM_KEYS',
  'OPS_PAY_01','OPS_PAY_02','OPS_PAY_03','OPS_PAY_04','OPS_PAY_05','OPS_PAY_06','OPS_PAY_07','OPS_PAY_08');
