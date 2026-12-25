import { execFileSync } from "node:child_process";
import actionOwnersBefore from "./__fixtures__/platform-settings-action-owners.json";
import { describe, expect, it } from "vitest";
import before from "./__fixtures__/platform-settings-before.json";
import { BACKEND_ROLE_PERMS } from "./permissions";
import { NAV, findActiveSection, groupedLeaves, overlayNav, visibleLeaves, visibleSections, visibleTabKeys, type NavSection } from "./nav";
import { tNav } from "./i18n/nav-labels";

const MOVED = [
  "/system?tab=storeIndustry", "/system?tab=industry", "/system?tab=authCode", "/system?tab=scope",
  "/messages", "/messages?tab=sms", "/messages?tab=mail", "/messages?tab=wxsub",
  "/messages?tab=apppush", "/messages?tab=inapp", "/messages?tab=routing", "/messages?tab=notifyLog",
  "/inventory?tab=link-health",
];
const REPORTING_HREFS = new Set(["/mall?tab=global-orders", "/mall?tab=global-claims", "/mall?tab=cash-summary", "/mall?tab=cash-details"]);
// 接口资源（V680，TDD-网关层与统一权限 §2.23）：挂 system:param:read 的新叶子，有这个码的角色各多这一条
const API_RESOURCE_HREF = "/system?tab=apiResource";
// 发票模块的「电子发票」（/e-invoices，invoice V10 / V14）与报表、API 资源一样是本次快照之后新增的菜单点
const ADDED_HREFS = new Set([...REPORTING_HREFS, API_RESOURCE_HREF, "/e-invoices", "/iam?tab=templates", "/store-orders", "/store-orders?tab=terminal", "/store-orders?tab=abnormal"]);
const LEGACY_ADMISSION_HREFS = new Set(["/merchants?tab=on-behalf", "/merchants?tab=self-operated"]);
const canonicalHrefs = (values: string[]) => [...new Set(values.map(href => LEGACY_ADMISSION_HREFS.has(href) ? "/merchants" : href))].sort();
/** V736（TDD-进销存独立服务与多业态 §2.36）与 V761（旧「支付运营」8 页）作用后的快照：链条画像、旧支付页撤掉，库存页改由 shop.inventory.console 门着 */
const RETIRED_HREFS = new Set(["/merchants?tab=chain",
  "/pay-ops/orders", "/pay-ops/exceptions", "/pay-ops/refunds", "/pay-ops/notifies", "/pay-ops/request-logs", "/pay-ops/qr-codes", "/pay-ops/apps", "/pay-ops/platform-keys"]);
const beforeNow: NavSection[] = (before as NavSection[]).map(s => ({
  ...s,
  children: s.children?.filter(l => !RETIRED_HREFS.has(l.href))
    .map(l => l.gated === "shop.inventory.enabled" ? { ...l, gated: "shop.inventory.console" } : l),
}));
const settings = () => NAV.find(s => s.key === "iam")!;
const hrefs = (nav: NavSection[], perms: string[], server?: Set<string>) =>
  visibleSections(perms, server, nav).flatMap(s => visibleLeaves(s, perms, server).map(l => l.href)).sort();

