-- 测试库的补充种子。**只在测试里执行**，不进任何迁移。
-- 每条都要能重复执行（SchemaSeedReplayTest 会跑两遍）：加列加约束写 IF NOT EXISTS，转 MySQL 版时由生成器去掉。
--
-- 为什么需要它：S4 让下单走网关之后，通道解析取的是
-- 「运营开着的 ∩ 网关有实现的」。而测试库里：
--   · WECHAT / ALIPAY 是 enabled=1，但它们的网关要凭证，没装配；
--   · TEST 的网关总是装配，而它 enabled=0（默认关是刻意的，
--     不能让一条假通道出现在生产的真实渠道列表里）。
-- 两边一交，候选集是空的 —— 30 个走支付链路的场景测试全红。
--
-- 所以测试库把 TEST 开起来。**这不是把生产的默认值改掉**，
-- 而是给测试环境配一个「有实现的通道」——
-- 正如生产环境将来会配真通道的凭证。
UPDATE sys_pay_channel SET enabled = 1 WHERE pay_channel = 'TEST';

-- ── V295 的回填结果（通道 × 市场）──────────────────────────────────
--
-- **为什么要在这里手写一遍**：schema-test.sql 的生成器<b>刻意丢掉
-- INSERT … SELECT</b>（它的注释写着「那是数据回填，不是种子」）。
-- 于是 V295 的回填在 H2 里根本不执行，sys_pay_channel_market 是空的。
--
-- 而空表恰好命中「无行 = 不限市场」这条语义 —— 所有断言照样绿，
-- <b>而绿的原因是「谁都不受限」，不是「回填对了」</b>。
-- 这种假绿最难发现：判据本身没测到要测的那件事。
--
-- 下面这两行是**生产库当场查出来的回填结果**（2026-09-02）：
--   WECHAT ["CN"] · ALIPAY ["CN"] · TEST NULL（不限市场，V288 刻意留空）
-- 回填逻辑一改，这里对不上就该有用例变红。
INSERT IGNORE INTO sys_pay_channel_market
    (pay_channel, market, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted)
VALUES
    ('WECHAT', 'CN', 'MAIN', '2026-09-02 00:00:00', 'SYSTEM', '2026-09-02 00:00:00', 'SYSTEM', 0, 0),
    ('ALIPAY', 'CN', 'MAIN', '2026-09-02 00:00:00', 'SYSTEM', '2026-09-02 00:00:00', 'SYSTEM', 0, 0);

-- 平台标准品种子：schema-test.sql 写在旧表 prd_spu_std，商品代码读门店交易库的 prd_standard_goods
-- （TDD-商品领域迁到门店交易库 批次 1，列完全一致）。旧表随 schema-test.sql 退场时，种子直接改写进新表、删掉这段。
INSERT INTO prd_standard_goods
    (std_no, category_no, title, title_i18n, subtitle, cover, images, spec_groups, keywords,
     status, ref_count, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted)
SELECT std_no, category_no, title, title_i18n, subtitle, cover, images, spec_groups, keywords,
       status, ref_count, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted
FROM prd_spu_std s
WHERE NOT EXISTS (SELECT 1 FROM prd_standard_goods g WHERE g.std_no = s.std_no);

-- 类目规格种子：schema-test.sql 写在旧表 prd_category_spec / prd_category_spec_value，
-- 商品代码读门店交易库的 prd_spec_usage（TDD-商品领域迁到门店交易库 批次 2-d）：
-- 类目绑定 = scope_type CATEGORY 的维度级行（value_no 空串），取值子集 = 同范围的取值级行。
-- 旧表随 schema-test.sql 退场时，种子直接改写进新表、删掉这段。
INSERT INTO prd_spec_usage
    (tenant_no, scope_type, scope_ref, dim_no, usage_type, is_primary, required, sort, status,
     value_no, created_at, created_by, updated_at, updated_by, version, deleted)
SELECT tenant_no, 'CATEGORY', category_no, dim_no, usage_type, is_primary, required, sort, status,
       '', created_at, created_by, updated_at, updated_by, version, deleted
FROM prd_category_spec c
WHERE NOT EXISTS (SELECT 1 FROM prd_spec_usage u WHERE u.scope_type = 'CATEGORY'
                  AND u.scope_ref = c.category_no AND u.dim_no = c.dim_no AND u.value_no = '');
INSERT INTO prd_spec_usage
    (tenant_no, scope_type, scope_ref, dim_no, sort, status, value_no, label_override,
     created_at, created_by, updated_at, updated_by, version, deleted)
SELECT tenant_no, 'CATEGORY', category_no, dim_no, sort, 'ACTIVE', value_no, label_override,
       created_at, created_by, updated_at, updated_by, version, deleted
FROM prd_category_spec_value v
WHERE NOT EXISTS (SELECT 1 FROM prd_spec_usage u WHERE u.scope_type = 'CATEGORY'
                  AND u.scope_ref = v.category_no AND u.dim_no = v.dim_no AND u.value_no = v.value_no);

