-- 运营端菜单「订单履约」改名「订单配送」：「履约」用户看不明白（TDD-付清后按商品种类交接 §2.9）。
-- 只改名称，不动排序、权限与授权。
UPDATE sys_function SET name='订单配送',sort=60,updated_at=NOW() WHERE function_code='OPS_ORDER' AND end_code='OPS';
