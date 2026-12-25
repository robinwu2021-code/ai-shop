import { describe, expect, it } from 'vitest';
import { NAV, visibleLeaves } from './nav';
import { BACKEND_ROLE_PERMS } from './permissions';
import { platformNav, platformCatalog, platformSections, platformDefaultHref } from './platform-nav';

describe('platform primary navigation', () => {
  it('projects eight roots and preserves the unified admission aliases', () => {
    // 一级顺序 平台设置 / 平台商城 / 客户管理 / 订单中心 / 支付设置 / 收单业务（key 沿用 paymentMerchant）/ 结算（运营端支付菜单重构 2026-12-05）/ 电子发票（台湾发票 P1 §6.1）
    expect(platformNav().map(s => s.key)).toEqual(['iam', 'commerce', 'customers', 'orders', 'paySettings', 'paymentMerchant', 'paySettlement', 'eInvoice']);
    expect(platformNav().slice(4).map(s => s.label)).toEqual(['支付设置', '收单业务', '结算', '电子发票']);
    expect(NAV).toHaveLength(13);
    // 154 = 原 154 + 发票模块的「电子发票」 − 链条画像（V736 撤掉）；146 = 再减旧「支付运营」8 页（V761），再加角色模板
    // 150 = 147 + 门店订单三页（TDD-运营端门店订单与异常收款页面）
    expect(NAV.flatMap(s => s.children ?? [])).toHaveLength(150);
    const admissions=NAV.flatMap(s=>s.children??[]).find(l=>l.href==='/merchants')!;
    expect(admissions.legacyHrefs).toEqual(expect.arrayContaining(['/merchants?tab=on-behalf','/merchants?tab=self-operated']));
    expect(admissions.anyPerms).toEqual(expect.arrayContaining(['merchant:apply:audit','merchant:apply:onbehalf','merchant:selfop:create']));
    for (const s of NAV) for (const l of s.children ?? []) expect(platformCatalog().flatMap(s => s.children ?? [])).toContainEqual(l);
    expect(platformNav()[1].children).toEqual(NAV.find(s => s.key === 'commerce')!.children);
  });
  it('uses canonical customer and payment routes without changing legacy onboarding authorization', () => {
    const nav = platformNav();
    expect(nav[2].children?.map(l => [l.href, l.perm])).toEqual([
      ['/customers?tab=overview', 'dashboard:overview:read'], ['/customers?tab=users', 'customer:user:read'],
      ['/customers?tab=members', 'member:member:read'], ['/customers?tab=stores', 'merchant:merchant:read'],
      ['/customers?tab=chains', 'merchant:merchant:read'], ['/customers?tab=brands', 'merchant:merchant:read'],
    ]);
    // 订单中心只留经营订单；支付订单 / 支付异常移入支付中心「交易」（point_code 不变，href 由 V686 改到支付中心）
    // 门店订单三页（门店订单 / 终端收款 / 异常收款）也在订单中心；功能点归 OPS_FINANCE，挂 pay:order:view
    expect(nav[3].children?.map(l => l.href)).toEqual(['/orders', '/orders?tab=exception', '/after-sales', '/store-orders', '/store-orders?tab=terminal', '/store-orders?tab=abnormal']);
    const pay = (i: number) => nav[i].children?.map(l => [l.href.replace('/payment-center?tab=', ''), l.group]);
    expect(pay(4)).toEqual([
      ['channels', '渠道与产品'], ['products', '渠道与产品'], ['adapters', '渠道与产品'],
      ['channel-accounts', '渠道账户'], ['channel-account-transfers', '渠道账户'],
      ['refund-rules', '规则'], ['channel-costs', '规则'], ['settings', '规则'],
      ['data-scopes', '权限与审计'], ['audit-events', '权限与审计'],
      ['outbox-events', '运维'], ['test-merchants', '运维'],
    ]);
    expect(pay(5)).toEqual([
      ['approvals', '待办'],
      ['merchants', '商户'], ['merchant-changes', '商户'], ['stores', '商户'], ['onboardings', '商户'], ['merchant-members', '商户'], ['association-repairs', '商户'],
      ['orders', '交易'], ['exceptions', '交易'], ['refund-reviews', '交易'],
      ['terminals', '终端'],
    ]);
    expect(pay(6)).toEqual([['channel-bills', '对账'], ['recon-diffs', '对账']]);
    // 电子发票：二级菜单都挂已有点位 /e-invoices，权限 finance:invoice:read
    expect(nav[7].children?.map(l => [l.href, l.perm, l.legacyHrefs])).toEqual([
      ['/e-invoices?tab=sellers', 'finance:invoice:read', ['/e-invoices']], ['/e-invoices/ranges', 'finance:invoice:read', ['/e-invoices']],
      ['/e-invoices?tab=transmissions', 'finance:invoice:read', ['/e-invoices']], ['/e-invoices?tab=invoices', 'finance:invoice:read', ['/e-invoices']],
      ['/e-invoices/requests', 'finance:invoice:read', ['/e-invoices']],
    ]);
    expect(platformSections([], new Set(['/e-invoices'])).map(s => s.key)).toEqual(['eInvoice']);
    // 平台设置里不再有支付项
    expect(nav[0].children?.filter(l => l.href.startsWith('/payment-center') || l.href === '/finance?tab=pay-channels')).toEqual([]);
    expect(NAV.flatMap(s => s.children ?? []).find(l => l.href === '/merchants?tab=onboarding')?.perm).toBe('merchant:admission:read');
  });
  it.each(Object.entries(BACKEND_ROLE_PERMS))('preserves the authorized legacy catalog for %s without empty primary roots', (_role, perms) => {
    const legacy = NAV.flatMap(s => visibleLeaves(s, perms).map(l => l.href)).sort();
    expect(platformCatalog().flatMap(s => visibleLeaves(s, perms).map(l => l.href)).filter(h => legacy.includes(h)).sort()).toEqual(legacy);
    for (const s of platformSections(perms)) expect(visibleLeaves(s, perms).length).toBeGreaterThan(0);
  });
  it('honors exact database point grants for custom roles', () => {
    const allowed = new Set(['/customers?tab=stores', '/payment-center?tab=orders']);
    expect(platformSections([], allowed).map(s => s.key)).toEqual(['customers', 'paymentMerchant']);
    expect(platformSections([], new Set(['/products?tab=templates']))).toEqual([]);
    expect(platformSections(['product:sku:audit'])).toEqual([]);
  });
});

