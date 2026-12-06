-- 台湾 P0 O1：收单业务 ›「商户变更」改名「主体审核」，成为主体资料唯一审核入口（仿 V684 / V739）。
-- 只改显示名；point_code、href（/payment-center?tab=merchant-changes）与权限码不变，旧书签照常可用。可重复执行。
UPDATE sys_function_point SET name='主体审核',updated_at=CURRENT_TIMESTAMP WHERE point_code='OPS_FINANCE__PAYCENTER_MERCHANT_CHANGES' AND name<>'主体审核';
