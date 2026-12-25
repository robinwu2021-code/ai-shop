/**
 * 生成运营端权限配置的种子 SQL（V62 的数据部分）。
 *
 * 数据来自三处**已经在维护的真源**，一行都不手写：
 *   · lib/nav.ts       菜单树 = 功能与功能点、二级分组、需求编号
 *   · lib/perm-map.ts  UI 码 → 后端码，以及 UNIMPLEMENTED 标记
 *   · Perms.java       角色 → 后端码
 *
 * 手写的清单三个月后必然过期，而这份的口径与运营端界面**同源** ——
 * 界面看到什么，库里就是什么。
 */
import { readFileSync, writeFileSync } from 'node:fs';

/*
 * 路径相对**本文件**解析，不相对 cwd。
 * 相对 cwd 的话换个目录跑就是 ENOENT —— 而更坏的情况是碰巧读到同名的别的文件，
 * 那时它会安静地生成一份错的种子。
 */
const AT = (rel) => new URL(rel, import.meta.url);

/** 冻结的 href → point_code。首次生成这张表时它还不存在，用空表退化成纯派生。 */
const FROZEN = (() => {
  try {
    const src = readFileSync(AT('../lib/point-codes.ts'), 'utf8');
    const m = {};
    for (const x of src.matchAll(/^\s*"((?:[^"\\]|\\.)*)":\s*"([^"]+)"/gm))
      m[x[1].replace(/\\t/g, '\t')] = x[2];
    return m;
  } catch { return {}; }
})();
const nav = readFileSync(AT('../lib/nav.ts'), 'utf8');
const platformAliases = JSON.parse(readFileSync(AT('../lib/platform-menu-aliases.json'), 'utf8'));
const aliasByHref = new Map(platformAliases.map(a => [a.href, a]));
const pmSrc = readFileSync(AT('../lib/perm-map.ts'), 'utf8');
const permsJava = readFileSync(
  AT('../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/Perms.java'), 'utf8');

/**
 * href → **稳定的** point_code。
 *
 * 此前是按顺序编号（`OPS_MERCHANT_01`…），插一个叶子就让其后全部右移。
 * 而 `sys_role_point` 存的正是 point_code —— 编号一移，原本授权「认证标管理」的角色
 * 会静默变成授权「准入与保证金」：没有报错，且是**放宽**方向。
 * 运营自建角色的授权同样会跟着错位，而没有任何东西会发现。
 *
 * 改成从 href 派生之后，新增叶子只新增一行，既有授权一律不受影响。
 * href 在 nav.ts 里本来就唯一（nav.test.ts 有「叶子 href 在 section 内唯一」的守卫），
 * 所以派生结果天然唯一且稳定。
 *
 *   /merchants           → OPS_MERCHANT
 *   /merchants?tab=list  → OPS_MERCHANT__TAB_LIST
 *   /system?tab=authCode → OPS_SYSTEM__TAB_AUTHCODE
 */
const POINT_SEP = '__';

/**
 * **冻结表优先。**
 *
 * href 派生解决了「插入叶子让编号右移」，但没解决**搬家**：派生源里还留着一个会变的
 * 东西 —— section key（`function_code = OPS_<KEY>`）。把「门店主页」并进「商家治理」，
 * `OPS_STORE__TAB_TEMPLATE` 就变成 `OPS_MERCHANT__TAB_TEMPLATE`，
 * 而 `sys_role_point` 存的正是 point_code：既有授权要么静默失效，
 * 要么指向一个恰好同名的别的功能点。运营自建角色同样受影响，且没有任何东西会发现。
 *
 * 所以 2026-09-09 把已有的 point_code 一次性冻进 `lib/point-codes.ts`：
 * 老叶子按表取，新叶子仍按 href 派生并写回表（`nav.test.ts` 双向守着）。
 * 从此菜单怎么搬都不影响授权。
 */
export function pointCodeOf(functionCode, href, frozen = FROZEN) {
  /*
   * 查两次，顺序很重要：
   *
   * 1. `functionCode\thref` —— 只给**同一个 href 挂在两个 section 下**的那种。
   *    `/finance?tab=refund-back` 同时在售后治理与结算与资金里，库里本就是两个功能点，
   *    只按 href 查会把两行合成一个码，直接撞 sys_function_point 的主键。
   * 2. `href` —— 绝大多数叶子走这条。**它必须与 functionCode 无关**：
   *    冻结的全部意义就是「菜单怎么搬，码都不变」，而 functionCode = OPS_<SECTION_KEY>,
   *    section 一合它就变了。第一版只用 ① 做键，结果合并后 33 个码全部漂掉 ——
   *    键本身被它要防的那件事动到了。
   */
  const hit = frozen?.[`${functionCode}\t${href}`] ?? frozen?.[href];
  if (hit) return hit;
  return derivePointCode(functionCode, href);
}