it('has an explicit primary root matrix for all twelve backend roles', () => {
  const expected: Record<string, string[]> = {
    SUPER_ADMIN: ['iam', 'commerce', 'customers', 'orders', 'paySettings', 'paymentMerchant', 'paySettlement', 'eInvoice'],
    MERCHANT_BD: ['commerce', 'customers', 'orders'],
    // V683：商品运营持 merchant:merchant:read，按码推算商城分区可见（真实菜单按功能点下发）
    PRODUCT_OPS: ['iam', 'commerce', 'customers', 'orders'],
    // V791：客服、风控、技术运维持 pay:order:view，按码推算这两个入口可见；真实菜单按功能点下发，OPS_PAY_01 没有菜单
    CS: ['iam', 'customers', 'orders', 'paymentMerchant', 'paySettlement'],
    CAMPAIGN_OPS: ['customers', 'orders'],
    COMMUNITY_OPS: ['iam', 'customers', 'orders'],
    AUDITOR: ['iam', 'customers'],
    // 财务持 pay:order:view：收单业务（订单）与结算（渠道账单）可见
    FINANCE: ['iam', 'customers', 'orders', 'paymentMerchant', 'paySettlement', 'eInvoice'],
    RISK: ['customers', 'orders', 'paymentMerchant', 'paySettlement'],
    ANALYST: [], TECH_OPS: ['iam', 'orders', 'paySettings', 'paymentMerchant', 'paySettlement'], ELEC_ADMIN: ['customers'],
  };
  expect(Object.keys(BACKEND_ROLE_PERMS).sort()).toEqual(Object.keys(expected).sort());
  for (const [role, perms] of Object.entries(BACKEND_ROLE_PERMS)) {
    expect(platformSections(perms).map(s => s.key), role).toEqual(expected[role]);
    const hrefs = platformSections(perms).flatMap(s => visibleLeaves(s, perms).map(l => l.href));
    if (role !== 'SUPER_ADMIN') {
      expect(hrefs).not.toContain('/customers?tab=users');
      expect(hrefs).not.toContain('/merchants?tab=payment');
      expect(hrefs).not.toContain('/merchants?tab=payment-onboarding');
      expect(hrefs).not.toContain('/merchants?tab=payment-channels');
      expect(hrefs.some(href => href === '/payment-center?tab=orders')).toBe(['FINANCE', 'CS', 'RISK', 'TECH_OPS'].includes(role));
    }
  }
});