-- 品类推荐种子（批次 2-e，原平台规格模板的品类兜底）：直接按门店交易库的形状写，不再从旧表 prd_spec_template 复制。
-- 每条推荐指向规格库已有的维度，叫法不同的记在 label_override（生鲜的「约1斤」就是规格库的 500g）。
-- 旧表里普通品类那条叫「规格」，规格库禁止这类万能词作维度名，这里就是件数维度 SD_COUNT（规格库里叫「数量」）。
-- 旧表的 16 条类目级模板不再搬：类目选定后只用规格库的类目绑定，那 16 条早已读不到。
INSERT IGNORE INTO prd_spec_usage (scope_type, scope_ref, dim_no, value_no, label_override, sort, status)
VALUES
    ('CATEGORY_TYPE', 'FRESH', 'SD_WEIGHT', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_WEIGHT', 'SV_WEIGHT_W500G', '约1斤', 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_WEIGHT', 'SV_WEIGHT_W1KG', '约2斤', 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_WEIGHT', 'SV_WEIGHT_W2500G', '约5斤', 30, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_WEIGHT', 'SV_WEIGHT_W5KG', '约10斤', 40, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_PACK', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_PACK', 'SV_PACK_PBULK', NULL, 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_PACK', 'SV_PACK_PBAG', NULL, 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_PACK', 'SV_PACK_PBOX', NULL, 30, 'ACTIVE'),
    ('CATEGORY_TYPE', 'FRESH', 'SD_PACK', 'SV_PACK_PGIFT', '礼盒', 40, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_COUNT', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_COUNT', 'SV_COUNT_C1', NULL, 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_COUNT', 'SV_COUNT_C2', NULL, 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_COUNT', 'SV_COUNT_C5', NULL, 30, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_COUNT', 'SV_COUNT_CCASE', NULL, 40, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_PACK', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_PACK', 'SV_PACK_PBAG', NULL, 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_PACK', 'SV_PACK_PBOTTLE', NULL, 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_PACK', 'SV_PACK_PBOX', NULL, 30, 'ACTIVE'),
    ('CATEGORY_TYPE', 'NORMAL', 'SD_PACK', 'SV_PACK_PCAN', NULL, 40, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_DURATION', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_DURATION', 'SV_DURATION_D30', NULL, 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_DURATION', 'SV_DURATION_D60', NULL, 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_DURATION', 'SV_DURATION_D90', NULL, 30, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_DURATION', 'SV_DURATION_D120', NULL, 40, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_HEADCOUNT', '', NULL, 0, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_HEADCOUNT', 'SV_HEADCOUNT_H1', NULL, 10, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_HEADCOUNT', 'SV_HEADCOUNT_H2', NULL, 20, 'ACTIVE'),
    ('CATEGORY_TYPE', 'SERVICE', 'SD_HEADCOUNT', 'SV_HEADCOUNT_H3', NULL, 30, 'ACTIVE');

-- TDD-B端角色授权单一真源：与 deploy/ume/n-base-four-domains/02-migrate.sql 的约束同步（平台测试建表生成器不建 CHECK）。
-- 授权表一行要么是角色、要么是权限码；sys_role / sys_role_point 只管运营端，不许出现 BIZ 行。
ALTER TABLE mch_grant ADD CONSTRAINT IF NOT EXISTS ck_grant_kind CHECK ((grant_kind = 'ROLE' AND permission_code = '') OR (grant_kind = 'PERMISSION' AND role_code = ''));
ALTER TABLE sys_role ADD CONSTRAINT IF NOT EXISTS ck_sys_role_not_biz CHECK (end_code <> 'BIZ');
ALTER TABLE sys_role_point ADD CONSTRAINT IF NOT EXISTS ck_sys_role_point_not_biz CHECK (end_code <> 'BIZ');

-- 会员营销库 V3：到期提醒的进度（平台迁移里没有，只在 db/n_member）
ALTER TABLE ent_instance ADD COLUMN IF NOT EXISTS expiry_reminded_days INT DEFAULT NULL;
ALTER TABLE ent_instance ADD COLUMN IF NOT EXISTS expiry_remind_batch VARCHAR(32) DEFAULT NULL;

-- B 端可勾的权限码登记为功能点（/biz/role-perms 的来源）；生产同一份在 deploy/ume/n-base-four-domains/05-seed-biz-roles.sql。
INSERT INTO sys_function (function_code, name, end_code, icon, href, sort, enabled, tenant_no, created_at, updated_at)
SELECT 'BIZ_ROLE_PERMS', 'B 端角色权限点', 'BIZ', NULL, NULL, 0, 1, 'MAIN', NOW(), NOW() FROM (SELECT 1 AS x) d
 WHERE NOT EXISTS (SELECT 1 FROM sys_function f WHERE f.end_code = 'BIZ' AND f.function_code = 'BIZ_ROLE_PERMS');

INSERT INTO sys_function_point (point_code, function_code, name, perm_code, backend_status, ui_ready, point_type, sort,
                                tenant_no, created_at, updated_at)
SELECT p.point_code, 'BIZ_ROLE_PERMS', p.name, p.point_code, 'IMPLEMENTED', p.ui_ready, 'ACTION', p.sort, 'MAIN', NOW(), NOW()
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
        UNION ALL SELECT 'biz:finance' AS point_code, '结算账单与收款进件' AS name, 1 AS ui_ready, 670 AS sort
        UNION ALL SELECT 'pos:shift:own' AS point_code, '开班、交自己的班' AS name, 1 AS ui_ready, 680 AS sort
        UNION ALL SELECT 'pos:shift:others' AS point_code, '看别人的班次' AS name, 1 AS ui_ready, 690 AS sort
        UNION ALL SELECT 'pos:shift:dayend' AS point_code, '日结' AS name, 1 AS ui_ready, 700 AS sort
        UNION ALL SELECT 'pos:cash:drawer' AS point_code, '开钱箱（不收款）' AS name, 1 AS ui_ready, 710 AS sort
        UNION ALL SELECT 'pos:cash:out' AS point_code, '从钱箱取出现金、现金进出' AS name, 1 AS ui_ready, 720 AS sort
        UNION ALL SELECT 'pos:refund:noreceipt' AS point_code, '无单据退货' AS name, 1 AS ui_ready, 730 AS sort
        UNION ALL SELECT 'pos:dine:void' AS point_code, '退菜（餐饮）' AS name, 1 AS ui_ready, 740 AS sort
        UNION ALL SELECT 'pos:dine:gift' AS point_code, '赠送（餐饮）' AS name, 1 AS ui_ready, 750 AS sort
        UNION ALL SELECT 'pos:dine:merge' AS point_code, '并台拆单（餐饮）' AS name, 1 AS ui_ready, 760 AS sort
        UNION ALL SELECT 'pos:terminal:activate' AS point_code, '启用刷卡终端' AS name, 1 AS ui_ready, 770 AS sort
        UNION ALL SELECT 'pos:device' AS point_code, '装置管理' AS name, 1 AS ui_ready, 780 AS sort
        UNION ALL SELECT 'pos:device:update' AS point_code, '装置软件更新' AS name, 1 AS ui_ready, 790 AS sort
        UNION ALL SELECT 'pos:offline:large' AS point_code, '离线大额收款' AS name, 1 AS ui_ready, 800 AS sort
        UNION ALL SELECT 'biz:staff:pwd-reset' AS point_code, '重发员工临时密码' AS name, 1 AS ui_ready, 810 AS sort) p
 WHERE NOT EXISTS (SELECT 1 FROM sys_function_point x WHERE x.point_code = p.point_code);

