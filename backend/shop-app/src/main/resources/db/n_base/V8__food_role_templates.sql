-- 餐饮服务员、餐饮收银员、餐饮店长三个角色模板（TDD-餐饮角色权限与待授权入桌）。库：n_base，MySQL 9，V7 之后执行一次。
-- 先写草稿再发布：装了 25-shared-roles.sql 时，发布触发器会投影出共享内置角色，商家不用另外领取。
-- 服务员能收刷卡与扫码（先付不付清不进厨房），不收现金，所以没有 pay:cash:receive。
-- 三个角色都能打预结单（biz:print:submit）；看打印任务、补打只给收银员与店长；处理打印异常只给店长。
-- 设打印主机、换手机接手、加打印机、改地址（biz:print:device）给店长（用户 12-24 定），收银员、服务员不给；打印模板与路由（biz:print:config）仍归老板。
-- 收银员能查与开发票、看本店收款记录；店长另能作废发票、发起原路退款、更正与作废场外收款（用户 12-24 定，照零售补）。
-- 发票设置（biz:invoice:setup）、跨税别开票（biz:invoice:tax-override）归老板，三个角色都不给；退现金（mch:pay:cash:refund）也不给。
-- 并台、拆单（pos:dine:merge）只给店长（用户 12-26 定），收银员、服务员不给。
-- 店长 = 前两个的全部，加退菜审核、改价与赠菜授权、并台拆单、门店经营、看他人交班、商品（停售、菜单、改价）、库存（报损、扣料）、打印设备与打印异常、
-- 作废发票、原路退款、更正场外收款；
-- 不给 biz:finance（它还管结算与收款进件）。
-- 打印的码由打印功能提供：SHOP_PRINT_ENABLED 没开时，三个角色都不会出现在门店的角色列表里。
-- 运营端已建同码模板时不动它；整份重跑不改变结果。整份在一个事务里：中途报错就全部退回，排除原因后重跑（执行时不要加 --force）。

SET NAMES utf8mb4;
START TRANSACTION;

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
SELECT 'MAIN',v.code,'BUSINESS',v.sort_no,'CLOSED','ALL',NULL,1,'SYS:V8'
FROM (SELECT 'FNB_WAITER' AS code,82 AS sort_no UNION ALL SELECT 'FNB_CASHIER' AS code,84 AS sort_no
      UNION ALL SELECT 'FNB_MANAGER' AS code,86 AS sort_no) v
WHERE NOT EXISTS (SELECT 1 FROM mch_role_template t WHERE t.tenant_no='MAIN' AND t.template_code=v.code);

INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
SELECT 'MAIN',v.code,1,v.name,v.description,JSON_OBJECT('industry','FOOD'),NOW(3),'SYS:V8'
FROM (SELECT 'FNB_WAITER' AS code,'餐饮服务员' AS name,'开台、点菜、上菜、确认入桌、申请退菜、收刷卡与扫码、打印预结单' AS description
      UNION ALL SELECT 'FNB_CASHIER' AS code,'餐饮收银员' AS name,'开单、结账、收款、交班、开发票、查看收款记录、打印预结单、查看打印任务与补打' AS description
      UNION ALL SELECT 'FNB_MANAGER' AS code,'餐饮店长' AS name,'服务员与收银员的全部，加退菜审核、折扣与赠菜授权、并台与拆单、门店设定、日结、看他人交班、菜单与停售、改价、库存与报损、打印设备与打印异常、作废发票、原路退款、更正场外收款' AS description) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V8' AND t.published_rev IS NULL;

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT 'MAIN',v.code,1,v.perm
FROM (SELECT 'FNB_WAITER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'biz:verify' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'biz:receive' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'biz:print:submit' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:receive' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:verify' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:order:create' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'pay:cash:receive' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'pos:shift:own' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:print:submit' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:print:read' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:print:reprint' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:invoice:read' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:invoice:issue' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'mch:pay:order:view' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:verify' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:receive' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:order:create' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'pay:cash:receive' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'pos:shift:own' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:print:submit' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:print:read' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:print:reprint' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:print:resolve' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:aftersale' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:order:reprice' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'pos:dine:merge' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:store' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'pos:shift:others' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:goods' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:stock' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:invoice:read' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:invoice:issue' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:invoice:void' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'mch:pay:order:view' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'mch:pay:refund' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'mch:pay:offline:manage' AS perm
      UNION ALL SELECT 'FNB_MANAGER' AS code,'biz:print:device' AS perm) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V8' AND t.published_rev IS NULL;

UPDATE mch_role_template SET published_rev=1,draft_rev=NULL,availability='OPEN'
WHERE tenant_no='MAIN' AND updated_by='SYS:V8' AND published_rev IS NULL;

COMMIT;
