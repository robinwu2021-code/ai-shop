"use client";

import { useEffect } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import type { MenuFunction } from "@/lib/types";

// 支付中心模块（/payment-center）对外唯一的入口：页签登记与路由（TDD-支付中心运营页面 §模块边界）。
//
// 支付中心是独立模块：全部页面、接口客户端（_api/）、组件（_kit/）都在 app/payment-center/ 下；
// 模块外只许 import 这个文件，模块内不 import 其它业务页（payment-center-module.test.ts 守着）。
// 菜单点位全部在库里（V671 的 5 个既有入口由待执行的 ops_payment_center_own_module.sql 改到 /payment-center，其余 V684/V685），
// 权限码都是 pay:*，网关按前缀归到 pay 模块。PENDING_MENU 列「还没登记菜单点位」的页签，nav.test.ts 守着。

export type PayCenterTabKey =
  // 支付设置
  | "channels" | "products" | "adapters"
  | "channel-accounts" | "channel-account-transfers"
  | "refund-rules" | "channel-costs" | "settings"
  | "data-scopes" | "audit-events"
  | "outbox-events" | "test-merchants"
  // 收单业务
  | "approvals"
  | "merchants" | "merchant-changes" | "stores" | "onboardings" | "merchant-members" | "association-repairs"
  | "orders" | "exceptions" | "refund-reviews"
  | "terminals"
  // 结算
  | "channel-bills" | "recon-diffs";

/** 三个一级入口（运营端支付菜单重构 2026-12-05 §3）：页头只列当前页签所在入口的页签 */
export type PayCenterSection = "settings" | "acquiring" | "settlement";

export interface PayCenterTab {
  key: PayCenterTabKey;
  perm: string;
  section: PayCenterSection;
  group: "channel" | "account" | "rule" | "access" | "ops" | "todo" | "merchant" | "trade" | "terminal" | "recon";
  zh: string;
  en: string;
}

/** 顺序 = 菜单顺序（docs 运营端支付菜单重构与服务端对接修复方案-2026-12-05 §3）；只列 near-pay v2 有接口的页面 */
export const PAY_CENTER_TABS: readonly PayCenterTab[] = [
  // ── 支付设置 ──
  { key: "channels", perm: "pay:channel:view", section: "settings", group: "channel", zh: "支付渠道", en: "Channels" },
  { key: "products", perm: "pay:product:view", section: "settings", group: "channel", zh: "支付产品", en: "Products" },
  { key: "adapters", perm: "pay:channel:view", section: "settings", group: "channel", zh: "渠道适配器", en: "Adapters" },
  { key: "channel-accounts", perm: "pay:channel-account:view", section: "settings", group: "account", zh: "渠道账户", en: "Channel accounts" },
  { key: "channel-account-transfers", perm: "pay:channel-account:view", section: "settings", group: "account", zh: "账户转移", en: "Account transfers" },
  { key: "refund-rules", perm: "pay:refund-rule:view", section: "settings", group: "rule", zh: "退款复核规则", en: "Refund review rules" },
  { key: "channel-costs", perm: "pay:channel-cost:view", section: "settings", group: "rule", zh: "渠道成本", en: "Channel costs" },
  { key: "settings", perm: "pay:channel:view", section: "settings", group: "rule", zh: "支付配置", en: "Payment settings" },
  { key: "data-scopes", perm: "pay:data-scope:view", section: "settings", group: "access", zh: "数据范围", en: "Data scope" },
  { key: "audit-events", perm: "pay:audit:view", section: "settings", group: "access", zh: "审计日志", en: "Audit log" },
  { key: "outbox-events", perm: "pay:outbox:view", section: "settings", group: "ops", zh: "结果推送", en: "Result pushes" },
  { key: "test-merchants", perm: "pay:merchant:manage", section: "settings", group: "ops", zh: "测试商户", en: "Test merchants" },
  // ── 收单业务 ──
  { key: "approvals", perm: "pay:approval:view", section: "acquiring", group: "todo", zh: "审核待办", en: "Approvals" },
  { key: "merchants", perm: "pay:merchant:view", section: "acquiring", group: "merchant", zh: "商户列表", en: "Merchants" },
  { key: "merchant-changes", perm: "pay:merchant:view", section: "acquiring", group: "merchant", zh: "商户变更", en: "Merchant changes" },
  { key: "stores", perm: "pay:store:view", section: "acquiring", group: "merchant", zh: "支付门店", en: "Stores" },
  { key: "onboardings", perm: "pay:onboarding:view", section: "acquiring", group: "merchant", zh: "渠道进件", en: "Onboarding" },
  { key: "merchant-members", perm: "pay:member:view", section: "acquiring", group: "merchant", zh: "商户成员", en: "Merchant members" },
  { key: "association-repairs", perm: "pay:merchant:view", section: "acquiring", group: "merchant", zh: "关联修复", en: "Association repairs" },
  { key: "orders", perm: "pay:order:view", section: "acquiring", group: "trade", zh: "支付订单", en: "Payments" },
  { key: "exceptions", perm: "pay:order:view", section: "acquiring", group: "trade", zh: "支付异常", en: "Exceptions" },
  { key: "refund-reviews", perm: "pay:refund-review:view", section: "acquiring", group: "trade", zh: "退款复核", en: "Refund review" },
  { key: "terminals", perm: "pay:terminal:view", section: "acquiring", group: "terminal", zh: "支付终端", en: "Terminals" },
  // ── 结算 ──（结算记录、资金流水、提现、出款等结算库运营接口出来再加）
  { key: "channel-bills", perm: "pay:order:view", section: "settlement", group: "recon", zh: "渠道账单", en: "Channel bills" },
  { key: "recon-diffs", perm: "pay:recon-diff:view", section: "settlement", group: "recon", zh: "对账差异", en: "Recon differences" },
];

