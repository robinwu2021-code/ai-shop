-- 「前台接待」模板补齐到店、结账、收款要的权限（TDD-美业核心流程补齐）。库：n_base，MySQL 9，V7 之后执行一次。
-- 美业先付清才能开工，前台只有预约权限走不完：
--   biz:customer            清单上看得到顾客，能开服务单
--   biz:order:view          看订单与金额，结账要
--   trade:checkout:prepare  结账送审
--   mch:pay:collect         刷卡、扫码、付款链接
--   pay:cash:receive        收现金
--   pos:shift:own           开班、交自己的班，收现金的人都有
-- 不给退款、改价和看别人的班次。
-- 模板仍是草稿，发布由运营端决定；运营端已改过或发布过的不动，整份重跑不改变结果。

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT t.tenant_no,t.template_code,1,v.perm
FROM mch_role_template t
JOIN (SELECT 'biz:customer' AS perm
      UNION ALL SELECT 'biz:order:view'
      UNION ALL SELECT 'trade:checkout:prepare'
      UNION ALL SELECT 'mch:pay:collect'
      UNION ALL SELECT 'pay:cash:receive'
      UNION ALL SELECT 'pos:shift:own') v
WHERE t.tenant_no='MAIN' AND t.template_code='RECEPTIONIST' AND t.updated_by='SYS:V7'
  AND t.published_rev IS NULL AND t.draft_rev=1
  AND NOT EXISTS (SELECT 1 FROM mch_role_template_point p
                  WHERE p.tenant_no=t.tenant_no AND p.template_code=t.template_code AND p.rev=1
                    AND p.perm_code=v.perm);
