import type { Role } from "./auth";
import { UI_PERM_MAP, UNIMPLEMENTED } from "./perm-map";

// 权限码 `<模块>:<资源>:<动作>`。模块前缀出现在 lib/nav.ts 的 NavSection.modules 里
// （一个 section 可以跨多个模块 —— 合并菜单之后是常态）
// （nav.test.ts 断言这条对应关系，改一处必须改两处）。
// 通配：'*' 全部；'merchant:*' 该模块全部。
//
// ⚠️ 这里只是**前端展示裁剪**。后端是权威（矩阵 §2.3：数据可见性由归属键裁剪，不靠前端隐藏）。
// ⚠️ 高危动作（授权/封禁/打款/分账/环境切换）单独发码，不要并进模块通配 —— 矩阵 §2.3 的
//    「高危权限」列就是这批；混进通配后「谁能动钱」在代码里就看不出来了。

const ROLE_PERMS: Record<Role, string[]> = {
  // 超管：账号、角色、权限、系统配置。全量。
  SUPER_ADMIN: ["*"],

  // 商品/类目运营：类目树、商品池、上下架、多语言文案
  PRODUCT_OPS: [
    "dashboard:overview:read",
    "product:*",
    "order:order:read",
    "content:material:read",
    "system:param:read",
    ],

  // 活动运营：券、满减、限时、拼团、新人礼、皮肤下发
  CAMPAIGN_OPS: [
    "dashboard:overview:read",
    "marketing:*",
    "growth:fission:read", "growth:fission:update",
    "group:campaign:read", "group:campaign:audit",
    "product:sku:read",
    "content:*",
    "system:theme:update",
  ],

  // 社区运营：社区网格、自提点建档与启停、履约调度
  COMMUNITY_OPS: [
    "dashboard:overview:read",
    "community:*",
    "fulfillment:*",
    "order:order:read",
    "merchant:merchant:read",
  ],

  // 商家运营（BD）：商家拉新与入驻审核、资质、类目授权、求团人肉撮合
  MERCHANT_BD: [
    "dashboard:overview:read",
    "merchant:merchant:read", "merchant:apply:audit", "merchant:category:grant",
    "merchant:verify:grant", "merchant:merchant:ban",
    "store:page:read", "store:qrcode:export",
    "group:demand:read", "group:demand:assign",
    "community:community:read",
    "product:sku:read",
    ],

  // 审核员：商品、评价、内容、凭证、图片审核（只看待审队列，无封禁权）
  AUDITOR: [
    "dashboard:overview:read",
    "product:sku:read", "product:sku:audit",
    "review:review:read", "review:review:audit", "review:score:update",
    "content:material:read", "content:material:audit",
    "store:page:read", "store:page:audit",
    "merchant:merchant:read",
  ],

  // 客服：工单、争议介入、代客操作、退款审批（阈值内）
  CS: [
    "dashboard:overview:read",
    "order:order:read", "order:order:export", "order:order:modify", "order:order:proxy",
    "aftersale:ticket:read", "aftersale:ticket:handle", "aftersale:refund:approve",
    "message:ticket:read", "message:ticket:handle", "message:faq:update",
    "review:review:read",
    "merchant:merchant:read",
    "fulfillment:redeem:read",
    // 支付运营端：只读
    "pay:order:view", "pay:dispute:view",
    ],

  // 财务/结算：分账、结算单、放款、发票、个税代扣（唯一持有打款/分账码的角色）。提现审批 2026-10-09 退役
  FINANCE: [
    "dashboard:overview:read",
    "finance:settle:read", "finance:settle:execute",
    "finance:invoice:read", "finance:rate:update",
    "order:order:read", "order:order:export",
    "aftersale:ticket:read",
    "merchant:merchant:read",
    // 支付运营端（S9）：看支付单、复核退款、看业务通知；处置异常与重推不给
    "pay:order:view", "pay:refund:view", "pay:refund:review", "pay:log:view",
    // 资金结算六页与争议查看
    "pay:funds:view", "pay:settlement:view", "pay:settle-rule:view", "pay:settlement:manage", "pay:dispute:view",
  ],

  // 风控：刷单、异常裂变、恶意退款、黑名单（可拦截、封禁）
  RISK: [
    "dashboard:overview:read",
    "risk:*",
    "growth:attribution:read",
    "order:order:read",
    "merchant:merchant:read", "merchant:merchant:ban",
    "community:pickup:read",
    // 支付运营端：收款限制、争议案件，支付单只读
    "pay:restriction:view", "pay:restriction:manage", "pay:dispute:view", "pay:dispute:manage", "pay:order:view",
    ],

  // 数据分析：只读脱敏，无任何写权
  ANALYST: [
    "dashboard:*",
    "order:order:read",
    "merchant:merchant:read",
    "finance:settle:read",
    "growth:attribution:read",
    "product:sku:read",
    "community:community:read",
  ],

  // 技术运维：配置、灰度、日志、Mock 开关、发版
  TECH_OPS: [
    "dashboard:overview:read",
    "system:*",
    "message:template:read", "message:template:update",
    "order:pay:read", "order:pay:repair",
    "growth:attribution:read",
    // 支付运营端：推送失败查看与重发，支付单只读
    "pay:outbox:view", "pay:outbox:retry", "pay:order:view",
  ],

  // 元器件负责人（V371）：元器件后台全部（询报价、供应商、料号与库存、基础数据）+ 工作台，电商其余不碰
  ELEC_ADMIN: ["dashboard:overview:read"],
};

