-- n_base 四域 · B 端预置角色与可授权限点补种（TDD-B端角色授权单一真源 AC2、09 §6）
--
-- 为什么要有：判权去掉了代码里的静态角色表兜底，只读 mch_role / mch_role_point。
-- 预置角色（entity_no='*'）在库里没有行、或某个预置角色一个码都没有，那个角色的员工会在发布后突然零权限。
-- /biz/role-perms 改为只返回功能点目录里 B 端（sys_function.end_code='BIZ'）、后端已实现的点，目录里要先有这些点。
--
-- 何时跑：02-migrate.sql 之后、166 新版本启动之前（同一窗口，库为 n_base）。全部 INSERT ... SELECT ... WHERE NOT EXISTS，可重复执行。
-- ui_kind 在 n_base 上没有默认值（Flyway 版默认 MENU），必须显式写：有界面 INLINE（页面内按钮）/ 无界面 NONE。
-- 不覆盖：已经有码的预置角色（可能被运营经 PUT /ops/biz-role/points 改过）；已存在的功能点。
-- 内容由 BizPerms.java 的 ROLE_PERMS 与 LABELS 生成（2026-12-02），改那两张表时同步本文件。
--
-- 跑前看一眼（只读）：
--   SELECT role_code, COUNT(p.id) FROM mch_role r LEFT JOIN mch_role_point p ON p.entity_no=r.entity_no AND p.role_code=r.role_code
--    WHERE r.entity_no='*' GROUP BY role_code;
--   SELECT DISTINCT g.role_code FROM mch_grant g WHERE g.grant_kind='ROLE' AND g.status='ACTIVE' AND g.deleted=0
--      AND NOT EXISTS (SELECT 1 FROM mch_role_point p WHERE p.role_code=g.role_code);   -- 在用却没有码的角色：跑完应为空

START TRANSACTION;

INSERT INTO sys_function (function_code, name, end_code, icon, href, sort, enabled, tenant_no, created_at, updated_at)
SELECT 'BIZ_ROLE_PERMS', 'B 端角色权限点', 'BIZ', NULL, NULL, 0, 1, 'MAIN', NOW(), NOW() FROM (SELECT 1 AS x) d
 WHERE NOT EXISTS (SELECT 1 FROM sys_function f WHERE f.end_code = 'BIZ' AND f.function_code = 'BIZ_ROLE_PERMS');

INSERT INTO sys_function_point (point_code, function_code, name, perm_code, backend_status, ui_ready, ui_kind, point_type, sort,
                                tenant_no, created_at, updated_at)
