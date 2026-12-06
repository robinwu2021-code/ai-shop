-- 台湾 P0 收尾 U2：把 pay:merchant:view-sensitive（V742 的 ACT__PAY_MERCHANT_VIEW_SENSITIVE）授给负责主体审核的运营岗位。
-- 「负责主体审核」按数据认定：OPS 端持有 pay:merchant:approve 功能点的岗位 —— 收单业务 › 主体审核的「通过 / 驳回」与
-- 「主体资料」抽屉都要这个码（ops-web merchant-changes-tab.tsx），审核要对照证件与门店照片，没有查看权就审不了。
-- V742 只授了 SUPER_ADMIN；本文件按 perm_code 匹配（不写死 point_code），已授过的跳过。只新增、可重复执行。
INSERT INTO sys_role_point(role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.role_code,'ACT__PAY_MERCHANT_VIEW_SENSITIVE','OPS',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp
JOIN sys_function_point fp ON fp.point_code=rp.point_code AND fp.perm_code='pay:merchant:approve'
JOIN sys_role r ON r.role_code=rp.role_code AND r.end_code='OPS' AND r.deleted=0
WHERE rp.end_code='OPS'
  AND EXISTS(SELECT 1 FROM sys_function_point WHERE point_code='ACT__PAY_MERCHANT_VIEW_SENSITIVE')
  AND NOT EXISTS(SELECT 1 FROM sys_role_point t WHERE t.role_code=rp.role_code AND t.point_code='ACT__PAY_MERCHANT_VIEW_SENSITIVE' AND t.end_code='OPS');