function match(pattern: string, code: string): boolean {
  if (pattern === code) return true;
  if (pattern.endsWith("*")) return code.startsWith(pattern.slice(0, -1));
  return false;
}

/**
 * 按钮/操作级鉴权。**以后端下发的 perms 为准**。
 *
 * <p>前端的 UI 码（45 个，`模块:对象:动作`）与后端的权限码（14 个，`对象:动作`）
 * 粒度不同，先经 {@link UI_PERM_MAP} 翻译再查 —— 直接拿 UI 码去比后端 perms
 * 会全判 false，表现是**整个运营端所有按钮都消失**。
 *
 * <p>三种判 false 的情况，含义各不相同，但对用户是同一件事（看不见入口）：
 * <ul>
 *   <li>没登录 / perms 为空 —— 本来就该什么都看不见</li>
 *   <li>映射到 UNIMPLEMENTED —— 后端还没这块能力，入口不该存在</li>
 *   <li>后端 perms 里没有 —— 这个角色确实没被授权</li>
 * </ul>
 *
 * <p><b>映射表里查不到的码判 false 并告警</b>：那是漏登记，
 * 而漏登记的默认值必须是拒绝 —— 默认放行的话，一个手滑的新码会静默开一个口子。
 */
export function can(perms: string[] | undefined, code: string): boolean {
  if (!perms?.length) return false;

  /*
   * **先查映射，后判通配**。反过来的话超管会看到 UNIMPLEMENTED 的入口 ——
   * 而那些端点根本不存在，他点下去同样 404。
   * 「超管什么都能做」说的是权限，不是「后端还没写的功能他也能用」。
   */
  const mapped = UI_PERM_MAP[code];
  if (mapped === undefined) {
    // 漏登记。守卫（perm-map.test.ts）会在 CI 拦住，这里是运行时兜底
    if (process.env.NODE_ENV !== "production") {
      console.warn(`[perm] UI 码未登记进 UI_PERM_MAP，按无权限处理：${code}`);
    }
    return false;
  }
  if (mapped === UNIMPLEMENTED) return false;
  if (perms.includes("*")) return true; // 超管通配
  return perms.some((p) => match(p, mapped));
}

/**
 * 模块级（导航/页面）：这个模块下有没有任何一个 UI 码是放行的。
 *
 * <p>按 UI 码前缀找，逐个走 {@link can} —— 不直接拿模块名去比后端 perms：
 * 两边的模块划分不一样（前端 17 个模块，后端没有模块概念），比不上。
 */
export function canModule(perms: string[] | undefined, module: string): boolean {
  if (!perms?.length) return false;
  const prefix = module.toLowerCase() + ":";
  const codes = Object.keys(UI_PERM_MAP).filter((ui) => ui.toLowerCase().startsWith(prefix));
  /*
   * **这个模块下一个受控码都没有 = 它不受权限约束**（看板就是这样：
   * 登录后的首页，人人可见）。返回 false 的话，所有人登录后落到空导航。
   *
   * 与「UNIMPLEMENTED 不可见」不冲突：那是「这块能力后端没有」，
   * 这是「这块本来就不需要权限」。两者都不该靠 canModule 猜。
   */
  if (!codes.length) return true;
  // 超管也不例外：整域未开工的模块，菜单不该出现
  return codes.some((ui) => can(perms, ui));
}