-- 交易设计表（n_trade_full）：旧库设置已从代码里清掉（TDD-交易域旧库配置清理 C2），门店单、活动事实、
-- 线下收款、退款只走设计表。测试库仍由旧主库迁移链生成（还有 Mapper 在用旧表，C4 前不能整体换），
-- 这里按 docs/technical/design/schema/ddl/05-n_trade.sql 补上设计表与设计列；旧列保留，补的列可空。
CREATE TABLE IF NOT EXISTS ord_payment
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    record_no varchar(32) DEFAULT NULL,
    entity_no varchar(32) DEFAULT NULL,
    store_no varchar(32) DEFAULT NULL,
    amount_minor bigint NOT NULL DEFAULT 0,
    currency char(3) DEFAULT NULL,
    method varchar(16) DEFAULT NULL,
    pay_group_no varchar(32) DEFAULT NULL,
    biz_type varchar(16) DEFAULT NULL,
    biz_no varchar(64) DEFAULT NULL,
    store_order_no varchar(32) DEFAULT NULL,
    source varchar(16) DEFAULT NULL,
    purpose varchar(16) DEFAULT NULL,
    note varchar(400) DEFAULT NULL,
    received_at datetime(3) DEFAULT NULL,
    status varchar(10) DEFAULT NULL,
    corrected tinyint NOT NULL DEFAULT 0,
    corrects_record_no varchar(32) DEFAULT NULL,
    recorded_by varchar(32) DEFAULT NULL,
    cash_shift_no varchar(32) DEFAULT NULL,
    pay_order_no varchar(64) DEFAULT NULL,
    pay_channel varchar(32) DEFAULT NULL,
    trade_no varchar(128) DEFAULT NULL,
    connection_no varchar(32) DEFAULT NULL,
    redemption_no varchar(32) DEFAULT NULL,
    quantity decimal(20,6) NOT NULL DEFAULT 0,
    unit varchar(32) DEFAULT NULL,
    reversal_no varchar(32) DEFAULT NULL,
    external_receipt_ref varchar(256) DEFAULT NULL,
    property_no varchar(32) DEFAULT NULL,
    room_ref varchar(64) DEFAULT NULL,
    external_ref varchar(64) DEFAULT NULL,
    split_share_no varchar(32) DEFAULT NULL,
    exception_reason varchar(32) DEFAULT NULL,
    refund_no varchar(32) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    request_key varchar(64) DEFAULT NULL,
    offline_request_hash char(64) DEFAULT NULL,
    offline_history TEXT NULL,
    pay_entry varchar(32) DEFAULT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ord_payment_offline_record_no UNIQUE (tenant_no,record_no),
    CONSTRAINT uk_ord_payment_entity_no_source_request_key UNIQUE (entity_no,source,request_key),
    CONSTRAINT uk_ord_payment_pay_order_no UNIQUE (pay_order_no,store_order_no),
    CONSTRAINT uk_ord_payment_redemption_n UNIQUE (redemption_no),
    CONSTRAINT uk_ord_payment_reversal_no UNIQUE (reversal_no)
);
CREATE TABLE IF NOT EXISTS ord_terminal_payment
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    attempt_no varchar(32) NOT NULL,
    entity_no varchar(32) NOT NULL,
    store_no varchar(32) NOT NULL,
    pay_group_no varchar(32) DEFAULT NULL,
    store_order_no varchar(32) NOT NULL,
    terminal_no varchar(64) DEFAULT NULL,
    entry varchar(24) NOT NULL,
    present_as varchar(8) DEFAULT NULL,
    pay_order_no varchar(100) DEFAULT NULL,
    amount_minor bigint NOT NULL,
    currency char(3) NOT NULL,
    product_code varchar(32) DEFAULT NULL,
    status varchar(12) NOT NULL,
    active_key varchar(32) GENERATED ALWAYS AS (CASE WHEN status IN ('CREATING','PENDING','UNKNOWN','CLOSING') THEN store_order_no END),
    idem_key varchar(64) NOT NULL,
    request_sha256 char(64) NOT NULL,
    expire_at datetime(3) NOT NULL,
    paid_minor bigint DEFAULT NULL,
    pay_channel varchar(32) DEFAULT NULL,
    payment_method varchar(16) DEFAULT NULL,
    channel_trade_no varchar(128) DEFAULT NULL,
    card_brand varchar(16) DEFAULT NULL,
    card_masked varchar(24) DEFAULT NULL,
    entry_mode varchar(16) DEFAULT NULL,
    auth_code varchar(16) DEFAULT NULL,
    card_source varchar(8) DEFAULT NULL,
    paid_at datetime(3) DEFAULT NULL,
    refunded_minor bigint NOT NULL DEFAULT 0,
    fail_code varchar(48) DEFAULT NULL,
    last_event_id varchar(96) DEFAULT NULL,
    operator_no varchar(64) DEFAULT NULL,
    settled_at datetime(3) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_otp_attempt UNIQUE (tenant_no,attempt_no),
    CONSTRAINT uk_otp_idem UNIQUE (tenant_no,store_no,idem_key),
    CONSTRAINT uk_otp_active UNIQUE (tenant_no,active_key),
    CONSTRAINT uk_otp_pay_order UNIQUE (tenant_no,pay_order_no)
);
-- 门店订单分帐（餐饮点餐 M9 步骤 6，n_trade V6）
CREATE TABLE IF NOT EXISTS ord_split_plan
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    entity_no varchar(32) DEFAULT NULL,
    store_no varchar(32) DEFAULT NULL,
    check_no varchar(32) DEFAULT NULL,
    store_order_no varchar(32) DEFAULT NULL,
    active_store_order_no varchar(32) GENERATED ALWAYS AS (CASE WHEN status = 'CONFIRMED' THEN store_order_no END),
    plan_no varchar(32) NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'DRAFT',
    mode varchar(10) NOT NULL,
    currency char(3) NOT NULL,
    original_amount_minor bigint NOT NULL,
    source_hash char(64) NOT NULL,
    plan_hash char(64) NOT NULL,
    source_snapshot json NOT NULL,
    division_snapshot json NOT NULL,
    definition_snapshot json NOT NULL,
    reason varchar(255) NOT NULL,
    confirmed_by varchar(64) DEFAULT NULL,
    cancelled_by varchar(64) DEFAULT NULL,
    cancellation_reason varchar(255) DEFAULT NULL,
    effective_amount_minor bigint DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_food_share_plan UNIQUE (plan_no),
    CONSTRAINT uk_split_plan_active UNIQUE (tenant_no, active_store_order_no),
    CONSTRAINT ck_split_plan_owner CHECK (check_no IS NOT NULL OR store_order_no IS NOT NULL)
);
CREATE TABLE IF NOT EXISTS ord_split_share
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    entity_no varchar(32) DEFAULT NULL,
    store_no varchar(32) DEFAULT NULL,
    share_no varchar(32) NOT NULL,
    plan_no varchar(32) DEFAULT NULL,
    check_no varchar(32) DEFAULT NULL,
    seq int NOT NULL,
    payer_label varchar(64) DEFAULT NULL,
    attendee_no varchar(32) DEFAULT NULL,
    user_no varchar(32) DEFAULT NULL,
    currency char(3) NOT NULL,
    due_minor bigint NOT NULL,
    paid_minor bigint NOT NULL DEFAULT 0,
    status varchar(10) NOT NULL DEFAULT 'UNPAID',
    record_no varchar(32) DEFAULT NULL,
    line_refs json DEFAULT NULL,
    paid_at datetime(3) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ord_split_share_share_no UNIQUE (share_no)
);
CREATE TABLE IF NOT EXISTS ord_terminal_refund
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    refund_attempt_no varchar(32) NOT NULL,
    entity_no varchar(32) NOT NULL,
    store_no varchar(32) NOT NULL,
    pay_group_no varchar(32) DEFAULT NULL,
    store_order_no varchar(32) NOT NULL,
    payment_attempt_no varchar(32) NOT NULL,
    pay_order_no varchar(100) NOT NULL,
    refund_no varchar(64) DEFAULT NULL,
    kind_requested varchar(8) NOT NULL,
    kind varchar(8) DEFAULT NULL,
    need_card tinyint DEFAULT NULL,
    amount_minor bigint NOT NULL,
    currency char(3) NOT NULL,
    reason varchar(128) DEFAULT NULL,
    status varchar(12) NOT NULL,
    operator_no varchar(32) NOT NULL,
    approver_no varchar(32) DEFAULT NULL,
    grant_no varchar(32) DEFAULT NULL,
    idem_key varchar(64) NOT NULL,
    request_sha256 char(64) NOT NULL,
    expire_at datetime(3) DEFAULT NULL,
    fail_code varchar(48) DEFAULT NULL,
    settled_at datetime(3) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_otr_attempt UNIQUE (tenant_no,refund_attempt_no),
    CONSTRAINT uk_otr_idem UNIQUE (tenant_no,store_no,idem_key),
    CONSTRAINT uk_otr_refund UNIQUE (tenant_no,refund_no)
);
CREATE TABLE IF NOT EXISTS ord_fulfillment
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) DEFAULT NULL,
    fulfillment_no varchar(32) DEFAULT NULL,
    entity_no varchar(32) DEFAULT NULL,
    store_no varchar(32) DEFAULT NULL,
    pay_group_no varchar(32) DEFAULT NULL,
    store_order_no varchar(32) DEFAULT NULL,
    source_system varchar(32) DEFAULT NULL,
    source_type varchar(32) DEFAULT NULL,
    source_no varchar(32) DEFAULT NULL,
    source_version bigint DEFAULT NULL,
    actor_no varchar(64) DEFAULT NULL,
    verify_code_hash char(64) DEFAULT NULL,
    status varchar(10) DEFAULT NULL,
    inventory_receipt_json longtext NULL,
    error_code varchar(32) DEFAULT NULL,
    fulfillment_kind varchar(32) DEFAULT NULL,
    command_snapshot TEXT NULL,
    external_fulfillment_ref varchar(128) DEFAULT NULL,
    stage varchar(24) DEFAULT NULL,
    rider_ref varchar(256) DEFAULT NULL,
    express_company varchar(32) DEFAULT NULL,
    express_no varchar(32) DEFAULT NULL,
    pickup_no varchar(32) DEFAULT NULL,
    pickup_name varchar(128) DEFAULT NULL,
    pickup_address varchar(255) DEFAULT NULL,
    pickup_time_slot varchar(32) DEFAULT NULL,
    arrived_at datetime(3) DEFAULT NULL,
    verify_type varchar(16) DEFAULT NULL,
    verified_by varchar(32) DEFAULT NULL,
    delivered_at datetime(3) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    evidence_json TEXT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ord_fulfillment_industry_fulfillment_no UNIQUE (fulfillment_no)
);
CREATE TABLE IF NOT EXISTS ord_fulfillment_unit
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) DEFAULT NULL,
    unit_no varchar(32) DEFAULT NULL,
    entity_no varchar(32) DEFAULT NULL,
    store_no varchar(32) DEFAULT NULL,
    caller varchar(16) DEFAULT NULL,
    source_operation_no varchar(32) DEFAULT NULL,
    pay_group_no varchar(32) DEFAULT NULL,
    store_order_no varchar(32) DEFAULT NULL,
    source_line_no varchar(40) DEFAULT NULL,
    order_item_id bigint DEFAULT NULL,
    unit_ordinal int DEFAULT NULL,
    ordered_units int NOT NULL DEFAULT 0,
    quantity int NOT NULL DEFAULT 0,
    uom varchar(8) DEFAULT NULL,
    task_no varchar(32) DEFAULT NULL,
    work_order_no varchar(32) DEFAULT NULL,
    binding_no varchar(32) DEFAULT NULL,
    binding_revision bigint DEFAULT NULL,
    state varchar(10) DEFAULT NULL,
    current_execution_no varchar(32) DEFAULT NULL,
    attempt_no int DEFAULT NULL,
    source_kind varchar(32) DEFAULT NULL,
    source_component_ref varchar(64) DEFAULT NULL,
    sku_no varchar(32) DEFAULT NULL,
    definition_version_no varchar(32) DEFAULT NULL,
    appointment_item_no varchar(32) DEFAULT NULL,
    done_qty decimal(18,6) NOT NULL DEFAULT 0,
    voided_qty decimal(18,6) NOT NULL DEFAULT 0,
    started_at datetime(3) DEFAULT NULL,
    finished_at datetime(3) DEFAULT NULL,
    execution_snapshot TEXT NULL,
    failure_code varchar(32) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_seu_source_unit UNIQUE (tenant_no,source_line_no,unit_ordinal),
    CONSTRAINT uk_seu_task UNIQUE (tenant_no,entity_no,caller,task_no),
    CONSTRAINT uk_seu_unit UNIQUE (tenant_no,unit_no)
);
CREATE TABLE IF NOT EXISTS ord_pricing_definition
(
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
    template_no varchar(32) NOT NULL,
    version_no bigint NOT NULL,
    revision_no varchar(32) NOT NULL,
    status varchar(10) NOT NULL,
    active_flag tinyint GENERATED ALWAYS AS (CASE WHEN status = 'ACTIVE' AND deleted = 0 THEN 1 END),
    effective_from datetime(3) DEFAULT NULL,
    effective_to datetime(3) DEFAULT NULL,
    definition_kind varchar(24) NOT NULL,
    scope_type varchar(16) NOT NULL,
    industry_code varchar(32) NOT NULL DEFAULT '',
    entity_no varchar(32) NOT NULL DEFAULT '',
    store_no varchar(32) NOT NULL DEFAULT '',
    template_code varchar(64) NOT NULL DEFAULT '',
    name varchar(128) DEFAULT NULL,
    base_definition_no varchar(32) DEFAULT NULL,
    base_version_no bigint DEFAULT NULL,
    content TEXT NOT NULL,
    schema_version int DEFAULT NULL,
    engine_spec_version varchar(64) DEFAULT NULL,
    rule_catalog_version varchar(64) DEFAULT NULL,
    currency char(3) DEFAULT NULL,
    is_default tinyint DEFAULT NULL,
    previous_version_no bigint DEFAULT NULL,
    rollback_from_version_no bigint DEFAULT NULL,
    seed_version varchar(64) DEFAULT NULL,
    published_at datetime(3) DEFAULT NULL,
    published_by varchar(32) DEFAULT NULL,
    publish_reason varchar(256) DEFAULT NULL,
    deleted tinyint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by varchar(64) DEFAULT NULL,
    updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by varchar(64) DEFAULT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_ord_pricing_definition_version UNIQUE (tenant_no,template_no,version_no),
    CONSTRAINT uk_ord_pricing_definition_revision UNIQUE (tenant_no,revision_no),
    CONSTRAINT uk_ord_pricing_definition_scope UNIQUE (tenant_no,definition_kind,industry_code,entity_no,store_no,template_code,version_no),
    CONSTRAINT uk_ord_pricing_definition_active UNIQUE (tenant_no,definition_kind,industry_code,entity_no,store_no,template_code,active_flag)
);
ALTER TABLE ord_pay_group ADD COLUMN IF NOT EXISTS visit_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_pay_group ADD COLUMN IF NOT EXISTS payable_sealed_at bigint DEFAULT NULL;
ALTER TABLE ord_pay_group ADD COLUMN IF NOT EXISTS replaces_pay_group_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS order_kind varchar(16) NOT NULL DEFAULT 'NORMAL';
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS source_system varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS channel_order_no varchar(64) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS external_revision varchar(128) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS external_receipt_ref varchar(256) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS visit_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS business_date date DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS pay_mode varchar(16) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS scheduled_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS cart_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS quote_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS operator_no varchar(64) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS accepted_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS service_date date DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS cancel_reason varchar(100) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS inventory_owner varchar(32) DEFAULT NULL;
ALTER TABLE ord_store_order ADD COLUMN IF NOT EXISTS store_remark varchar(255) DEFAULT NULL;
ALTER TABLE ord_item ADD COLUMN IF NOT EXISTS line_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_item ADD COLUMN IF NOT EXISTS client_line_ref varchar(64) DEFAULT NULL;
ALTER TABLE ord_item ADD COLUMN IF NOT EXISTS external_line_ref varchar(128) DEFAULT NULL;
ALTER TABLE ord_item ADD COLUMN IF NOT EXISTS parent_external_line_ref varchar(128) DEFAULT NULL;
ALTER TABLE ord_item ADD COLUMN IF NOT EXISTS industry_ext TEXT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS merchant_receivable_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS customer_payable_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS external_receipt_ref varchar(256) DEFAULT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS caller varchar(16) DEFAULT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS operation_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS confirmation_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS confirmed_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_price_quote ADD COLUMN IF NOT EXISTS confirmed_by varchar(64) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS pay_group_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS store_order_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS currency char(3) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS points bigint DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS status varchar(10) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS authorization_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS user_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS authorized_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS decided_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS reason_code varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS reason varchar(255) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS actor_no varchar(64) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS review_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS review_status varchar(10) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS fee_scope_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS expires_at datetime(3) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS bearer_entity_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_price_quote_allocation ADD COLUMN IF NOT EXISTS benefit_name varchar(128) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS store_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS check_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS reason_kind varchar(16) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS pickup_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS actor_no varchar(64) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS review_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS kitchen_status varchar(10) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS refund_status varchar(10) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS currency varchar(8) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS origin_payment_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS return_coupon tinyint(1) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS receivable_delta_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS net_delta_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS tax_delta_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS replacement_store_order_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS channel_order_no varchar(64) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS external_case_ref varchar(128) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS external_state varchar(64) DEFAULT NULL;
ALTER TABLE ord_after_sale ADD COLUMN IF NOT EXISTS connection_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS component_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS quantity decimal(24,6) NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS unit varchar(16) DEFAULT NULL;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS line_kind varchar(16) DEFAULT NULL;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS disposition varchar(16) DEFAULT NULL;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS receivable_reduction_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS net_reduction_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS tax_reduction_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS fee_adjust_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS refund_ceiling_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_after_sale_item ADD COLUMN IF NOT EXISTS external_line_ref varchar(128) DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS tenant_no varchar(32) NOT NULL DEFAULT 'MAIN';
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS after_sale_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS store_order_no varchar(32) DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS currency varchar(8) DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS amount_minor bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS quantity decimal(20,6) NOT NULL DEFAULT 0;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS result_json mediumtext NULL;
-- 正式库是 int；H2 按它推断同一算式里毫秒参数的类型，int 会溢出
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS attempt_count bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS last_attempt_at bigint DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS finished_at bigint DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS deleted tinyint NOT NULL DEFAULT 0;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS created_by varchar(64) DEFAULT NULL;
ALTER TABLE ord_refund_obligation ADD COLUMN IF NOT EXISTS updated_by varchar(64) DEFAULT NULL;
ALTER TABLE ord_store_order MODIFY COLUMN pay_group_no varchar(64) NULL;
ALTER TABLE ord_item MODIFY COLUMN pay_group_no varchar(64) NULL;
ALTER TABLE ord_after_sale MODIFY COLUMN pay_group_no varchar(64) NULL;
ALTER TABLE ord_after_sale MODIFY COLUMN user_no varchar(32) NULL;
ALTER TABLE ord_pay_group MODIFY COLUMN status varchar(24) NOT NULL DEFAULT 'WAIT_PAY';
ALTER TABLE ord_store_order MODIFY COLUMN status varchar(24) NOT NULL DEFAULT 'WAIT_PAY';
ALTER TABLE ord_price_quote MODIFY COLUMN request_hash CHAR(64) NULL;
ALTER TABLE ord_price_quote MODIFY COLUMN facts_hash CHAR(64) NULL;
-- 会员营销库 V2：自动打标签的沉睡天数
ALTER TABLE mbr_tag ADD COLUMN IF NOT EXISTS auto_idle_days int DEFAULT NULL;
-- 会员营销库 V5：品牌、门店范围并进会员表，同一人在同一范围一行；范围行没有主体号与来源
UPDATE mbr_member SET scope_no = entity_no WHERE scope_no IS NULL;
ALTER TABLE mbr_member MODIFY COLUMN scope_no varchar(64) NOT NULL;
ALTER TABLE mbr_member MODIFY COLUMN entity_no varchar(64) NULL;
ALTER TABLE mbr_member MODIFY COLUMN source varchar(16) NULL;
ALTER TABLE mbr_member DROP CONSTRAINT IF EXISTS uk_mbr_member_person;
ALTER TABLE mbr_member ADD CONSTRAINT IF NOT EXISTS uk_mbr_member_scope_person UNIQUE (tenant_no, scope_type, scope_no, person_no);
ALTER TABLE mbr_member ADD CONSTRAINT IF NOT EXISTS ck_mbr_member_scope CHECK ((scope_type = 'ENTITY' AND entity_no IS NOT NULL AND entity_no = scope_no) OR (scope_type <> 'ENTITY' AND entity_no IS NULL));
-- 会员营销库 V8：平台补贴明细（平台迁移里没有，只在 db/n_member）
CREATE TABLE IF NOT EXISTS pmt_platform_subsidy (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  entry_no varchar(64) NOT NULL,
  entry_kind varchar(16) NOT NULL,
  store_order_no varchar(64) NOT NULL,
  pay_group_no varchar(64) DEFAULT NULL,
  entity_no varchar(32) NOT NULL,
  store_no varchar(32) DEFAULT NULL,
  source_type varchar(16) NOT NULL,
  source_no varchar(32) NOT NULL DEFAULT '',
  seq_no int NOT NULL,
  title varchar(100) DEFAULT NULL,
  refund_no varchar(64) DEFAULT NULL,
  subsidy_amount bigint NOT NULL,
  currency varchar(8) DEFAULT NULL,
  occurred_at datetime(3) NOT NULL,
  status varchar(10) NOT NULL,
  sent_at datetime(3) DEFAULT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by varchar(32) DEFAULT NULL,
  updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_subsidy_entry UNIQUE (tenant_no, entry_no),
  CONSTRAINT uk_subsidy_order_source UNIQUE (tenant_no, store_order_no, source_type, source_no, seq_no)
);
-- 会员营销库 V11：储值账本。schema-test.sql 里是支付侧的旧结构（没有代码再读写），换成新的
DROP TABLE IF EXISTS sv_account;
CREATE TABLE IF NOT EXISTS sv_account (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  account_no varchar(64) NOT NULL,
  customer_no varchar(64) NOT NULL,
  entity_no varchar(64) NOT NULL,
  store_no varchar(64) NOT NULL,
  currency varchar(8) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'ACTIVE',
  principal_amount bigint NOT NULL DEFAULT 0,
  bonus_amount bigint NOT NULL DEFAULT 0,
  held_principal_amount bigint NOT NULL DEFAULT 0,
  held_bonus_amount bigint NOT NULL DEFAULT 0,
  account_seq bigint NOT NULL DEFAULT 0,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_account UNIQUE (tenant_no, account_no),
  CONSTRAINT uk_sv_account_owner UNIQUE (tenant_no, customer_no, entity_no, store_no, currency)
);

