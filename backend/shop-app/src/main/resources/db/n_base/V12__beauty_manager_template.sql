-- 「美业店长」角色模板（TDD-店长预约权限）。库：n_base，MySQL 9，V7 之后执行一次；认识 biz:stock:align 的包上线、28 号跑过之后再执行，早跑了门店选不到它。
-- 共用的「店长」不动：预约两项只有开通预约的门店能用，加进去之后零售、餐饮门店会选不到店长。
-- 行业填 SERVICE，与 mch_store.business_type_code 一致（美发、美甲等都归它）；填 BEAUTY 的话没有门店选得到。
-- 给的码 = 前台接待的全部（V9），加店长原有的看他人交班、库存、盘点后对齐可售量（V10），
-- 再加处理售后、改价、门店设置、商品，和打印单据的三项（用户 12-25 定，都和餐饮店长一致）。
-- 打印三项：看打印任务、提交、补打，印服务单、任务单、消费凭条要；处理打印异常、管打印设备、改打印模板没有给。
-- 打印的码由打印功能提供：SHOP_PRINT_ENABLED 没开时，门店选不到这个角色。
-- 建技师要的 biz:store:admin 不给：它还管员工与收款号，归老板。排班、房间、技能只要 biz:store。
-- 先写草稿再发布：装了 25-shared-roles.sql 时，发布触发器会投影出共享角色 SYS_BEAUTY_MANAGER，商家不用另外领取。
-- 运营端已建同码模板时不动它；整份重跑不改变结果。整份在一个事务里：中途报错就全部退回，排除原因后重跑（执行时不要加 --force）。

SET NAMES utf8mb4;
START TRANSACTION;

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
SELECT 'MAIN',v.code,'BUSINESS',v.sort_no,'CLOSED','ALL',NULL,1,'SYS:V12'
FROM (SELECT 'BEAUTY_MANAGER' AS code,88 AS sort_no) v
WHERE NOT EXISTS (SELECT 1 FROM mch_role_template t WHERE t.tenant_no='MAIN' AND t.template_code=v.code);

INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
SELECT 'MAIN',v.code,1,v.name,v.description,JSON_OBJECT('industry','SERVICE'),NOW(3),'SYS:V12'
FROM (SELECT 'BEAUTY_MANAGER' AS code,'美业店长' AS name,'预约、接待与开服务单、结账与收款、交班与看他人交班、库存与可售量对齐、处理售后、改价、门店设置、商品、打印与补打单据' AS description) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V12' AND t.published_rev IS NULL;

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT 'MAIN',v.code,1,v.perm
FROM (SELECT 'BEAUTY_MANAGER' AS code,'biz:booking:view' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:booking:manage' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:customer' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'trade:checkout:prepare' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'pay:cash:receive' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'pos:shift:own' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'pos:shift:others' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:stock' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:stock:align' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:aftersale' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:order:reprice' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:store' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:goods' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:print:submit' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:print:read' AS perm
      UNION ALL SELECT 'BEAUTY_MANAGER' AS code,'biz:print:reprint' AS perm) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V12' AND t.published_rev IS NULL;

UPDATE mch_role_template SET published_rev=1,draft_rev=NULL,availability='OPEN'
WHERE tenant_no='MAIN' AND template_code='BEAUTY_MANAGER' AND updated_by='SYS:V12' AND published_rev IS NULL;

COMMIT;