/**
 * 角色 → **后端权限码**。逐字镜像后端 `Perms.ROLE_PERMS`。
 *
 * <p>为什么前端也要有一份：登录时后端会下发 `staff.perms`，判权用的是那个 ——
 * 这张表只在**没有真实登录态的地方**用：mock 登录、以及导航守卫里
 * 「这个菜单至少有一个角色能看见吗」这类断言。
 *
 * <p><b>它会漂移</b>，所以 `perm-map.test.ts` 直接读 Java 源码比对。
 * 不比对的话，后端给某个角色加了权限而这里没跟上，
 * 表现是「守卫说这个菜单没人能看见，而实际上有人能」——
 * 一条会让人删掉好功能的假警报。
 */
export const BACKEND_ROLE_PERMS: Record<string, string[]> = {
  SUPER_ADMIN: ["*"],
  MERCHANT_BD: ["aftersale:refund:read", "aftersale:ticket:read", "community:community:read", "dashboard:overview:read", "group:demand:assign", "group:demand:read", "growth:attribution:read", "merchant:apply:audit", "merchant:apply:onbehalf", "merchant:category:grant", "merchant:category:read", "merchant:fulfillment:update", "merchant:merchant:ban", "merchant:merchant:nudge", "merchant:merchant:read", "merchant:mode:read", "merchant:mode:update", "merchant:verify:grant", "order:order:read", "store:page:audit"],
  // member:*（P8）：**看名单与人档，不含看完整号与合并** ——
  // 后四位够他判断「这个人是谁家的会员」；还原成真实号码是申诉处置的事
  PRODUCT_OPS: ["aftersale:refund:read", "aftersale:ticket:read", "community:community:read", "dashboard:overview:read", "group:campaign:audit", "group:campaign:read", "inventory:credential:read", "inventory:stock:read", "marketing:campaign:read", "marketing:campaign:update", "marketing:coupon:issue", "marketing:coupon:read", "marketing:coupon:update", "marketing:slot:read", "member:member:read", "member:person:read", "merchant:merchant:read", "order:order:read", "product:category:read", "product:category:update", "product:sku:audit", "product:sku:read", "product:spec:read", "product:spec:update", "product:std:read", "product:std:update", "product:topic:read", "product:topic:update"],
  CS: ["aftersale:refund:approve", "aftersale:refund:read", "aftersale:ticket:handle", "aftersale:ticket:read", "community:community:read", "dashboard:overview:read", "message:template:read", "message:template:update", "message:ticket:handle", "message:ticket:read", "order:order:modify", "order:order:proxy", "order:order:read", "pay:dispute:view", "pay:order:view", "review:review:audit", "review:review:read", "review:score:read", "review:score:update"],
  CAMPAIGN_OPS: ["aftersale:refund:read", "aftersale:ticket:read", "community:community:read", "content:material:audit", "content:material:read", "content:material:update", "dashboard:overview:read", "group:campaign:audit", "group:campaign:read", "growth:attribution:read", "growth:attribution:update", "growth:fission:read", "growth:fission:update", "marketing:campaign:read", "marketing:campaign:update", "marketing:coupon:issue", "marketing:coupon:read", "marketing:coupon:update", "marketing:slot:read", "marketing:slot:update", "order:order:read"],
  COMMUNITY_OPS: ["aftersale:refund:read", "aftersale:ticket:read", "community:community:read", "community:community:update", "community:pickup:read", "community:pickup:update", "community:region:read", "community:region:update", "dashboard:overview:read", "fulfillment:batch:read", "fulfillment:logistics:read", "fulfillment:logistics:replay", "fulfillment:redeem:read", "fulfillment:rule:update", "order:order:read", "system:industry:read", "system:industry:update"],
  AUDITOR: ["community:community:read", "content:material:audit", "content:material:read", "content:material:update", "dashboard:overview:read", "inventory:credential:read", "inventory:stock:read", "product:sku:audit", "product:sku:read", "review:review:audit", "review:review:read", "review:score:read", "review:score:update"],
  FINANCE: ["aftersale:refund:approve", "aftersale:refund:read", "aftersale:ticket:read", "dashboard:overview:read", "finance:invoice:read", "finance:invoice:verify", "finance:payout:execute", "finance:rate:read", "finance:rate:update", "finance:recon:read", "finance:recon:resolve", "finance:settle:execute", "finance:settle:read", "merchant:admission:read", "merchant:admission:update", "order:order:read", "pay:dispute:view", "pay:funds:view", "pay:log:view", "pay:order:view", "pay:refund:review", "pay:refund:view", "pay:settle-rule:view", "pay:settlement:manage", "pay:settlement:view", "system:param:read"],
  RISK: ["aftersale:refund:read", "aftersale:ticket:read", "dashboard:overview:read", "order:order:read", "pay:dispute:manage", "pay:dispute:view", "pay:order:view", "pay:restriction:manage", "pay:restriction:view", "risk:blacklist:read", "risk:blacklist:update", "risk:event:handle", "risk:event:read", "risk:rule:read", "risk:rule:update"],
  ANALYST: ["community:community:read"],
  TECH_OPS: ["iam:audit:read", "system:param:read", "system:param:update", "system:theme:read", "system:theme:update",
    "system:media:read", "system:media:purge",
    "system:job:read", "system:job:manage",
    "pay:order:view", "pay:outbox:retry", "pay:outbox:view"],
  ELEC_ADMIN: ["dashboard:overview:read"],
};