DROP TABLE IF EXISTS sv_lot;
CREATE TABLE IF NOT EXISTS sv_lot (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  lot_no varchar(64) NOT NULL,
  account_no varchar(64) NOT NULL,
  recharge_no varchar(64) NOT NULL,
  plan_no varchar(64) DEFAULT NULL,
  origin_principal_amount bigint NOT NULL DEFAULT 0,
  origin_bonus_amount bigint NOT NULL DEFAULT 0,
  principal_amount bigint NOT NULL DEFAULT 0,
  bonus_amount bigint NOT NULL DEFAULT 0,
  held_principal_amount bigint NOT NULL DEFAULT 0,
  held_bonus_amount bigint NOT NULL DEFAULT 0,
  credited_at datetime(3) NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_lot UNIQUE (tenant_no, lot_no),
  CONSTRAINT uk_sv_lot_recharge UNIQUE (tenant_no, recharge_no)
);

DROP TABLE IF EXISTS sv_recharge;
CREATE TABLE IF NOT EXISTS sv_recharge (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  recharge_no varchar(64) NOT NULL,
  request_id varchar(64) NOT NULL,
  payload_hash char(64) NOT NULL,
  plan_no varchar(64) NOT NULL,
  plan_title varchar(100) NOT NULL,
  customer_no varchar(64) NOT NULL,
  entity_no varchar(64) NOT NULL,
  store_no varchar(64) NOT NULL,
  store_name varchar(100) DEFAULT NULL,
  currency varchar(8) NOT NULL,
  principal_amount bigint NOT NULL,
  bonus_amount bigint NOT NULL,
  status varchar(24) NOT NULL,
  collection_method varchar(16) DEFAULT NULL,
  actual_amount bigint DEFAULT NULL,
  collection_note varchar(200) DEFAULT NULL,
  collection_device_no varchar(64) DEFAULT NULL,
  payment_record_no varchar(64) DEFAULT NULL,
  operator_no varchar(64) DEFAULT NULL,
  received_by varchar(64) DEFAULT NULL,
  received_at datetime(3) DEFAULT NULL,
  credited_at datetime(3) DEFAULT NULL,
  cancelled_at datetime(3) DEFAULT NULL,
  reversed_by varchar(64) DEFAULT NULL,
  reversed_at datetime(3) DEFAULT NULL,
  close_reason varchar(200) DEFAULT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_recharge UNIQUE (tenant_no, recharge_no),
  CONSTRAINT uk_sv_recharge_request UNIQUE (tenant_no, entity_no, request_id)
);