describe("platform settings incremental migration", () => {
  it("puts settings first and groups existing configuration without allocating missing pages", () => {
    expect(NAV[0].key).toBe("iam");
    expect(settings().label).toBe("平台设置");
    expect(groupedLeaves(settings().children ?? []).map(g => g.group)).toEqual(["基础配置", "权限管理", "系统维护"]);
    for (const href of MOVED) expect(settings().children?.some(l => l.href === href), href).toBe(true);
    expect(settings().children?.some(l => l.href.startsWith("/pay-ops"))).toBe(false);
  });

  it("preserves leaf identities and gates while consolidating legacy admission destinations", () => {
    const identities = (nav: NavSection[]) => nav.flatMap(s => s.children ?? []).map(l => ({
      href: l.href, perm: l.perm, ready: l.ready, phase: l.phase, soon: l.soon, gated: l.gated, matrix: l.matrix,
    })).sort((a, b) => a.href.localeCompare(b.href));
    expect(identities(before as NavSection[])).toHaveLength(151);
    // 154 = 原 154 + 发票模块的「电子发票」 − 链条画像（V736 撤掉）；146 = 再减旧「支付运营」8 页（V761），再加角色模板
    // 150 = 147 + 门店订单三页（TDD-运营端门店订单与异常收款页面）
    expect(identities(NAV)).toHaveLength(150);
    const admission = NAV.flatMap(s => s.children ?? []).find(l => l.href === "/merchants")!;
    expect(admission.legacyHrefs).toEqual([...LEGACY_ADMISSION_HREFS]);
    expect(admission.anyPerms).toEqual(["merchant:apply:audit", "merchant:apply:onbehalf", "merchant:selfop:create"]);
    expect(identities(NAV).filter(l => !ADDED_HREFS.has(l.href))).toEqual(identities(beforeNow).filter(l => !LEGACY_ADMISSION_HREFS.has(l.href)));
    expect(identities(NAV).filter(l => REPORTING_HREFS.has(l.href)).map(l => l.href).sort()).toEqual([...REPORTING_HREFS].sort());
    for (const [role, perms] of Object.entries(BACKEND_ROLE_PERMS)) {
      expect(hrefs(NAV, perms).filter(href => REPORTING_HREFS.has(href))).toEqual(role === "SUPER_ADMIN" ? [...REPORTING_HREFS].sort() : []);
      expect(hrefs(NAV, perms).filter(href => !ADDED_HREFS.has(href))).toEqual(canonicalHrefs(hrefs(beforeNow, perms)));
      expect(hrefs(NAV, perms).includes(API_RESOURCE_HREF), role).toBe(hrefs(NAV, perms).includes("/system?tab=appVersion"));
    }
    expect(hrefs(NAV, [])).toEqual(canonicalHrefs(hrefs(beforeNow, [])));
  });

  it("keeps server-menu filtering exact for moved mixed-permission leaves", () => {
    const allowed = new Set(["/system?tab=storeIndustry", "/messages?tab=sms"]);
    expect(hrefs(NAV, [], allowed)).toEqual([...allowed].sort());
    expect(visibleLeaves(settings(), [], allowed).map(l => l.href).sort()).toEqual([...allowed].sort());
    expect(visibleLeaves(settings(), ["system:param:read"]).map(l => l.href)).not.toContain("/system?tab=testPhone");
  });

  it("keeps cross-page tabs in their own module and settings details in settings", () => {
    for (const [path, tab] of [["/system", "storeIndustry"], ["/messages", "sms"], ["/messages", null], ["/inventory", "link-health"]]) {
      expect(findActiveSection(path!, ["*"], undefined, NAV, tab)?.key).toBe("iam");
    }
    expect(findActiveSection("/messages", ["*"], undefined, NAV, "tickets")?.key).toBe("review");
    expect(findActiveSection("/messages", ["*"], undefined, NAV, "broadcast")?.key).toBe("marketing");
    expect(findActiveSection("/inventory", ["*"], undefined, NAV, "ledger")?.key).toBe("inventory");
    expect(visibleTabKeys("/messages", ["channels", "sms", "tickets", "broadcast"], ["message:template:read"]))
      .not.toContain("tickets");
  });

  it("keeps settings grouping and translations when the server overrides presentation", () => {
    const tree = overlayNav(NAV, { sections: { "/iam": { name: "平台设置", sort: 5 } }, leaves: {
      "/messages": { name: "消息配置", group: "系统维护", sort: 130 },
    } });
    expect(tree[0].label).toBe("平台设置");
    expect(tree[0].children?.find(l => l.href === "/messages")?.group).toBe("系统维护");
    for (const label of ["平台设置", "基础配置", "权限管理", "系统维护", "地区配置", "系统参数", "消息配置", "运行监控", "菜单配置"]) {
      expect(tNav(label, "en"), label).not.toMatch(/[\u3400-\u9fff]/);
      expect(tNav(label, "zh-TW"), label).toBeTruthy();
    }
  });
});