export function derivePointCode(functionCode, href) {
  const [, qs] = href.split('?');
  const tab = new URLSearchParams(qs).get('tab');
  const view = new URLSearchParams(qs).get('view');
  const suffix = tab ? `TAB_${tab}` : view ? `VIEW_${view}` : '';
  // 大写 + 非字母数字归一成下划线：tab key 里出现 authCode / refund-back 这类写法
  const norm = (x) => x.replace(/[^A-Za-z0-9]+/g, '_').toUpperCase();
  return suffix ? `${functionCode}${POINT_SEP}${norm(suffix)}` : functionCode;
}

const q = (v) => v === null || v === undefined || v === '' ? 'NULL' : `'${String(v).replace(/'/g, "''")}'`;

// ── UI 码 → 后端码
const map = {};
for (const m of pmSrc.matchAll(/"([^"]+)":\s*(UNIMPLEMENTED|"([^"]+)")/g))
  map[m[1]] = m[2] === 'UNIMPLEMENTED' ? null : m[3];

// ── 菜单树
const secs = [];
for (const m of nav.matchAll(/key:\s*"(\w+)",\s*label:\s*"([^"]+)"([\s\S]*?)(?=key:\s*"\w+",\s*label:|$)/g)) {
  const body = m[3];
  const icon = (body.match(/icon:\s*"([^"]+)"/) || [])[1] || null;
  const href = (body.match(/href:\s*"([^"]+)"/) || [])[1] || null;
  const leaves = [...body.matchAll(/\{\s*href:\s*"([^"]+)",\s*label:\s*"([^"]+)",\s*perm:\s*"([^"]+)"([^}]*)\}/g)]
    .map((l) => ({
      href: l[1], label: l[2], perm: l[3],
      group: (l[4].match(/group:\s*"([^"]+)"/) || [])[1] || null,
      matrix: (l[4].match(/matrix:\s*"([^"]+)"/) || [])[1] || null,
      ready: /ready:\s*true/.test(l[4]),
      // 运行时开关（TDD-ops-功能开关与菜单状态）：关着时 /ops/menu 按未实现返回
      gated: (l[4].match(/gated:\s*"([^"]+)"/) || [])[1] || null,
    }));
  const modules = (body.match(/modules:\s*\[([^\]]*)\]/) || [])[1];
  secs.push({ key: m[1], label: m[2], icon, href, leaves,
              modules: modules ? [...modules.matchAll(/"([^"]+)"/g)].map(x => x[1]) : [m[1]] });
}

// Aliases extend the grant catalog without changing established NAV point identities.
for (const alias of platformAliases) {
  const section = secs.find(s => s.key === alias.functionKey);
  if (!section) throw new Error(`Unknown alias function ${alias.functionKey}`);
  section.leaves.push(alias);
}

// ── 角色 → 后端码（从 Java 源码抽，与 BizEndpointPermTest 同一手法）
const consts = {};
for (const m of permsJava.matchAll(/String\s+([A-Z_]+)\s*=\s*"([^"]+)"/g)) consts[m[1]] = m[2];
const roles = {};
const block = permsJava.slice(permsJava.indexOf('ROLE_PERMS = Map.'));
for (const m of block.matchAll(/Map\.entry\("([A-Z_]+)",\s*List\.of\(([\s\S]*?)\)\)/g)) {
  const codes = new Set();
  for (const lit of m[2].matchAll(/"(\*|[a-z][a-z:_-]*)"|\b([A-Z][A-Z_]+)\b/g)) {
    if (lit[1]) codes.add(lit[1]);
    else if (lit[2] && consts[lit[2]]) codes.add(consts[lit[2]]);
  }
  roles[m[1]] = [...codes];
}
const ROLE_NAME = { SUPER_ADMIN:'超级管理员', MERCHANT_BD:'商家运营', PRODUCT_OPS:'商品运营',
  CAMPAIGN_OPS:'活动运营', COMMUNITY_OPS:'社区运营', AUDITOR:'审核员', CS:'客服',
  FINANCE:'财务', RISK:'风控', ANALYST:'数据分析', TECH_OPS:'技术运维',
  BD:'商家运营', GOODS_OPS:'商品运营', SUPPORT:'客服' };

const out = [];
out.push('-- ⚠️ 由 ops-web/scripts/gen-perm-seed.mjs 生成，**请勿手改**。');
out.push('-- 真源：lib/nav.ts × lib/perm-map.ts × Perms.java —— 改了它们要重跑生成器。');
out.push('');

// functions + points
const points = [];
secs.forEach((s, si) => {
  const fc = `OPS_${s.key.toUpperCase()}`;
  out.push(`INSERT INTO sys_function (function_code, name, end_code, icon, href, sort, enabled, created_at, updated_at) VALUES (${q(fc)}, ${q(s.label)}, 'OPS', ${q(s.icon)}, ${q(s.href)}, ${(si + 1) * 10}, 1, NOW(), NOW());`);
  s.leaves.forEach((l, li) => {
    const back = map[l.perm];
    const status = back === undefined ? 'UNMAPPED' : back === null ? 'NOT_IMPLEMENTED' : 'IMPLEMENTED';
    const pc = aliasByHref.get(l.href)?.pointCode ?? pointCodeOf(fc, l.href);
    points.push({ pc, perm: back || null, status, sourcePoint: aliasByHref.get(l.href)?.sourcePoint, alias: aliasByHref.has(l.href) });
    out.push(`INSERT INTO sys_function_point (point_code, function_code, name, group_name, href, ui_perm_code, perm_code, backend_status, ui_ready, matrix_code, point_type, gated_by, sort, created_at, updated_at) VALUES (${q(pc)}, ${q(fc)}, ${q(l.label)}, ${q(l.group)}, ${q(l.href)}, ${q(l.perm)}, ${q(back)}, ${q(status)}, ${l.ready ? 1 : 0}, ${q(l.matrix)}, 'MENU', ${q(l.gated)}, ${(li + 1) * 10}, NOW(), NOW());`);
  });
});

/*
 * ── 页面内的按钮级授权（ACTION）──
 *
 * UI_PERM_MAP 有 64 个码，菜单只用到 54 个 —— 剩下 10 个挂在页面内的按钮上
 * （「编辑自提点」用 community:pickup:update → industry:manage）。
 *
 * **不收它们的话，库里「角色 → 权限码」的集合与 Perms.java 对不上**：
 * COMMUNITY_OPS 有 industry:manage，而没有任何功能点带这个码。
 * 一致性守卫第一次跑就是这么红的。
 */
/*
 * 已摘掉菜单入口、仍承载授权的点位（V761：旧「支付运营」8 页）。
 * 点位码与授权不变，只是不再是菜单；支付中心的别名还按其中两个继承授权。
 */
const RETIRED_MENU_POINTS = [
  ['OPS_FINANCE__PAY_ORDERS', '支付单', 'pay:order:view'],
  ['OPS_FINANCE__PAY_EXCEPTIONS', '支付异常', 'pay:order:view'],
  ['OPS_FINANCE__PAY_REFUNDS', '退款复核', 'pay:refund:view'],
  ['OPS_FINANCE__PAY_NOTIFIES', '业务通知', 'pay:log:view'],
  ['OPS_FINANCE__PAY_REQUEST_LOGS', '请求记录', 'pay:log:view'],
  ['OPS_FINANCE__PAY_QR_CODES', '收款码', 'pay:qr:manage'],
  ['OPS_FINANCE__PAY_APPS', '应用授权', 'pay:app:manage'],
  ['OPS_FINANCE__PAY_PLATFORM_KEYS', '平台密钥', 'sec:key:view'],
];
// Existing ACTION identities survive when a new alias begins using their permission.
const menuPerms = new Set([...secs.flatMap(s => s.leaves.map(l => l.perm)), ...RETIRED_MENU_POINTS.map(r => r[2])]);
menuPerms.delete('dashboard:overview:read');
/*
 * 权限码模块前缀 → function_code。
 *
 * ⚠️ 这里原先是 `prefixToFn[s.key]` —— 假设「section key 就是模块前缀」。
 * 合并菜单之后这条假设塌了：`inventory` / `group` / `growth` 不再是任何 section 的 key，
 * 于是它们的页面内操作点全部落进 `|| 'OPS_SYSTEM'` 的兜底，
 * 被归到「平台管理」下面 —— 库里不报错，只是那些权限点挂错了域。
 * 改成读 section.modules：一个 section 可以认领多个前缀。
 */
const prefixToFn = {};
secs.forEach(s => {
  const fc = `OPS_${s.key.toUpperCase()}`;
  for (const m of s.modules) prefixToFn[m] = fc;
});
/*
 * 一个前缀被多个 section 认领时（跨分区深链要求叶子前缀在本分区 modules 里），
 * 「后写者胜」会把操作点挂到最后那个借道的分区：merchant:* 的操作点曾因经营服务
 * 借了 merchant 前缀而落在 OPS_COMMERCE。**同名 section 优先**，没有同名的才按后写者。
 */
secs.forEach(s => {
  if (s.modules.includes(s.key)) prefixToFn[s.key] = `OPS_${s.key.toUpperCase()}`;
});
// system/ops 没有同名 section；设置移到首位后也不能被后面的跨域模块抢走 ACTION。
// 它们的既有权威归属是 iam，与侧栏显示顺序无关。
for (const prefix of ['system', 'ops']) prefixToFn[prefix] = prefixToFn.iam;
for (const alias of platformAliases) prefixToFn[alias.perm.split(':')[0]] ??= `OPS_${alias.functionKey.toUpperCase()}`;

let actionSeq = 0;
for (const [pc, name, ui] of RETIRED_MENU_POINTS) {
  const back = map[ui];
  actionSeq++;
  points.push({ pc, perm: back, status: 'IMPLEMENTED' });
  out.push(`INSERT INTO sys_function_point (point_code, function_code, name, group_name, href, ui_perm_code, perm_code, backend_status, ui_ready, matrix_code, point_type, gated_by, sort, created_at, updated_at) VALUES (${q(pc)}, 'OPS_FINANCE', ${q(name)}, '页面内操作', NULL, ${q(ui)}, ${q(back)}, 'IMPLEMENTED', 1, 'P-12.1', 'ACTION', NULL, ${900 + actionSeq}, NOW(), NOW());`);
}
for (const ui of Object.keys(map)) {
  if (menuPerms.has(ui)) continue;
  const back = map[ui];
  const status = back === null ? 'NOT_IMPLEMENTED' : 'IMPLEMENTED';
  /*
   * 归属：先按 UI 码的模块前缀，UI 前缀无主时退到**后端码**的前缀。
   * `category:manage` 是历史遗留的 UI 码（见 perm-map.ts），`category` 不是任何
   * section 的模块，而它的后端码是 `product:category:update` —— 按后端码算才归得对。
   * 两条都落空才进 OPS_SYSTEM；nav.test.ts 有一条守着「兜底不该被走到」。
   */
  const fc = prefixToFn[ui.split(':')[0]]
    || (back ? prefixToFn[back.split(':')[0]] : undefined)
    || 'OPS_SYSTEM';
  // ACTION 点同样改成稳定派生：按 UI 码，不按出现顺序
  const pc = `ACT${POINT_SEP}${ui.replace(/[^A-Za-z0-9]+/g, '_').toUpperCase()}`;
  actionSeq++;
  points.push({ pc, perm: back || null, status });
  out.push(`INSERT INTO sys_function_point (point_code, function_code, name, group_name, href, ui_perm_code, perm_code, backend_status, ui_ready, matrix_code, point_type, gated_by, sort, created_at, updated_at) VALUES (${q(pc)}, ${q(fc)}, ${q(ui)}, '页面内操作', NULL, ${q(ui)}, ${q(back)}, ${q(status)}, 1, NULL, 'ACTION', NULL, ${900 + actionSeq}, NOW(), NOW());`);
}

/*
 * ── 兜底：Perms.ROLE_PERMS 用到、但 UI_PERM_MAP 映射不出来的后端码 ──
 *
 * **不补这一段，授权会静默蒸发**。角色→功能点是靠 perm_code 对上的：
 * 一个后端码如果没有任何功能点带它，那条授权就无处安放，
 * 于是「库里角色→权限码」少掉一截，而**没有任何报错** ——
 * 表现是那个角色调某个接口 403，界面上什么线索都没有。
 *
 * 2026-08-12 实测：权限码从 16 个细化到 68 个之后，Perms.java 长出了 22 个
 * UI_PERM_MAP 里没有对应项的码，FINANCE 一个角色就丢了 9/16。
 *
 * 这些点标 ACTION：它们没有菜单入口（前端还没给这些码做界面），
 * 但**授权必须存在** —— 后端端点是真的，只是运营端还看不到它。
 *
 * 没有 sourcePoint 的别名只授给超管（见下面的 existing），不算承载点：
 * 技术运维的 pay:outbox:view 只有「结果推送」这个别名挂着，要补 ACT__PAY_OUTBOX_VIEW（V737 登记过）。
 */
const coveredBackend = new Set(points.filter(p => !p.alias || p.sourcePoint).map(p => p.perm).filter(Boolean));
const roleBackendCodes = new Set(Object.values(roles).flat().filter(c => c !== '*'));
for (const code of [...roleBackendCodes].filter(c => !coveredBackend.has(c)).sort()) {
  const fc = prefixToFn[code.split(':')[0]] || 'OPS_SYSTEM';
  const pc = `ACT${POINT_SEP}${code.replace(/[^A-Za-z0-9]+/g, '_').toUpperCase()}`;
  actionSeq++;
  points.push({ pc, perm: code, status: 'IMPLEMENTED' });
  out.push(`INSERT INTO sys_function_point (point_code, function_code, name, group_name, href, ui_perm_code, perm_code, backend_status, ui_ready, matrix_code, point_type, gated_by, sort, created_at, updated_at) VALUES (${q(pc)}, ${q(fc)}, ${q(code)}, '仅后端', NULL, NULL, ${q(code)}, 'IMPLEMENTED', 0, NULL, 'ACTION', NULL, ${900 + actionSeq}, NOW(), NOW());`);
}

out.push('');
// roles + role_point
Object.entries(roles).forEach(([code, granted], i) => {
  // 通配（超管）在角色上标出来 —— 库里没有 `*` 这个码，见 sys_role.wildcard 的注释
  const wildcard = granted.includes('*') ? 1 : 0;
  out.push(`INSERT INTO sys_role (role_code, name, end_code, builtin, wildcard, sort, created_at, updated_at) VALUES (${q(code)}, ${q(ROLE_NAME[code] || code)}, 'OPS', 1, ${wildcard}, ${(i + 1) * 10}, NOW(), NOW());`);
  for (const p of points) {
    /*
     * 三种情况，**必须分开判**：
     *   ① granted 含 * ............................. 超管，全给
     *   ② p.perm 在 granted 里 ...................... 正常授权
     *   ③ p.perm 为 NULL 且 backend 已实现 .......... 不受权限约束，谁都能用
     *
     * ⚠️ **未实现的功能点也是 perm=NULL，但那是「谁都不能用」** ——
     * 把两者一起当成「谁都能用」的话，BD 会在菜单上看到整个结算分区
     * （它的三个未实现叶子被当成免权限项授给了所有人）。
     * 方案里专门强调过这两个 NULL 是两回事，写生成器时自己先混了一次。
     *
     * 未实现项**只授给超管**：留着关联是为了「后端补齐那天翻个状态就能用」，
     * 而超管本来就该看到全部 —— 其余角色等那天按真实权限码重算。
     */
    const free = p.perm === null && p.status === 'IMPLEMENTED';
    const source = p.sourcePoint ? points.find(source => source.pc === p.sourcePoint) : undefined;
    const existing = !p.alias || !!source;
    const ok = granted.includes('*') || (existing && p.perm && granted.includes(p.perm)) || (existing && free);
    if (ok) out.push(`INSERT INTO sys_role_point (role_code, point_code, end_code, created_at, updated_at) VALUES (${q(code)}, ${q(p.pc)}, 'OPS', NOW(), NOW());`);
  }
});
out.push('');
out.push('-- 人员 × 角色：把 sys_ops_staff.roles 这个 JSON 列展开成行。');
out.push('-- JSON 列查不了「哪些人有 FINANCE 角色」，而那是权限审计最常问的一句。');
out.push('--');
out.push('-- ⚠️ 存量数据在这里展开；**新账号由 DevSeeder / setStaffRole 同步写**。');
out.push('--    只靠这条迁移的话，开发库里一行都插不出来 —— 员工是应用启动后才写的，');
out.push('--    迁移执行时 sys_ops_staff 还是空的。那一版的症状是「BD 登录后菜单全空」，');
out.push('--    而库里的角色配置看着完全正常。');
for (const code of Object.keys(roles)) {
  out.push(`INSERT INTO sys_role_member (end_code, subject_no, role_code, granted_at, created_at, updated_at) SELECT 'OPS', staff_no, ${q(code)}, UNIX_TIMESTAMP()*1000, NOW(), NOW() FROM sys_ops_staff WHERE deleted = 0 AND roles LIKE ${q('%"' + code + '"%')};`);
}
/*
 * ── `--markdown`：把同一份种子渲染成文档里的数据清单 ──
 *
 * **解析自己刚生成的 SQL**，而不是另走一遍数据。看着绕，但它保证了一件事：
 * 文档描述的就是种子本身，两者不可能对不上。
 * 此前那份清单是手写的，三个月后写着「68 个功能点」而库里已经 104 个 ——
 * 一份错的清单比没有清单更坏，因为人会照着它做判断。
 */
function renderMarkdown(sql) {
  const val = (line) => [...line.matchAll(/'((?:[^']|'')*)'|\b(NULL)\b/g)]
    .map((m) => (m[2] ? null : m[1].replace(/''/g, "'")));
  const fns = [], pts = [], rls = [], rps = [];
  for (const l of sql) {
    if (l.startsWith('INSERT INTO sys_function ')) fns.push(val(l));
    else if (l.startsWith('INSERT INTO sys_function_point ')) pts.push(val(l));
    else if (l.startsWith('INSERT INTO sys_role ')) rls.push(val(l));
    else if (l.startsWith('INSERT INTO sys_role_point ')) rps.push(val(l));
  }
  // 字段序与上面的 INSERT 一致
  const P = pts.map((v) => ({ code: v[0], fn: v[1], name: v[2], group: v[3], href: v[4],
                              ui: v[5], perm: v[6], status: v[7], matrix: v[8], type: v[9], gated: v[10] }));
  const menu = P.filter((x) => x.type === 'MENU');
  const notImpl = P.filter((x) => x.status === 'NOT_IMPLEMENTED');
  const L = [];
  L.push('<!-- BEGIN:generated · 由 `node ops-web/scripts/gen-perm-seed.mjs --doc` 产出，**请勿手改** -->');
  L.push('');
  L.push(`**${fns.length} 个功能 · ${P.length} 个功能点**（菜单项 ${menu.length} · 页面内操作 ${P.length - menu.length}）`
       + ` · 其中后端未实现 ${notImpl.length} · 二级分组 ${new Set(menu.map((x) => x.group).filter(Boolean)).size} 个`);
  L.push('');
  L.push('主导航固定为 **平台设置 → 平台商城 → 客户管理 → 商户管理（支付商户） → 订单中心**。以下是完整授权目录，保留原13功能及155菜单；另有10个明确的新路由别名。原业务入口由布局常驻的「完整功能目录」和全局搜索访问，不作为主侧栏一级。');
  L.push('');
  L.push('### `point_code` 是 href 派生的，不是序号');
  L.push('');
  L.push('`/merchants?tab=list` → `OPS_MERCHANT__TAB_LIST`。**这一条很重要**：');
  L.push('序号编码下插入一个叶子会让其后全部右移，而 `sys_role_point` 存的正是 `point_code`');
  L.push('—— 编号一移，既有授权会静默指向另一个功能，且是放宽方向。');
  L.push('');
  L.push('### sys_function（运营端 ' + fns.length + ' 行）');
  L.push('');
  L.push('| function_code | 名称 | 功能点 | 其中后端未实现 |');
  L.push('|---|---|--:|--:|');
  for (const f of fns) {
    const mine = P.filter((x) => x.fn === f[0]);
    const bad = mine.filter((x) => x.status === 'NOT_IMPLEMENTED').length;
    L.push(`| \`${f[0]}\` | ${f[1]} | ${mine.length} | ${bad ? '**' + bad + '**' : 0} |`);
  }
  L.push('');
  L.push('### sys_function_point（菜单项 ' + menu.length + ' 行）');
  L.push('');
  L.push('> 页面内操作（`ACTION`，' + (P.length - menu.length) + ' 行）不列：它们没有菜单入口，');
  L.push('> 存在的意义是**承载授权** —— 后端有码而运营端还没有界面的那些。');
  L.push('');
  L.push('| point_code | 分区 | 二级分组 | 功能点 | perm_code | 后端 |');
  L.push('|---|---|---|---|---|:--:|');
  for (const x of menu) {
    L.push(`| \`${x.code}\` | ${x.fn.replace('OPS_', '')} | ${x.group ?? '—'} | ${x.name} `
         + `| ${x.perm ? '`' + x.perm + '`' : '—'} | ${x.status === 'IMPLEMENTED' ? '✅' : '⚠️'} |`);
  }
  L.push('');
  L.push('### sys_role（' + rls.length + ' 行）与授权数');
  L.push('');
  L.push('| role_code | 名称 | 通配 | 功能点数 |');
  L.push('|---|---|:--:|--:|');
  // 角色行要取 wildcard 这个**数字**字段，而 val() 只抓引号串 —— 单独按位置解析
  for (const line of sql.filter((l) => l.startsWith('INSERT INTO sys_role '))) {
    const m = line.match(/VALUES \('([^']+)', '((?:[^']|'')*)', '[^']*', \d+, (\d+)/);
    if (!m) continue;
    const [, code, name, wildcard] = m;
    const n = rps.filter((x) => x[0] === code).length;
    L.push(`| \`${code}\` | ${name.replace(/''/g, "'")} | ${wildcard === '1' ? '✅' : ''} `
         + `| ${wildcard === '1' ? '全部' : n} |`);
  }
  L.push('');
  L.push('<!-- END:generated -->');
  return L.join('\n');
}

/**
 * 菜单 × 角色矩阵。**从 nav.ts × perm-map.ts × Perms.ROLE_PERMS 现算**。
 *
 * 这一节此前由 `scripts/gen-nav-matrix.mjs` 单独产出，而那份脚本自己抄了一张
 * 「角色 → 后端码」表。抄来的那张在两处独立地烂掉了：
 *   · 后端码停在细化之前（写 `merchant:audit`，现状是 `merchant:apply:audit`），
 *     于是 10 个非超管角色**每一格都算成「无权限」**；
 *   · 角色码 `MERCHANT_BD` / `PRODUCT_OPS` / `CS` 在 Perms.java 里根本不存在
 *     （真名是 `BD` / `GOODS_OPS` / `SUPPORT`）—— 11 列里 3 列的键名是虚构的。
 *
 * 而它照样跑得通、照样吐出 127 行一张很像样的表。**这是最难发现的坏法**：
 * 不报错、格式正确、数量对得上，只有结论是反的。而它的产物还被提议做 CI diff。
 * 合进来之后矩阵与权限种子共用同一个解析器 —— 种子对，它就对。
 */
function renderMatrix() {
  // 列序取 Perms.java 里的出场序：那是真源，谁增删角色它自己跟着走
  const cols = Object.keys(roles).map((r) => [r, ROLE_NAME[r] ?? r]);
  const cell = (perm, role) => {
    const back = map[perm];
    if (back === undefined) return '?';   // perm-map 里没登记 —— 按钮会神秘消失
    if (back === null) return '✕';        // 后端整块没做，对所有人隐藏（含超管）
    const g = roles[role] ?? [];
    return g.includes('*') || g.includes(back) ? '●' : '·';
  };

  const all = secs.flatMap((s) => s.leaves);
  const blocked = all.filter((l) => map[l.perm] === null);
  const unreg = all.filter((l) => map[l.perm] === undefined);
  const seen = cols.map(([r]) => all.filter((l) => cell(l.perm, r) === '●').length);

  const L = [];
  L.push('<!-- BEGIN:generated · 由 `node ops-web/scripts/gen-perm-seed.mjs --matrix` 产出，**请勿手改** -->');
  L.push('');
  L.push('主导航固定为 **平台设置 → 平台商城 → 客户管理 → 商户管理（支付商户） → 订单中心**。本表描述完整授权目录（原155项 + 10个规范别名），不是主侧栏一级清单。原业务授权与深链通过常驻完整功能目录保留。');
  L.push('');
  L.push('规范别名仅复用明确的原功能点授权；没有来源点的新能力只默认授给超级管理员。客户数据与会员、经营商家与支付商户保持独立权限。');
  L.push('');
  L.push('| 规范入口 | 冻结标识 | 授权来源点（无来源仅超管） |');
  L.push('|---|---|---|');
  for (const alias of platformAliases) L.push(`| \`${alias.href}\` | \`${alias.pointCode}\` | ${alias.sourcePoint ? '\`' + alias.sourcePoint + '\`' : '仅 SUPER_ADMIN'} |`);
  L.push('');
  L.push('## 1. 一眼看到的三件事');
  L.push('');
  L.push(`**① ${all.length} 个菜单项里，${blocked.length} 项对所有人隐藏**（含超管）—— 后端整域没开工。`);
  L.push('它们不是「配漏了」，而是 `perm-map.ts` 里标了 `UNIMPLEMENTED`：');
  L.push('**显示出来然后点出 404，比藏起来坏得多**。');
  L.push('');
  L.push('**② 每个角色实际看得到多少：**');
  L.push('');
  L.push(cols.map(([, n], i) => `${n} ${seen[i]}`).join(' | '));
  L.push('');
  L.push('数字小得难看的那几个是**如实反映**：后端零端点的域，给谁授权都看不到。');
  L.push('一个登录后只有两三行菜单的岗位，正是该被看见的事实。');
  L.push('');
  L.push(`**③ ${unreg.length} 项 UI 码未登记。** 这条是 \`perm-map.test.ts\` 那几条守卫的功劳 ——`);
  L.push('页面上用到的码必须在映射表里，漏一个的表现是「按钮神秘消失」。');
  L.push('');
  L.push('---');
  L.push('');
  L.push('## 2. 矩阵');
  L.push('');
  L.push('| 菜单分区 | 菜单项 | UI 权限码 | 后端码 | ' + cols.map((c) => c[1]).join(' | ') + ' |');
  L.push('|---|---|---|---|' + cols.map(() => ':--:').join('|') + '|');
  for (const s of secs) {
    if (!s.leaves.length) {
      L.push(`| **${s.label}** | *(无叶子)* | — | — | ` + cols.map(() => '○').join(' | ') + ' |');
      continue;
    }
    s.leaves.forEach((l, i) => {
      const back = map[l.perm];
      L.push(`| ${i ? '' : '**' + s.label + '**'} | ${l.label}${l.ready ? '' : ' 🚧'} `
           + `| \`${l.perm}\` | ${back === undefined ? '**未登记**' : back === null ? '*无*' : '`' + back + '`'} `
           + `| ${cols.map(([r]) => cell(l.perm, r)).join(' | ')} |`);
    });
  }
  L.push('');
  L.push('<!-- END:generated -->');
  return L.join('\n');
}

/**
 * 把生成块写回文档的标记之间。
 *
 * 找不到标记就**退出非零**，不是静默追加 —— 一份「本该被生成、实际没被生成」的文档
 * 与一份手写文档在磁盘上长得一模一样，而闸门比的是「跑完变没变」：
 * 静默不写等于每次都不变，那道闸门会永远绿着。
 */
function writeBack(rel, md) {
  const DOC = AT(rel);
  const cur = readFileSync(DOC, 'utf8');
  const b = cur.indexOf('<!-- BEGIN:generated');
  const e = cur.indexOf('<!-- END:generated -->');
  if (b < 0 || e < 0) {
    console.error(`${rel} 里找不到 <!-- BEGIN:generated --> / <!-- END:generated --> 标记`);
    process.exit(1);
  }
  writeFileSync(DOC, cur.slice(0, b) + md + cur.slice(e + '<!-- END:generated -->'.length));
  console.error(`已写回 ${rel.split('/').pop()}`);
}

const args = process.argv.slice(2);
if (args.includes('--emit-point-codes')) {
  /*
   * 生成 `lib/point-codes.ts`。**只在两种时候跑**：
   *   · 第一次冻结（2026-09-09）
   *   · 新增叶子之后补登记（老条目原样保留，不重算）
   * 平时不跑 —— 它的价值全在「不变」。
   */
  const lines = [];
  lines.push('// ⚠️ 由 `node scripts/gen-perm-seed.mjs --emit-point-codes` 生成，**只增不改**。');
  lines.push('//');
  lines.push('// 这是 `function_code + href` → point_code 的**冻结表**（键里的分隔符是制表符）。');
  lines.push('// 不按 href 单独做键：跨 section 深链会让同一个 href 出现在两个 function 下，');
  lines.push('// 库里本就是两个功能点，合成一个会撞 sys_function_point 的主键。');
  lines.push('// `sys_role_point` 存的就是 point_code，');
  lines.push('// 改动其中任何一行都会让既有角色授权（含运营自建角色）指向别的功能点 ——');
  lines.push('// 没有报错，而且是放宽方向。菜单怎么合并、怎么搬家，这张表都不动。');
  lines.push('//');
  lines.push('// 新增叶子：跑一次生成器，它会按 href 派生出新码并追加在末尾。');
  lines.push('// 删除叶子：**先确认库里没有指向它的授权**，再从表里删。');
  lines.push('export const POINT_CODES: Record<string, string> = {');
  const seen = {};
  const emitted = new Set();
  for (const s2 of secs) for (const l of s2.leaves.filter(l => !aliasByHref.has(l.href))) seen[l.href] = (seen[l.href] || 0) + 1;
  for (const s2 of secs) {
    const fc = `OPS_${s2.key.toUpperCase()}`;
    for (const l of s2.leaves.filter(l => !aliasByHref.has(l.href))) {
      // href 唯一 → 只按 href 做键，这样 section 合并/改名都不影响它
      const key = seen[l.href] > 1 ? `${fc}\t${l.href}` : l.href;
      lines.push(`  ${JSON.stringify(key)}: ${JSON.stringify(pointCodeOf(fc, l.href))},`);
      emitted.add(key);
    }
  }
  // Navigation consolidation does not revoke legacy routes or their existing role grants.
  for (const [key, code] of Object.entries(FROZEN)) if (!emitted.has(key)) {
    lines.push(`  ${JSON.stringify(key)}: ${JSON.stringify(code)},`);
    emitted.add(key);
  }
  lines.push('};');
  lines.push('');
  writeFileSync(AT('../lib/point-codes.ts'), lines.join('\n'));
  console.error(`已写出 ${emitted.size} 条 point_code`);
} else if (args.includes('--matrix')) {
  writeBack('../../docs/technical/design/运营端-动态菜单×角色矩阵.md', renderMatrix());
} else if (args.includes('--markdown') || args.includes('--doc')) {
  const md = renderMarkdown(out);
  if (args.includes('--doc')) {
    writeBack('../../docs/technical/design/权限配置落库-数据库设计与数据清单.md', md);
  } else {
    console.log(md);
  }
} else {
  console.log(out.join('\n'));
}