/** 这个角色实际拿到的后端权限码。没有登录态时用它推算 */
export function backendPermsOf(role: Role | undefined): string[] {
  return role ? (BACKEND_ROLE_PERMS[role] ?? []) : [];
}

/** 测试与「角色-权限对照」页用；页面不要直接读它做鉴权，走 can()。 */
export function permsOf(role: Role): string[] {
  return ROLE_PERMS[role] ?? [];
}

/**
 * 这个角色在**前端本地角色表**里有没有某个 UI 码。
 *
 * <p><b>只用于展示</b>（dev 的「角色 × 权限对照」页）。判权走 {@link can} ——
 * 它读的是后端下发的 perms，而这张本地表只是「设计上这个岗位该有什么」的记录。
 *
 * <p>两者会不一致，而<b>不一致本身就是要看的东西</b>：
 * 本地表说 BD 能改类目、后端没给他 category:manage，那要么是后端漏配，
 * 要么是本地表过期了。分成两个函数，就是为了让这种不一致看得见而不是被抹平。
 */
export function roleHas(role: Role | undefined, code: string): boolean {
  if (!role) return false;
  return ROLE_PERMS[role]?.some((p) => match(p, code)) ?? false;
}

/** 同上，模块级。仅供对照页展示 */
export function roleHasModule(role: Role | undefined, module: string): boolean {
  if (!role) return false;
  return ROLE_PERMS[role]?.some((p) => p === "*" || p === module || p.startsWith(module + ":")) ?? false;
}

export const ROLE_LABEL: Record<Role, string> = {
  SUPER_ADMIN: "超级管理员",
  PRODUCT_OPS: "商品运营",
  CAMPAIGN_OPS: "活动运营",
  COMMUNITY_OPS: "社区运营",
  MERCHANT_BD: "商家运营",
  AUDITOR: "审核员",
  CS: "客服",
  FINANCE: "财务",
  RISK: "风控",
  ANALYST: "数据分析",
  TECH_OPS: "技术运维",
  ELEC_ADMIN: "元器件负责人",
};

/** 高危权限码：矩阵 §2.3「高危权限」列。发布前要能一眼数清谁持有它们。 */
export const CRITICAL_PERMS = [
  "iam:role:grant",
  /*
   * 测试号固定验证码白名单的写码。**这是全系统最危险的一个** ——
   * 白名单里每一行都是一把能登进那个手机号账号的钥匙。
   * 它一个角色都没配（只有超管的通配能到），列在这里是为了让发布前
   * 「谁持有高危码」那一份清单数得到它。
   */
  "system:testphone:update",
  // 抬高 App 最低支持版 = 低于它的全部商户 App 立刻停写（TDD-商户App问题回报与版本 P5）
  "system:app-version:update",
  // 停用一条接口 = 所有人都访问不了它（TDD-网关层与统一权限 §2.23）
  "system:api-resource:update",
  "merchant:merchant:ban",
  "finance:settle:execute",
  "risk:blacklist:update",
  "system:env:switch",
] as const;