it('seeds aliases from exact source point grants while retaining existing action identities', async () => {
  const { execFileSync } = await import('node:child_process');
  const { readFileSync } = await import('node:fs');
  const { PLATFORM_MENU_ALIASES } = await import('./platform-nav');
  const sql = execFileSync('node', ['scripts/gen-perm-seed.mjs'], { encoding: 'utf8' });
  // V671（五目录别名）+ V684（支付中心 16 个页签）+ V685（P3a 10 个页签）+ V687（P8 2 个页签）+ V688（P12 开放 API 3 个页签）+ V728（客户管理品牌页签）—— 已应用的 V671 冻结，新别名的点位与授权在后两份
  const migration = ['V671__ops_platform_primary_navigation.sql', 'V684__ops_payment_center_menu.sql', 'V685__ops_payment_center_p3a_menu.sql', 'V687__ops_payment_center_p8_menu.sql', 'V688__ops_payment_center_open_api_menu.sql', 'V728__ops_customers_brands_menu.sql']
    .map(f => readFileSync(new URL(`../../backend/shop-app/src/main/resources/db/migration/${f}`, import.meta.url), 'utf8')).join('\n');
  expect(migration).not.toMatch(/\b(?:DELETE|UPDATE|TRUNCATE|ALTER|DROP)\s+(?:sys_|TABLE)/i);
  const grants = new Map<string, Set<string>>();
  for (const m of sql.matchAll(/INSERT INTO sys_role_point \([^)]*\) VALUES \('([^']+)', '([^']+)'/g)) {
    const set = grants.get(m[2]) ?? new Set<string>(); set.add(m[1]); grants.set(m[2], set);
  }
  for (const alias of PLATFORM_MENU_ALIASES) {
    expect(sql).toContain(`'${alias.pointCode}'`);
    const sourceRoles = alias.sourcePoint ? grants.get(alias.sourcePoint)! : new Set<string>();
    expect([...(grants.get(alias.pointCode) ?? [])].sort(), alias.href).toEqual([...new Set(['SUPER_ADMIN', ...sourceRoles])].sort());
    // 按「授给谁」找：别的别名把它当继承来源时也会出现在行里，只认 SELECT source.role_code,'<它>'
    const line = migration.split('\n').find(line => line.includes(`SELECT source.role_code,'${alias.pointCode}'`));
    if (alias.sourcePoint) expect(line).toContain(`source.point_code='${alias.sourcePoint}'`);
    else expect(line).toBeUndefined();
  }
  expect(sql).toContain("'ACT__DASHBOARD_OVERVIEW_READ', 'OPS_DASHBOARD'");
});

it("lands on an authorized database-only alias and never falls back to an unauthorized root URL", () => {
  const allowed = new Set(['/customers?tab=stores']);
  const section = platformSections([], allowed)[0];
  expect(platformDefaultHref(section, [], allowed)).toBe('/customers?tab=stores');
  expect(platformDefaultHref({ ...section, children: section.children?.map(l => ({ ...l, soon: true })) }, [], allowed)).toBeUndefined();
});

it('selects an authorized login destination for every backend role including legacy-only analyst', async () => {
  const { platformLandingHref } = await import('./platform-nav');
  for (const [role, perms] of Object.entries(BACKEND_ROLE_PERMS)) {
    const href = platformLandingHref(perms);
    expect(href, role).toBeTruthy();
    expect(platformCatalog().flatMap(s => visibleLeaves(s, perms).map(l => l.href)), role).toContain(href);
  }
  expect(platformLandingHref(BACKEND_ROLE_PERMS.ANALYST)).toBe('/communities');
  expect(platformLandingHref(BACKEND_ROLE_PERMS.TECH_OPS)).toBe('/system?tab=market');
  expect(platformLandingHref(BACKEND_ROLE_PERMS.ELEC_ADMIN)).toBe('/customers?tab=overview');
});

it('translates every primary root, leaf and group into English and Traditional Chinese', async () => {
  const { tNav } = await import('./i18n/nav-labels');
  const labels = new Set(platformNav().flatMap(section => [section.label, ...(section.children ?? []).flatMap(leaf => [leaf.label, leaf.group ?? ''])]).filter(Boolean));
  expect([...labels].filter(label => /[\u3400-\u9fff]/.test(tNav(label, 'en')))).toEqual([]);
  const { NAV_ZH_TW } = await import('./i18n/nav-zh-TW');
  expect([...labels].filter(label => !Object.hasOwn(NAV_ZH_TW, label))).toEqual([]);
  for (const label of labels) expect(tNav(label, 'zh-TW'), label).toBeTruthy();
});