SELECT p.point_code, 'BIZ_ROLE_PERMS', p.name, p.point_code, 'IMPLEMENTED', p.ui_ready, IF(p.ui_ready = 1, 'INLINE', 'NONE'), 'ACTION', p.sort, 'MAIN', NOW(), NOW()
  FROM (SELECT 'biz:print:read' AS point_code, '查看打印任务' AS name, 1 AS ui_ready, 10 AS sort
        UNION ALL SELECT 'biz:print:submit' AS point_code, '提交打印' AS name, 1 AS ui_ready, 20 AS sort
        UNION ALL SELECT 'biz:print:reprint' AS point_code, '补打小票' AS name, 1 AS ui_ready, 30 AS sort
        UNION ALL SELECT 'biz:print:extra' AS point_code, '加印小票' AS name, 1 AS ui_ready, 40 AS sort
        UNION ALL SELECT 'biz:print:device' AS point_code, '管理打印设备' AS name, 1 AS ui_ready, 50 AS sort
        UNION ALL SELECT 'biz:print:config' AS point_code, '配置打印模板与路由' AS name, 1 AS ui_ready, 60 AS sort
        UNION ALL SELECT 'biz:print:resolve' AS point_code, '核实打印异常' AS name, 1 AS ui_ready, 70 AS sort
        UNION ALL SELECT 'biz:print:simulate' AS point_code, '模拟打印' AS name, 1 AS ui_ready, 80 AS sort
        UNION ALL SELECT 'biz:print:export' AS point_code, '导出打印PDF' AS name, 1 AS ui_ready, 90 AS sort
        UNION ALL SELECT 'biz:invoice:read' AS point_code, '查看发票' AS name, 1 AS ui_ready, 100 AS sort
        UNION ALL SELECT 'biz:invoice:issue' AS point_code, '开立发票' AS name, 1 AS ui_ready, 110 AS sort
        UNION ALL SELECT 'biz:invoice:void' AS point_code, '作废发票与开折让' AS name, 1 AS ui_ready, 120 AS sort
        UNION ALL SELECT 'biz:invoice:setup' AS point_code, '发票设置（税制与号段）' AS name, 1 AS ui_ready, 130 AS sort
        UNION ALL SELECT 'biz:invoice:tax-override' AS point_code, '自订品项选零税率或免税' AS name, 0 AS ui_ready, 140 AS sort
        UNION ALL SELECT 'biz:order:create' AS point_code, '门店收银建单' AS name, 0 AS ui_ready, 150 AS sort
        UNION ALL SELECT 'biz:order:reprice' AS point_code, '收银时改成交价' AS name, 0 AS ui_ready, 160 AS sort
        UNION ALL SELECT 'biz:pricing:tax:read' AS point_code, '查看商家税配置' AS name, 0 AS ui_ready, 170 AS sort
        UNION ALL SELECT 'biz:pricing:tax:update' AS point_code, '维护商家税配置（仅主体属主）' AS name, 0 AS ui_ready, 180 AS sort
        UNION ALL SELECT 'biz:pricing:config:read' AS point_code, '查看门店结账规则' AS name, 0 AS ui_ready, 190 AS sort
        UNION ALL SELECT 'biz:pricing:config:update' AS point_code, '编辑门店结账规则草稿' AS name, 0 AS ui_ready, 200 AS sort
        UNION ALL SELECT 'biz:pricing:config:publish' AS point_code, '发布门店结账规则' AS name, 0 AS ui_ready, 210 AS sort
        UNION ALL SELECT 'biz:service:task:self' AS point_code, '操作本人服务任务' AS name, 0 AS ui_ready, 220 AS sort
        UNION ALL SELECT 'biz:service:task:view' AS point_code, '查看门店服务任务' AS name, 0 AS ui_ready, 230 AS sort
        UNION ALL SELECT 'biz:service:task:coordinate' AS point_code, '协调服务任务' AS name, 0 AS ui_ready, 240 AS sort
        UNION ALL SELECT 'biz:service:task:approve' AS point_code, '审核服务调整' AS name, 0 AS ui_ready, 250 AS sort
        UNION ALL SELECT 'biz:service:task:close' AS point_code, '关闭已结清服务工单' AS name, 0 AS ui_ready, 260 AS sort
        UNION ALL SELECT 'biz:booking:view' AS point_code, '查看预约' AS name, 0 AS ui_ready, 270 AS sort
        UNION ALL SELECT 'biz:booking:manage' AS point_code, '创建、调整及取消预约' AS name, 0 AS ui_ready, 280 AS sort
        UNION ALL SELECT 'biz:receive' AS point_code, '到货登记与分拣' AS name, 1 AS ui_ready, 290 AS sort
        UNION ALL SELECT 'biz:verify' AS point_code, '核销取货' AS name, 1 AS ui_ready, 300 AS sort
        UNION ALL SELECT 'biz:ship' AS point_code, '发货与标记送达' AS name, 1 AS ui_ready, 310 AS sort
        UNION ALL SELECT 'biz:order:view' AS point_code, '看订单与金额' AS name, 1 AS ui_ready, 320 AS sort
        UNION ALL SELECT 'pay:cash:receive' AS point_code, '确认线下实收' AS name, 0 AS ui_ready, 330 AS sort
        UNION ALL SELECT 'trade:checkout:prepare' AS point_code, '准备服务购买报价' AS name, 0 AS ui_ready, 340 AS sort
        UNION ALL SELECT 'trade:manual-service:confirm' AS point_code, '人工确认服务收款' AS name, 0 AS ui_ready, 350 AS sort
        UNION ALL SELECT 'biz:stock' AS point_code, '看商品、改库存' AS name, 1 AS ui_ready, 360 AS sort
        UNION ALL SELECT 'biz:report:export' AS point_code, '导出经营报表' AS name, 0 AS ui_ready, 370 AS sort
        UNION ALL SELECT 'biz:goods' AS point_code, '建商品、改价、上下架' AS name, 1 AS ui_ready, 380 AS sort
        UNION ALL SELECT 'biz:campaign' AS point_code, '营销活动与报价' AS name, 1 AS ui_ready, 390 AS sort
        UNION ALL SELECT 'biz:review' AS point_code, '回评价、差评申诉' AS name, 1 AS ui_ready, 400 AS sort
        UNION ALL SELECT 'biz:aftersale' AS point_code, '处理售后' AS name, 1 AS ui_ready, 410 AS sort
        UNION ALL SELECT 'biz:customer' AS point_code, '顾客列表与经营数据' AS name, 1 AS ui_ready, 420 AS sort
        UNION ALL SELECT 'biz:store' AS point_code, '店铺装修与配送规则' AS name, 1 AS ui_ready, 430 AS sort
        UNION ALL SELECT 'biz:store:admin' AS point_code, '建店、停用、挂收款号、管员工' AS name, 1 AS ui_ready, 440 AS sort
        UNION ALL SELECT 'pay:sv:plan:read' AS point_code, '查看门店储值方案' AS name, 1 AS ui_ready, 450 AS sort
        UNION ALL SELECT 'pay:sv:plan:manage' AS point_code, '管理门店储值方案' AS name, 1 AS ui_ready, 460 AS sort
        UNION ALL SELECT 'pay:sv:recharge:create' AS point_code, '办理与取消未实收储值' AS name, 1 AS ui_ready, 470 AS sort
        UNION ALL SELECT 'pay:sv:recharge:receive' AS point_code, '核验储值实收' AS name, 1 AS ui_ready, 480 AS sort
        UNION ALL SELECT 'pay:sv:recharge:read' AS point_code, '查看储值办理进度' AS name, 1 AS ui_ready, 490 AS sort
        UNION ALL SELECT 'pay:sv:account:read' AS point_code, '查看顾客储值可用余额' AS name, 1 AS ui_ready, 500 AS sort
        UNION ALL SELECT 'pay:sv:consume:create' AS point_code, '使用储值核销服务' AS name, 1 AS ui_ready, 510 AS sort
        UNION ALL SELECT 'pay:ent:use' AS point_code, '核销权益' AS name, 0 AS ui_ready, 520 AS sort
        UNION ALL SELECT 'pay:ent:issue' AS point_code, '定向发放权益' AS name, 0 AS ui_ready, 530 AS sort
        UNION ALL SELECT 'pay:ent:read' AS point_code, '查看权益与核销记录' AS name, 0 AS ui_ready, 540 AS sort
        UNION ALL SELECT 'pay:ent:template:read' AS point_code, '查看权益模板' AS name, 0 AS ui_ready, 550 AS sort
        UNION ALL SELECT 'pay:ent:template:write' AS point_code, '编辑权益模板' AS name, 0 AS ui_ready, 560 AS sort
        UNION ALL SELECT 'pay:ent:template:publish' AS point_code, '发布与停用权益模板' AS name, 0 AS ui_ready, 570 AS sort
        UNION ALL SELECT 'pay:ent:issue:manage' AS point_code, '管理权益发行规则' AS name, 0 AS ui_ready, 580 AS sort
        UNION ALL SELECT 'mch:pay:collect' AS point_code, '代客收款（出动态收款码）' AS name, 1 AS ui_ready, 590 AS sort
        UNION ALL SELECT 'mch:pay:refund' AS point_code, '发起原路退款' AS name, 1 AS ui_ready, 600 AS sort
        UNION ALL SELECT 'mch:pay:statement' AS point_code, '看本店收款流水' AS name, 1 AS ui_ready, 610 AS sort
        UNION ALL SELECT 'mch:pay:app-grant' AS point_code, '授权第三方代本店收款或退款' AS name, 1 AS ui_ready, 620 AS sort
        UNION ALL SELECT 'mch:pay:qr' AS point_code, '生成与停用本店收款码' AS name, 1 AS ui_ready, 630 AS sort
        UNION ALL SELECT 'mch:pay:order:view' AS point_code, '查看本店收款记录（列表与详情）' AS name, 0 AS ui_ready, 640 AS sort
        UNION ALL SELECT 'mch:pay:offline:record' AS point_code, '记录 App 外收款' AS name, 0 AS ui_ready, 650 AS sort
        UNION ALL SELECT 'mch:pay:offline:manage' AS point_code, '更正与作废 App 外收款' AS name, 0 AS ui_ready, 660 AS sort
        UNION ALL SELECT 'biz:finance' AS point_code, '结算账单与收款进件' AS name, 1 AS ui_ready, 670 AS sort) p
 WHERE NOT EXISTS (SELECT 1 FROM sys_function_point x WHERE x.point_code = p.point_code);