export const PAY_CENTER_SECTION_LABEL: Record<PayCenterSection, { zh: string; en: string }> = {
  settings: { zh: "支付设置", en: "Payment settings" },
  acquiring: { zh: "收单业务", en: "Acquiring" },
  settlement: { zh: "结算", en: "Settlement" },
};

export const PAY_CENTER_GROUP_LABEL: Record<PayCenterTab["group"], { zh: string; en: string }> = {
  channel: { zh: "渠道与产品", en: "Channels & products" },
  account: { zh: "渠道账户", en: "Channel accounts" },
  rule: { zh: "规则", en: "Rules" },
  access: { zh: "权限与审计", en: "Access & audit" },
  ops: { zh: "运维", en: "Operations" },
  todo: { zh: "待办", en: "To-do" },
  merchant: { zh: "商户", en: "Merchants" },
  trade: { zh: "交易", en: "Transactions" },
  terminal: { zh: "终端", en: "Terminals" },
  recon: { zh: "对账", en: "Reconciliation" },
};

/**
 * 下架页签的旧书签（v2 后端已没有接口，§4）：转到承接它的页签；没有承接页的不在表里，按无权页签处理（回落到第一个有权页签）。
 */
export const REMOVED_TAB_REDIRECT: Readonly<Record<string, PayCenterTabKey>> = {
  refunds: "orders", attempts: "orders", access: "stores",
  credentials: "channel-accounts", "platform-keys": "channel-accounts",
  "approval-flows": "approvals",
};

/** 还等登记菜单点位的页签。2026-11-20 起菜单在本分支落地（V684 + platform-nav），已清空；以后新增页签先进这里。 */
export const PENDING_MENU: readonly PayCenterTabKey[] = [];

/**
 * 旧书签：商户、订单模块原来挂支付页签的地址（V671 的 href），打开时转到支付中心对应页签。
 * 菜单已不再指向它们（ops_payment_center_own_module.sql 执行后）。
 */
export const LEGACY_TAB_REDIRECT: Readonly<Record<"/merchants" | "/orders", Readonly<Record<string, PayCenterTabKey>>>> = {
  "/merchants": { payment: "merchants", "payment-onboarding": "onboardings", "payment-channels": "channels" },
  "/orders": { payments: "orders", "payment-exceptions": "exceptions" },
};

/**
 * 库里还没改址的旧菜单地址 → 支付中心页签。改 href 的脚本（docs/technical/pending-sql/ops_payment_center_own_module.sql，原定 V686）暂不在正式库执行：v1 运营端与 v2 共用菜单表，
 * v1 前端没有支付中心页，改了 v1 这 5 项会失效（2026-11-20 用户定：先兼容，v1 下线后再执行）。
 * 服务端菜单进前端时按这张表换成新地址；该脚本执行后库里就是新地址，这张表自然不再命中。
 */
export const LEGACY_MENU_HREFS: Readonly<Record<string, string>> = Object.fromEntries(
  Object.entries(LEGACY_TAB_REDIRECT).flatMap(([path, tabs]) => Object.entries(tabs).map(([tab, key]) => [`${path}?tab=${tab}`, `/payment-center?tab=${key}`])),
);

/** 服务端菜单（/ops/menu）里的旧支付地址换成支付中心页签；不改入参。 */
export function normalizeLegacyPaymentMenu(functions: MenuFunction[]): MenuFunction[] {
  return functions.map((fn) => (fn.points?.some((p) => p.href && LEGACY_MENU_HREFS[p.href])
    ? { ...fn, points: fn.points.map((p) => (p.href && LEGACY_MENU_HREFS[p.href] ? { ...p, href: LEGACY_MENU_HREFS[p.href] } : p)) }
    : fn));
}

/** 商户、订单页调用：旧书签带着支付页签进来时转到支付中心。 */
export function useLegacyPayTabRedirect(path: keyof typeof LEGACY_TAB_REDIRECT): void {
  const router = useRouter();
  const search = useSearchParams();
  useEffect(() => {
    const moved = LEGACY_TAB_REDIRECT[path][search.get("tab") ?? ""];
    if (moved) router.replace(payCenterHref(moved));
  }, [path, router, search]);
}

export function payCenterHref(key: PayCenterTabKey, params?: Record<string, string>): string {
  const extra = params ? Object.entries(params).map(([k, v]) => `&${encodeURIComponent(k)}=${encodeURIComponent(v)}`).join("") : "";
  return `/payment-center/?tab=${key}${extra}`;
}

/** 角色页里的「支付中心数据范围」只读栏（TDD-支付运营端经网关转发与权限下沉 §10 B2）。 */
export { RolePayScope } from "./role-pay-scope";