// 2026-12-05 支付菜单重构：下架页签的查看码不再被菜单叶子占用，回到动作点；渠道账户、测试商户成了菜单叶子的查看码，不再是动作点。
const PAY_CENTER_ACTION_CODES = ["ALERT_EVENT_HANDLE", "ALERT_EVENT_VIEW", "ALERT_RULE_APPROVE", "ALERT_RULE_MANAGE", "ALERT_RULE_VIEW", "APPROVAL_DISPATCH", "APPROVAL_FLOW_VIEW", "APPROVAL_REVIEW", "APP_APPROVE", "APP_VIEW", "CHANNEL_ACCOUNT_APPROVE", "CHANNEL_ACCOUNT_MANAGE", "CHANNEL_ACCOUNT_TRANSFER", "CHANNEL_ACCOUNT_TRANSFER_APPROVE", "CHANNEL_COST_MANAGE", "CHANNEL_MANAGE", "COLLECTION_ENTRY_MANAGE", "COLLECTION_ENTRY_VIEW", "COLLECTION_POLICY_MANAGE", "COLLECTION_POLICY_VIEW", "CREDENTIAL_APPROVE", "CREDENTIAL_MANAGE", "CREDENTIAL_VIEW", "DATA_SCOPE_APPROVE", "DATA_SCOPE_MANAGE", "FEE_PLAN_APPROVE", "FEE_PLAN_MANAGE", "FEE_PLAN_VIEW", "FUND_ACCOUNT_VIEW", "MEMBER_MANAGE", "MERCHANT_APPROVE", "MERCHANT_REPAIR", "MERCHANT_REPAIR_APPROVE", "MERCHANT_VIEW_SENSITIVE", "ONBOARDING_APPROVE", "ONBOARDING_MANAGE", "ORDER_COMPENSATE", "OUTBOX_RETRY", "PAYOUT_MANAGE", "PAYOUT_VIEW", "PRODUCT_MANAGE", "RECON_DIFF_MANAGE", "REFUND_REVIEW_APPROVE", "REFUND_RULE_MANAGE", "SETTLEMENT_VIEW", "STORED_VALUE_VIEW", "STORE_APPROVE", "STORE_BINDING_APPROVE", "STORE_BINDING_MANAGE", "STORE_BINDING_VIEW", "STORE_MANAGE", "TERMINAL_MANAGE", "TERMINAL_VERIFY", "TRACE_VIEW", "WITHDRAWAL_MANAGE", "WITHDRAWAL_REVIEW", "WITHDRAWAL_VIEW"];

it("keeps generated ACTION ownership independent of settings display order", () => {
  const sql = execFileSync("node", ["scripts/gen-perm-seed.mjs"], { encoding: "utf8" });
  const owners: Record<string, string> = {};
  for (const line of sql.split("\n")) if (line.startsWith("INSERT INTO sys_function_point") && line.includes("'ACTION'")) {
    const values = [...line.matchAll(/'([^']*)'/g)].map(m => m[1]);
    owners[values[0]] = values[1];
  }
  // 支付中心原生页（TDD-支付中心运营页面 P1/P2）新登记的 pay:* 码中、没有被菜单叶子用作查看码的那些，动作点都归 OPS_FINANCE（菜单 TDD §2.7 G1）
  const payCenter = Object.fromEntries(PAY_CENTER_ACTION_CODES.map((c) => [`ACT__PAY_${c}`, "OPS_FINANCE"]));
  // V761：旧「支付运营」8 页摘掉菜单，点位留作动作点（承载授权）
  const retiredPayOps = Object.fromEntries(["ORDERS", "EXCEPTIONS", "REFUNDS", "NOTIFIES", "REQUEST_LOGS", "QR_CODES", "APPS", "PLATFORM_KEYS"].map((c) => [`OPS_FINANCE__PAY_${c}`, "OPS_FINANCE"]));
  expect(owners).toEqual({ ...actionOwnersBefore, ...retiredPayOps, ...payCenter, ACT__MERCHANT_SELFOP_CREATE: "OPS_MERCHANT", ACT__MERCHANT_APPLY_ONBEHALF: "OPS_MERCHANT",
    ACT__SYSTEM_API_RESOURCE_UPDATE: "OPS_IAM",
    ACT__IAM_TEMPLATE_EDIT: "OPS_IAM", ACT__IAM_TEMPLATE_PUBLISH: "OPS_IAM",
    // 刷卡终端登记（V747）
    ACT__PAY_TERMINAL_REGISTER: "OPS_FINANCE",
    // near-pay 收款限制、争议案件（V784）
    ACT__PAY_RESTRICTION_VIEW: "OPS_FINANCE", ACT__PAY_RESTRICTION_MANAGE: "OPS_FINANCE",
    ACT__PAY_DISPUTE_VIEW: "OPS_FINANCE", ACT__PAY_DISPUTE_MANAGE: "OPS_FINANCE",
    // 结果推送：查看（V737 登记）；V791 起技术运维持有，菜单别名只给超管，由它承载授权
    ACT__PAY_OUTBOX_VIEW: "OPS_FINANCE",
    // near-pay 资金结算六页（V785）
    ACT__PAY_FUNDS_VIEW: "OPS_FINANCE", ACT__PAY_SETTLE_RULE_VIEW: "OPS_FINANCE", ACT__PAY_SETTLEMENT_MANAGE: "OPS_FINANCE",
    // 台湾发票 P1 S14：代录开票厂商凭据（V745，只授超管）
    ACT__FINANCE_INVOICE_CREDENTIAL: "OPS_FINANCE" });
});

it.each(["product:sku:read", "message:ticket:read", "inventory:credential:read"])(
  "does not expose an empty settings section to a custom grant %s", permission => {
    expect(visibleLeaves(settings(), [permission])).toEqual([]);
    expect(visibleSections([permission]).some(s => s.key === "iam")).toBe(false);
  },
);