DROP TABLE IF EXISTS sv_voucher;
CREATE TABLE IF NOT EXISTS sv_voucher (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  voucher_no varchar(64) NOT NULL,
  account_no varchar(64) NOT NULL,
  account_seq bigint NOT NULL,
  biz_type varchar(24) NOT NULL,
  biz_no varchar(64) NOT NULL,
  entity_no varchar(64) NOT NULL,
  store_no varchar(64) NOT NULL,
  order_no varchar(64) DEFAULT NULL,
  origin_voucher_no varchar(64) DEFAULT NULL,
  title varchar(100) DEFAULT NULL,
  operator_no varchar(64) DEFAULT NULL,
  currency varchar(8) NOT NULL,
  principal_delta_amount bigint NOT NULL,
  bonus_delta_amount bigint NOT NULL,
  after_principal_amount bigint NOT NULL,
  after_bonus_amount bigint NOT NULL,
  occurred_at datetime(3) NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_voucher UNIQUE (tenant_no, voucher_no),
  CONSTRAINT uk_sv_voucher_biz UNIQUE (tenant_no, biz_type, biz_no),
  CONSTRAINT uk_sv_voucher_seq UNIQUE (tenant_no, account_no, account_seq),
  CONSTRAINT uk_sv_voucher_origin UNIQUE (tenant_no, biz_type, origin_voucher_no)
);