INSERT INTO mch_role (tenant_no, entity_no, role_code, name, builtin, created_by, updated_by)
SELECT 'MAIN', '*', r.role_code, r.name, 1, 'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM (SELECT 'OWNER' AS role_code, '老板' AS name
        UNION ALL SELECT 'MANAGER' AS role_code, '店长' AS name
        UNION ALL SELECT 'CLERK' AS role_code, '店员' AS name
        UNION ALL SELECT 'PICKER' AS role_code, '理货员' AS name
        UNION ALL SELECT 'COURIER' AS role_code, '配送员' AS name
        UNION ALL SELECT 'CS' AS role_code, '客服' AS name) r
 WHERE NOT EXISTS (SELECT 1 FROM mch_role x WHERE x.tenant_no = 'MAIN' AND x.entity_no = '*' AND x.role_code = r.role_code);

-- 只补「整个角色一个码都没有」的预置角色：已有码的角色可能被运营改过（PUT /ops/biz-role/points），不覆盖
INSERT INTO mch_role_point (tenant_no, entity_no, role_code, perm_code, granted_at, created_by, updated_by)
SELECT 'MAIN', '*', p.role_code, p.perm_code, NOW(3), 'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM (SELECT 'OWNER' AS role_code, '*' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:receive' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:verify' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:ship' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:order:view' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:stock' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:goods' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:campaign' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:review' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:aftersale' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:customer' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:store' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'mch:pay:order:view' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'mch:pay:collect' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'mch:pay:offline:record' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'mch:pay:offline:manage' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:booking:view' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:booking:manage' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:read' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:submit' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:reprint' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:extra' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:device' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:config' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:resolve' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:simulate' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:print:export' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:invoice:read' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:invoice:issue' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:invoice:void' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:invoice:setup' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:order:create' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:order:reprice' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:invoice:tax-override' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:receive' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:verify' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:ship' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:order:view' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:stock' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'mch:pay:order:view' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'mch:pay:offline:record' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:booking:view' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:print:read' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:print:submit' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:print:reprint' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:print:simulate' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:print:export' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:invoice:read' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:invoice:issue' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'biz:order:create' AS perm_code
        UNION ALL SELECT 'PICKER' AS role_code, 'biz:receive' AS perm_code
        UNION ALL SELECT 'PICKER' AS role_code, 'biz:stock' AS perm_code
        UNION ALL SELECT 'COURIER' AS role_code, 'biz:ship' AS perm_code
        UNION ALL SELECT 'COURIER' AS role_code, 'biz:order:view' AS perm_code
        UNION ALL SELECT 'CS' AS role_code, 'biz:review' AS perm_code
        UNION ALL SELECT 'CS' AS role_code, 'biz:aftersale' AS perm_code
        UNION ALL SELECT 'CS' AS role_code, 'biz:order:view' AS perm_code) p
 WHERE NOT EXISTS (SELECT 1 FROM mch_role_point x WHERE x.entity_no = '*' AND x.role_code = p.role_code);


COMMIT;
SELECT 'seeded' AS result;