DROP TABLE IF EXISTS sv_entry;
CREATE TABLE IF NOT EXISTS sv_entry (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  voucher_no varchar(64) NOT NULL,
  lot_no varchar(64) NOT NULL,
  principal_delta_amount bigint NOT NULL,
  bonus_delta_amount bigint NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_entry UNIQUE (tenant_no, voucher_no, lot_no)
);

DROP TABLE IF EXISTS sv_hold_allocation;
CREATE TABLE IF NOT EXISTS sv_hold_allocation (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  operation_no varchar(64) NOT NULL,
  lot_no varchar(64) NOT NULL,
  principal_amount bigint NOT NULL,
  bonus_amount bigint NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_sv_hold_allocation UNIQUE (tenant_no, operation_no, lot_no)
);
-- 会员营销库 V12：储值付款金额（意图号唯一键旧结构里已有）
ALTER TABLE ent_use_intent ADD COLUMN IF NOT EXISTS pay_amount bigint DEFAULT NULL;

CREATE TABLE IF NOT EXISTS pmt_auto_coupon_rule (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  rule_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  trigger_type varchar(16) NOT NULL,
  coupon_no varchar(32) NOT NULL,
  idle_days int DEFAULT NULL,
  total_limit int NOT NULL,
  enabled tinyint NOT NULL DEFAULT 0,
  scan_after_id bigint NOT NULL DEFAULT 0,
  scanned_at datetime(3) DEFAULT NULL,
  last_error varchar(64) DEFAULT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by varchar(32) DEFAULT NULL,
  updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_auto_coupon_rule UNIQUE (tenant_no, rule_no),
  CONSTRAINT uk_auto_coupon_type UNIQUE (tenant_no, entity_no, trigger_type)
);

-- 会员营销库 V9、V10 加的列。schema-test.sql 是生成的，不要写在那里
ALTER TABLE ent_template ADD COLUMN IF NOT EXISTS sale_sku_no varchar(32) DEFAULT NULL;
ALTER TABLE mbr_member ADD COLUMN IF NOT EXISTS birthday char(5) DEFAULT NULL;

-- 额度与预留：schema-test.sql 里是旧结构（多了约束、少了次卡的列），这里按会员营销库 V1、V13 重建
DROP TABLE IF EXISTS pmt_quota;
CREATE TABLE pmt_quota (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  quota_no varchar(32) NOT NULL,
  target_type varchar(24) NOT NULL,
  target_no varchar(32) NOT NULL,
  activity_no varchar(32) DEFAULT NULL,
  quota_dimension varchar(16) NOT NULL,
  user_no varchar(32) NOT NULL DEFAULT '',
  store_no varchar(32) DEFAULT NULL,
  period_key varchar(32) DEFAULT NULL,
  service_day date DEFAULT NULL,
  currency varchar(8) DEFAULT NULL,
  quota_limit bigint DEFAULT NULL,
  quota_held bigint DEFAULT NULL,
  quota_used bigint DEFAULT NULL,
  budget_limit_amount bigint DEFAULT NULL,
  budget_held_amount bigint DEFAULT NULL,
  budget_used_amount bigint DEFAULT NULL,
  outstanding_amount bigint DEFAULT NULL,
  per_user_limit int DEFAULT NULL,
  max_paid_amount bigint DEFAULT NULL,
  max_bonus_amount bigint DEFAULT NULL,
  max_bonus_bps int DEFAULT NULL,
  require_review tinyint DEFAULT NULL,
  enabled tinyint DEFAULT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_quota_no UNIQUE (tenant_no, quota_no),
  CONSTRAINT uk_quota_target UNIQUE (tenant_no, target_type, target_no, quota_dimension, user_no)
);
DROP TABLE IF EXISTS pmt_reservation;
CREATE TABLE pmt_reservation (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  reservation_no varchar(32) NOT NULL,
  reservation_type varchar(16) NOT NULL,
  source_type varchar(24) DEFAULT NULL,
  source_no varchar(32) DEFAULT NULL,
  source_snapshot text NULL,
  activity_no varchar(32) DEFAULT NULL,
  version_no varchar(32) DEFAULT NULL,
  template_no varchar(32) DEFAULT NULL,
  template_version_no varchar(32) DEFAULT NULL,
  tier_no varchar(32) DEFAULT NULL,
  quota_no varchar(32) DEFAULT NULL,
  user_no varchar(32) DEFAULT NULL,
  entity_no varchar(32) DEFAULT NULL,
  store_no varchar(32) DEFAULT NULL,
  currency varchar(8) DEFAULT NULL,
  quota_units int DEFAULT NULL,
  budget_amount bigint DEFAULT NULL,
  status varchar(10) DEFAULT NULL,
  permit_snapshot text NULL,
  deadline datetime(3) DEFAULT NULL,
  grant_no varchar(32) DEFAULT NULL,
  pay_fact_no varchar(32) DEFAULT NULL,
  source_decision_no varchar(32) DEFAULT NULL,
  source_key char(64) NOT NULL,
  payload_hash char(64) NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version int NOT NULL DEFAULT 0,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by varchar(32) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(32) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT pmt_reservation__uk_reservation UNIQUE (tenant_no, reservation_no),
  CONSTRAINT pmt_reservation__uk_reserve_source UNIQUE (tenant_no, reservation_type, source_key)
);

-- 会员营销库 V7：邀请奖改为首单付清满期限再发
ALTER TABLE pmt_invite ADD COLUMN IF NOT EXISTS reward_on varchar(10) NOT NULL DEFAULT 'REGISTER';
ALTER TABLE pmt_invite ADD COLUMN IF NOT EXISTS first_paid_order_no varchar(64) DEFAULT NULL;
ALTER TABLE pmt_invite ADD COLUMN IF NOT EXISTS first_paid_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_invite ADD COLUMN IF NOT EXISTS reward_retry_at datetime(3) DEFAULT NULL;

-- 会员营销库里这些列可空或有默认值，schema-test.sql 的旧结构却要求必填，按 V1 放宽
ALTER TABLE mkt_attribution ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mkt_attribution ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mkt_attribution_rule ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mkt_attribution_rule ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_setting ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE mbr_setting ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_setting ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member ALTER COLUMN member_no DROP NOT NULL;
ALTER TABLE mbr_member ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE mbr_member ALTER COLUMN person_no DROP NOT NULL;
ALTER TABLE mbr_member ALTER COLUMN source DROP NOT NULL;
ALTER TABLE mbr_member ALTER COLUMN joined_at DROP NOT NULL;
ALTER TABLE mbr_member ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member_source ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member_source ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_tag ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_tag ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member_tag ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_member_tag ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_segment ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_segment ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity ALTER COLUMN activity_no DROP NOT NULL;
ALTER TABLE pmt_activity ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE pmt_activity ALTER COLUMN name DROP NOT NULL;
ALTER TABLE pmt_activity ALTER COLUMN trigger_type DROP NOT NULL;
ALTER TABLE pmt_activity ALTER COLUMN benefit_type DROP NOT NULL;
ALTER TABLE pmt_activity ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_reach_log ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE mbr_reach_log ALTER COLUMN member_no DROP NOT NULL;
ALTER TABLE mbr_reach_log ALTER COLUMN scene DROP NOT NULL;
ALTER TABLE mbr_reach_log ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_reach_log ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_enrollment ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_enrollment ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_reach_task ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_reach_task ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity_version ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN version_no DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN activity_no DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN version_index DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN schema_version DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN rule_snapshot DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN published_by DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN published_at DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity_version ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity_version ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE pmt_activity_version ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE pmt_activity_scope ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE pmt_activity_scope ALTER COLUMN version_no DROP NOT NULL;
ALTER TABLE pmt_activity_scope ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity_scope ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_activity_scope ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE pmt_activity_scope ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE pmt_command_dedup ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE mbr_store_profile ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE mbr_store_profile ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_store_profile ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_store_profile ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE mbr_store_profile ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN issuer_no DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN scope_type DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN scope_no DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN name DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN status DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE sv_issuer ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE sv_issuer ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE sv_issuer ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN access_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN issuer_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN store_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN operating_entity_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN source_binding_no DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN source_revision DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN can_issue DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN can_redeem DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN status DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN effective_from DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE sv_issuer_store_access ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE sv_issuer_store_access ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE sv_issuer_store_access ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE mbr_brand_audience_snapshot ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE mbr_brand_audience_snapshot ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_brand_audience_snapshot ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_brand_audience_snapshot ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE mbr_brand_audience_snapshot ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN management_no DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN brand_no DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN issuer_entity_no DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN title DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN currency DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN headquarters_bp DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN store_bp DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN status DROP NOT NULL;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_brand_cost_rule ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE pmt_brand_cost_source ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE pmt_brand_cost_source ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_level_rule ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN rule_no DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN version_no DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN scope_type DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN scope_no DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN status DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN basis DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN levels_json DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN benefits_json DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN downgrade_policy DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_level_rule ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE mbr_level_rule ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE mbr_level_rule ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE pmt_invite ALTER COLUMN status DROP NOT NULL;
ALTER TABLE pmt_invite ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_invite ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_group ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_group ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_group_member ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE pmt_group_member ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_template ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN template_no DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN version_no DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN kind DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN title DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN funder DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN currency DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN benefit_mode DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN validity_mode DROP NOT NULL;
ALTER TABLE ent_template ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_template ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_issue_batch ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN batch_no DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN template_version_no DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN issue_mode DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN planned_count DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN issued_at DROP NOT NULL;
ALTER TABLE ent_issue_batch ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_issue_batch ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_grant ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN grant_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN grant_type DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN source_type DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN source_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN template_version_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN user_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN quantity DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_grant ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_grant ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_instance ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN instance_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN template_version_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN grant_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN unit_index DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN user_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN kind DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_instance ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_instance ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_ledger ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN entry_no DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN instance_no DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN asset_seq DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN biz_type DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN biz_no DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN occurred_at DROP NOT NULL;
ALTER TABLE ent_ledger ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_ledger ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_use_intent ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN operation_no DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN intent_type DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN source_type DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN source_no DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN user_no DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN asset_kind DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_use_intent ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_use_intent ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_usage ALTER COLUMN tenant_no DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN usage_no DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN usage_type DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN promo_type DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN user_no DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN entity_no DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN status DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN occurred_at DROP NOT NULL;
ALTER TABLE ent_usage ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE ent_usage ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;

-- 班次、钱箱、日结（n_trade V8）
CREATE TABLE IF NOT EXISTS ord_cash_shift (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  store_no varchar(32) NOT NULL,
  shift_no varchar(32) NOT NULL,
  day_no varchar(32) NOT NULL,
  business_date date NOT NULL,
  device_no varchar(64) NOT NULL,
  device_shift_id varchar(64) NOT NULL,
  cashier_no varchar(64) NOT NULL,
  currency char(3) NOT NULL,
  status varchar(10) NOT NULL,
  opened_at datetime(3) NOT NULL,
  closed_at datetime(3) DEFAULT NULL,
  closed_by varchar(64) DEFAULT NULL,
  close_count_no varchar(32) DEFAULT NULL,
  cash_sale_amount bigint DEFAULT NULL,
  cash_refund_amount bigint DEFAULT NULL,
  open_cashier_key varchar(100) GENERATED ALWAYS AS (CASE WHEN status = 'OPEN' THEN CONCAT(store_no, '|', cashier_no) END),
  open_device_key varchar(100) GENERATED ALWAYS AS (CASE WHEN status = 'OPEN' THEN CONCAT(store_no, '|', device_no) END),
  version bigint NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) NOT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(64) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT ord_cash_shift__uk_cash_shift_no UNIQUE (tenant_no, shift_no),
  CONSTRAINT ord_cash_shift__uk_cash_shift_device_shift UNIQUE (tenant_no, store_no, device_no, device_shift_id),
  CONSTRAINT ord_cash_shift__uk_cash_shift_open_cashier UNIQUE (tenant_no, open_cashier_key),
  CONSTRAINT ord_cash_shift__uk_cash_shift_open_device UNIQUE (tenant_no, open_device_key)
);
CREATE TABLE IF NOT EXISTS ord_cash_entry (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  store_no varchar(32) NOT NULL,
  entry_no varchar(32) NOT NULL,
  shift_no varchar(32) NOT NULL,
  kind varchar(10) NOT NULL,
  amount bigint NOT NULL,
  currency char(3) NOT NULL,
  reason_code varchar(24) DEFAULT NULL,
  note varchar(100) DEFAULT NULL,
  count_no varchar(32) DEFAULT NULL,
  device_entry_id varchar(64) NOT NULL,
  operator_no varchar(64) NOT NULL,
  occurred_at datetime(3) NOT NULL,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) NOT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ord_cash_entry__uk_cash_entry_no UNIQUE (tenant_no, entry_no),
  CONSTRAINT ord_cash_entry__uk_cash_entry_device UNIQUE (tenant_no, shift_no, device_entry_id)
);
CREATE TABLE IF NOT EXISTS ord_cash_count (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  store_no varchar(32) NOT NULL,
  count_no varchar(32) NOT NULL,
  shift_no varchar(32) NOT NULL,
  purpose varchar(10) NOT NULL,
  currency char(3) NOT NULL,
  expected_amount bigint NOT NULL,
  counted_amount bigint NOT NULL,
  variance_amount bigint NOT NULL,
  pieces text DEFAULT NULL,
  reason varchar(100) DEFAULT NULL,
  counted_by varchar(64) NOT NULL,
  counted_at datetime(3) NOT NULL,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) NOT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ord_cash_count__uk_cash_count_no UNIQUE (tenant_no, count_no)
);
CREATE TABLE IF NOT EXISTS ord_day_close (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  store_no varchar(32) NOT NULL,
  close_no varchar(32) NOT NULL,
  day_no varchar(32) NOT NULL,
  business_date date NOT NULL,
  currency char(3) NOT NULL,
  shift_count int NOT NULL,
  opening_amount bigint NOT NULL,
  cash_sale_amount bigint NOT NULL,
  cash_refund_amount bigint NOT NULL,
  pay_in_amount bigint NOT NULL,
  pay_out_amount bigint NOT NULL,
  expected_amount bigint NOT NULL,
  counted_amount bigint NOT NULL,
  variance_amount bigint NOT NULL,
  late_cash_amount bigint NOT NULL,
  unassigned_cash_amount bigint NOT NULL,
  closed_by varchar(64) NOT NULL,
  closed_at datetime(3) NOT NULL,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) NOT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ord_day_close__uk_day_close_no UNIQUE (tenant_no, close_no),
  CONSTRAINT ord_day_close__uk_day_close_day UNIQUE (tenant_no, day_no)
);
CREATE TABLE IF NOT EXISTS ord_business_day (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL,
  entity_no varchar(32) NOT NULL,
  day_no varchar(32) NOT NULL,
  store_no varchar(32) NOT NULL,
  business_date date NOT NULL,
  policy_no varchar(32) NOT NULL,
  starts_at datetime(3) NOT NULL,
  ends_at datetime(3) NOT NULL,
  status varchar(10) NOT NULL,
  current_close_refs text NOT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version bigint NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(64) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT ord_business_day__uk_food_1 UNIQUE (day_no),
  CONSTRAINT ord_business_day__uk_food_2 UNIQUE (store_no, business_date)
);

-- 多收付款通知（模块迁移 V19）
CREATE TABLE IF NOT EXISTS ord_payment_exception_notice (
  id bigint NOT NULL AUTO_INCREMENT,
  tenant_no varchar(32) NOT NULL DEFAULT 'MAIN',
  exception_no varchar(64) NOT NULL,
  kind varchar(16) NOT NULL,
  store_no varchar(64) DEFAULT NULL,
  biz_type varchar(16) NOT NULL,
  biz_no varchar(64) DEFAULT NULL,
  pay_order_no varchar(100) NOT NULL,
  payment_no varchar(64) NOT NULL,
  exception_amount bigint NOT NULL,
  currency char(3) NOT NULL,
  detected_at datetime(3) NOT NULL,
  result varchar(16) DEFAULT NULL,
  refund_no varchar(64) DEFAULT NULL,
  closed_at datetime(3) DEFAULT NULL,
  deleted tinyint NOT NULL DEFAULT 0,
  version bigint NOT NULL DEFAULT 0,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by varchar(64) DEFAULT NULL,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by varchar(64) DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT ord_payment_exception_notice__uk_payment_exception_no UNIQUE (tenant_no, exception_no)
);

-- 收款只存 ord_payment（TDD-收款事实与异常收款统一 §3.3 第 3 步）。这三张旧表由旧主库迁移链带出来，代码不再读写，
-- 测试库里也不留：谁再写回旧表，测试当场报表不存在。
DROP TABLE IF EXISTS ord_offline_record_event;
DROP TABLE IF EXISTS ord_offline_record;
DROP TABLE IF EXISTS ord_store_collection;

-- 会员营销库 V13：同一次触达任务里每个会员只有一行
ALTER TABLE mbr_reach_log ADD CONSTRAINT uk_mbr_reach_task_member UNIQUE (task_no, member_no);

-- 会员营销库 V14：金额列统一 _amount（pmt_quota、pmt_reservation 上面直接按新名建）
ALTER TABLE mbr_member RENAME COLUMN total_spent_minor TO total_spent_amount;
ALTER TABLE mbr_member RENAME COLUMN d90_spent_minor TO d90_spent_amount;
ALTER TABLE mbr_store_profile RENAME COLUMN total_spent_minor TO total_spent_amount;
ALTER TABLE mbr_store_profile RENAME COLUMN d90_spent_minor TO d90_spent_amount;
ALTER TABLE pmt_activity RENAME COLUMN trigger_amount_minor TO trigger_amount;
ALTER TABLE pmt_activity RENAME COLUMN benefit_amount_minor TO benefit_amount;
ALTER TABLE pmt_activity RENAME COLUMN budget_minor TO budget_amount;
ALTER TABLE pmt_activity RENAME COLUMN budget_used_minor TO budget_used_amount;
ALTER TABLE pmt_activity RENAME COLUMN enroll_reserved_minor TO enroll_reserved_amount;
ALTER TABLE pmt_enrollment RENAME COLUMN platform_max_minor TO platform_max_amount;
ALTER TABLE pmt_enrollment RENAME COLUMN merchant_max_minor TO merchant_max_amount;
ALTER TABLE pmt_group RENAME COLUMN group_price_minor TO group_price_amount;
ALTER TABLE pmt_group RENAME COLUMN origin_price_minor TO origin_price_amount;
ALTER TABLE ent_template RENAME COLUMN benefit_cap_minor TO benefit_cap_amount;
ALTER TABLE ent_template RENAME COLUMN min_amount_minor TO min_amount;
ALTER TABLE ent_template RENAME COLUMN paid_amount_minor TO paid_amount;
ALTER TABLE ent_template RENAME COLUMN bonus_amount_minor TO bonus_amount;
ALTER TABLE ent_issue_batch RENAME COLUMN max_exposure_minor TO max_exposure_amount;
ALTER TABLE ent_use_intent RENAME COLUMN discount_minor TO discount_amount;
ALTER TABLE ent_use_intent RENAME COLUMN reversed_discount_minor TO reversed_discount_amount;
ALTER TABLE ent_usage RENAME COLUMN amount_minor TO amount;
ALTER TABLE mbr_reach_log RENAME COLUMN ordered_amount_minor TO ordered_amount;
-- 这张表的检查约束引用了旧列名，MySQL 不让直接改名；整张重建
DROP TABLE IF EXISTS pmt_brand_cost_source;
CREATE TABLE pmt_brand_cost_source
(
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_no VARCHAR(32) NOT NULL DEFAULT 'MAIN',
    source_type VARCHAR(16) NOT NULL,
    source_no VARCHAR(64) NOT NULL,
    resource_version VARCHAR(64) NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    sub_order_no VARCHAR(64) NOT NULL,
    consumer_entity_no VARCHAR(64) NOT NULL,
    store_no VARCHAR(64) NOT NULL,
    total_amount BIGINT NOT NULL,
    basis_json TEXT NOT NULL,
    refund_state_json TEXT NULL,
    payload_hash CHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_brand_cost_source UNIQUE (tenant_no,source_type,source_no),
    CHECK (total_amount>0)
);

-- 会员营销库 V15：毫秒时间列换成 datetime(3)，存 UTC
ALTER TABLE mbr_member DROP COLUMN first_order_at;
ALTER TABLE mbr_member ADD COLUMN first_order_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_member DROP COLUMN last_order_at;
ALTER TABLE mbr_member ADD COLUMN last_order_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_member DROP COLUMN joined_at;
ALTER TABLE mbr_member ADD COLUMN joined_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_member DROP COLUMN claimed_at;
ALTER TABLE mbr_member ADD COLUMN claimed_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_member_source DROP COLUMN occurred_at;
ALTER TABLE mbr_member_source ADD COLUMN occurred_at datetime(3) NOT NULL;
ALTER TABLE mbr_store_profile DROP COLUMN first_order_at;
ALTER TABLE mbr_store_profile ADD COLUMN first_order_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_store_profile DROP COLUMN last_order_at;
ALTER TABLE mbr_store_profile ADD COLUMN last_order_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_member_tag DROP COLUMN tagged_at;
ALTER TABLE mbr_member_tag ADD COLUMN tagged_at datetime(3) NOT NULL;
ALTER TABLE mbr_segment DROP COLUMN counted_at;
ALTER TABLE mbr_segment ADD COLUMN counted_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_activity DROP COLUMN start_at;
ALTER TABLE pmt_activity ADD COLUMN start_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_activity DROP COLUMN end_at;
ALTER TABLE pmt_activity ADD COLUMN end_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_activity DROP COLUMN enroll_deadline;
ALTER TABLE pmt_activity ADD COLUMN enroll_deadline datetime(3) DEFAULT NULL;
ALTER TABLE pmt_enrollment DROP COLUMN reviewed_at;
ALTER TABLE pmt_enrollment ADD COLUMN reviewed_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_group DROP COLUMN end_at;
ALTER TABLE pmt_group ADD COLUMN end_at datetime(3) NOT NULL;
ALTER TABLE pmt_group DROP COLUMN notified_at;
ALTER TABLE pmt_group ADD COLUMN notified_at datetime(3) DEFAULT NULL;
ALTER TABLE pmt_group_member DROP COLUMN joined_at;
ALTER TABLE pmt_group_member ADD COLUMN joined_at datetime(3) NOT NULL;
ALTER TABLE mbr_reach_task DROP COLUMN scheduled_at;
ALTER TABLE mbr_reach_task ADD COLUMN scheduled_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_reach_task DROP COLUMN sent_at;
ALTER TABLE mbr_reach_task ADD COLUMN sent_at datetime(3) NOT NULL;
ALTER TABLE mbr_reach_task DROP COLUMN stats_until;
ALTER TABLE mbr_reach_task ADD COLUMN stats_until datetime(3) NOT NULL;
ALTER TABLE mbr_reach_log DROP COLUMN sent_at;
ALTER TABLE mbr_reach_log ADD COLUMN sent_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_reach_log DROP COLUMN opened_at;
ALTER TABLE mbr_reach_log ADD COLUMN opened_at datetime(3) DEFAULT NULL;
ALTER TABLE mbr_reach_log DROP COLUMN ordered_at;
ALTER TABLE mbr_reach_log ADD COLUMN ordered_at datetime(3) DEFAULT NULL;
ALTER TABLE mkt_attribution DROP COLUMN expire_at;
ALTER TABLE mkt_attribution ADD COLUMN expire_at datetime(3) NOT NULL;
ALTER TABLE mkt_attribution_log DROP COLUMN at;
ALTER TABLE mkt_attribution_log ADD COLUMN at datetime(3) NOT NULL;
