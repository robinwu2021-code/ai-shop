// 菜单 ↔ 功能点：两边必须一一对应，且「后端有能力、前端没做页面」的缺口只降不升。
//
// **为什么需要它**：这个对应关系是 `gen-perm-seed.mjs` 生成出来的
// （`nav.ts × perm-map.ts × Perms.java`），生成那一刻是对的。之后：
//
//   · 改 `nav.ts` 加一个菜单项，不重跑生成器 + 不出迁移 → 库里没有这个功能点
//     → **那一项对所有非超管不可见，而没有任何东西报错**
//   · 反过来删一个菜单项 → 库里留下孤儿功能点，配角色时还能勾到，勾了没用
//
// 前者是这个仓库反复出现的形状里最难查的一种：页面在、路由在、代码在，
// 就是看不见 —— 而看不见的原因在另一个仓库层（数据库种子）。
//
// 守卫读**迁移文件**而不是数据库：CI 里没有库，而迁移就是库的真源。
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

const ROOT = join(import.meta.dirname, "../../..");
const MIGRATION_DIR = join(ROOT, "backend/shop-app/src/main/resources/db/migration");
/**
 * 可插拔模块把自己的菜单行放在模块迁移里（发票 V10：打包排除时菜单随表一起不存在），一并扫。
 * 主应用在前、模块在后，与 Flyway 的执行先后无关 —— 这里只收 INSERT / UPDATE / DELETE 的字面值。
 */
const MODULE_MIGRATION_DIRS = [join(ROOT, "backend/invoice/invoice-domain/src/main/resources/db/invoice")];
const MIGRATION_FILES = [MIGRATION_DIR, ...MODULE_MIGRATION_DIRS].flatMap((dir) =>
  readdirSync(dir).sort().filter((f) => f.endsWith(".sql")).map((f) => join(dir, f)));

/** 从所有迁移里收 sys_function_point 的 INSERT（V62 建 78 个，V64 补 24 个） */
function seededPoints() {
  const out: { pointCode: string; functionCode: string; group: string | null; href: string | null;
               ui: string | null; type: string }[] = [];
  for (const f of MIGRATION_FILES) {
    const sql = readFileSync(f, "utf8");
    // 列序见 V62：point_code, function_code, name, group_name, href,
    //             ui_perm_code, perm_code, backend_status, ui_ready,
    //             matrix_code, point_type, sort, ...
    //
    // **三种写法都要认**，每一种都真实出现过，而认漏一种的代价是一样的：
    // 守卫指着一个**已经登记好**的菜单喊缺，照着它去补会插出重复行。
    //   ① 裸 `VALUES (…)` 单行            —— V62 / V64 的写法
    //   ② `SELECT … FROM DUAL WHERE NOT EXISTS` —— V74 起的可重入写法
    //      （裸 VALUES 撞上 uk_point 就是 1062，迁移重跑必炸）
    //   ③ **多行、多元组** `VALUES\n (…),\n (…),\n (…);` —— V261 / V271 的写法
    //   ④ `INSERT IGNORE INTO`                —— V154 / V271 的写法
    //
    // 此前只认 ①②，且分隔符写死成一个空格：于是 ③ 里除第一行外全部消失，
    // 连带 `INSERT INTO sys_function_point` 与列清单之间换行的那些也整条消失。
    // 2026-08-29 实测：9 条「只在 nav 里」中有 4 条是这么来的假报。
    //
    // 所以这里不再用一条大正则啃整条语句，而是**先切出 INSERT 的值区，再逐元组扫**。
    for (const head of sql.matchAll(/INSERT\s+(?:IGNORE\s+)?INTO sys_function_point\s*\(([^)]*)\)\s*(VALUES|SELECT)/g)) {
      const from = head.index! + head[0].length;
      const stmtEnd = sql.indexOf(";", from);
      const payload = sql.slice(from, stmtEnd < 0 ? sql.length : stmtEnd);
      // SELECT 形式只有一组值，且后面跟着 FROM DUAL WHERE …；截到 FROM 为止
      const columns = head[1].split(",").map((c) => c.trim());
      const body = head[2] === "SELECT"
        ? "(" + payload.slice(0, payload.search(/\b(?:FROM|WHERE)\b/) < 0 ? payload.length
                                : payload.search(/\b(?:FROM|WHERE)\b/)) + ")"
        : payload;
      // **先把 NOW() 换掉再切元组**：它自带一对括号，不换的话
      // `\(([^()]*)\)` 会先匹配上 `NOW()` 的那对，整条语句一个元组都切不出来。
      // （守卫自己那条「一个功能点都没解析到」的对照量当场抓到了这个，
      //   否则这次改动会让它静默地永远绿。）
      for (const tuple of body.replace(/NOW\(\)/g, "NOW").matchAll(/\(([^()]*)\)/g)) {
        const cells = tuple[1].split(",").map((c) => c.trim());
        if (cells.length < 12) continue;   // 不是功能点那一组（列少了就不是）
        const lit = (v: string) => (v === "NULL" ? null : v.replace(/^'|'$/g, ""));
        const cell = (name: string) => {
          const i = columns.indexOf(name);
          return i < 0 ? null : lit(cells[i]);
        };
        out.push({
          pointCode: cell("point_code")!,
          functionCode: cell("function_code")!,
          group: cell("group_name"),
          href: cell("href"),
          ui: cell("ui_perm_code"),
          type: cell("point_type") ?? "MENU",
        });
      }
    }
  }
  /*
   * **撤掉的点要减掉**（2026-10-09 第一次撤菜单点：V392 撤「提现审批」）。
   * 只认 INSERT 的话，撤掉的点会被报成「只在库里」—— 而那条迁移正是按守卫自己的提示出的。
   * 认 `DELETE FROM sys_function_point WHERE point_code = '…'` 这一种写法；
   * 撤点一律写成这个形状，别写 IN (…) 或拼条件，否则这里认不到、守卫照红。
   */
  // Existing menu points may move without losing role grants (V426).
  // Apply literal href updates to the original point, rather than pretending
  // INSERT is the only way a menu can change.
  for (const f of MIGRATION_FILES) {
    const sql = readFileSync(f, "utf8");
    // V665/V667 preserve grants while moving several point identities to one destination.
    for (const m of sql.matchAll(/UPDATE\s+sys_function_point\s+SET\s+([^;]+?)\s+WHERE\s+point_code\s*(?:=\s*'([^']+)'|IN\s*\(([^)]*)\))/g)) {
      const href = /\bhref\s*=\s*'([^']+)'/.exec(m[1]!);
      const codes = m[2] ? [m[2]] : [...m[3]!.matchAll(/'([^']+)'/g)].map(c => c[1]!);
      if (href) for (const p of out) if (codes.includes(p.pointCode)) p.href = href[1]!;
      // V761：摘掉菜单入口、保留点位承载的授权 —— 降成页面内操作，不再是菜单
      if (/\bpoint_type\s*=\s*'ACTION'/.test(m[1]!)) for (const p of out) if (codes.includes(p.pointCode)) p.type = "ACTION";
    }
  }
  const removed = new Set<string>();
  const removedFunctions = new Set<string>();
  for (const f of MIGRATION_FILES) {
    const sql = readFileSync(f, "utf8");
    for (const m of sql.matchAll(/DELETE\s+FROM\s+sys_function_point\s+WHERE\s+point_code\s*=\s*'([^']+)'/g)) {
      removed.add(m[1]);
    }
    // Bulk soft-retirement preserves historical rows but removes their menu points from the live catalog.
    for (const m of sql.matchAll(/UPDATE\s+sys_function_point\s+SET\s+[^;]*?\bdeleted\s*=\s*1[^;]*?\bWHERE\s+point_code\s+IN\s*\(([^)]*)\)/g)) {
      for (const point of m[1]!.matchAll(/'([^']+)'/g)) removed.add(point[1]!);
    }
    // A soft-retirement by function_code also retires each child menu point.
    for (const m of sql.matchAll(/UPDATE\s+sys_function_point\s+SET\s+[^;]*?\bdeleted\s*=\s*1[^;]*?\bWHERE\s+function_code\s*=\s*'([^']+)'/g)) {
      removedFunctions.add(m[1]);
    }
  }
  /*
   * 撤点按 **href** 连带清掉同 href 的旧码：V62 用顺序编号（OPS_FINANCE_05）、V72 换成按 href 派生
   * 并整体重建（先 DELETE … LIKE 'OPS\_%' 再 INSERT）。这里只认 INSERT，不模拟那次整体重建，
   * 于是同一个 href 在 `out` 里有两条 —— 只减掉新码那条，旧码那条还会把 href 报成「只在库里」。
   */
  const removedHrefs = new Set(out.filter((p) => removed.has(p.pointCode)).map((p) => p.href));
  /*
   * 连带清理**只针对 V62 那批顺序编号旧码**（OPS_XXX_05 这种）。
   * 按 href 派生的现行码不连带：V658 撤售后治理下重复的「退款分账」（OPS_AFTERSALE__TAB_REFUND_BACK），
   * 经营财务那条 OPS_FINANCE__TAB_REFUND_BACK 与它同 href 却仍在用 —— 一并减掉就成了「只在 nav 里」。
   */
  const legacySequential = (code: string) => /^OPS_[A-Z]+_\d+$/.test(code);
  return out.filter((p) => !removed.has(p.pointCode) && !removedFunctions.has(p.functionCode)
    && !(p.href && removedHrefs.has(p.href) && legacySequential(p.pointCode)));
}

/** nav.ts 里的叶子（有 href + label 的那些） */
function navLeaves() {
  const src = readFileSync(join(ROOT, "ops-web/lib/nav.ts"), "utf8");
  // platformCatalog includes canonical aliases as well as the retained business NAV.
  const aliases = JSON.parse(readFileSync(join(ROOT, "ops-web/lib/platform-menu-aliases.json"), "utf8")) as { href: string }[];
  const payment = readFileSync(join(ROOT, "ops-web/app/payment-center/module.ts"), "utf8");
  const tabs = payment.split("export const PAY_CENTER_TABS:")[1]!.split("];")[0]!;
  const pages = [...tabs.matchAll(/\{\s*key: "([^"]+)"/g)].map(m => `/payment-center?tab=${m[1]}`);
  return [...src.matchAll(/\{\s*href:\s*"([^"]+)",\s*label:/g)].map((m) => m[1]).concat(aliases.map(a => a.href), pages);
}

/**
 * 库里还没改址的旧支付菜单 → 支付中心页签（ops-web/app/payment-center/module.ts 的 LEGACY_TAB_REDIRECT）。
 * 改 href 的原 V686 暂缓在 docs/technical/pending-sql/，前端进菜单时按这张表换址；
 * 那条 SQL 执行并删掉这张表后，这里解析为空，守卫回到只看迁移。
 */
function legacyPaymentMenuHrefs(): Record<string, string> {
  const src = readFileSync(join(ROOT, "ops-web/app/payment-center/module.ts"), "utf8");
  const block = /LEGACY_TAB_REDIRECT[^=]*=\s*\{([\s\S]*?)\n\};/.exec(src)?.[1] ?? "";
  const out: Record<string, string> = {};
  for (const m of block.matchAll(/"(\/[a-z-]+)":\s*\{([^}]*)\}/g)) {
    for (const t of m[2]!.matchAll(/"?([a-z-]+)"?:\s*"([a-z-]+)"/g)) out[`${m[1]}?tab=${t[1]}`] = `/payment-center?tab=${t[2]}`;
  }
  return out;
}

describe("菜单 ↔ 功能点", () => {
  it("★★★ nav 的每个叶子在库里都有功能点，反之亦然", () => {
    const nav = new Set(navLeaves());
    const legacy = legacyPaymentMenuHrefs();
    const seeded = new Set(
      seededPoints().filter((p) => p.type === "MENU" && p.href).map((p) => legacy[p.href!] ?? p.href!),
    );
    expect(seeded.size, "一个功能点都没解析到，迁移里的 INSERT 列序变了？").toBeGreaterThan(50);

    const onlyNav = [...nav].filter((h) => !seeded.has(h)).sort();
    // 近端支付中心由 PAY_CENTER_TABS 提供。独立支付服务的授权点不在本地导航内。
    const external = new Set(
      "access alert-events alert-rules api-catalog app-applications approval-flows apps attempts channel-callbacks channel-calls clearing-details commission-rules credentials disputes fund-accounts fund-ledger fund-summary ledger-entries payouts platform-keys refunds request-logs restrictions settlement-rules settlements sv-accounts sv-transactions withdrawals".split(" ").map(k => `/payment-center?tab=${k}`),
    );
    for (const href of external) {
      expect(seeded.has(href), href).toBe(true);
      expect(nav.has(href), href).toBe(false);
    }
    const onlyDb = [...seeded].filter(h => !nav.has(h) && !external.has(h)).sort();

    expect(
      { 只在nav里: onlyNav, 只在库里: onlyDb },
      "菜单与库里的功能点对不上了。\n" +
        "  **只在 nav 里** = 加了菜单项但没重跑种子 → 那一项对所有非超管不可见，\n" +
        "     而页面在、路由在、代码在，看不出任何原因。这是最难查的一种。\n" +
        "  **只在库里** = 删了菜单项但库里留着孤儿 → 配角色时还能勾到，勾了没用。\n" +
        "  修：改完 nav.ts 要重跑 `npm run gen:perm-seed`（ops-web）并出一条迁移。",
    ).toEqual({ 只在nav里: [], 只在库里: [] });
  });

  it("★★ 「后端有能力、前端没做页面」的缺口只降不升", () => {
    /*
     * V64 补的 24 个 ACTION 点：后端有端点，而 ops-web 一个入口都没有
     * （保证金、进项发票、行业开关…）。它们不是设计，是缺口。
     *
     * 棘轮而不是断言为零：今天就是 24 个，一次补完不现实。
     * 但**只准变少** —— 否则后端每补一个域、前端不跟，它就悄悄涨一个。
     */
    const BASELINE = 24;
    /*
     * 判据是**分组名**，不是「有没有 href」——
     * 页面内按钮（10 个）与无界面入口（24 个）都没有 href，但性质相反：
     * 前者本来就不该有独立入口，后者是缺口。
     * 第一版拿权限码去比 nav 的 href 集合，两者根本不是一类东西，数出来 34。
     *
     * V67 起库里有 ui_kind 三态列，但它是 UPDATE 出来的、不在 INSERT 里，
     * 所以这里仍按 group_name 解析。**两处口径要一致** ——
     * V67 的 UPDATE 用的就是这个分组名。
     */
    const codes = seededPoints()
      .filter((p) => p.type === "ACTION" && p.group === "无界面入口")
      .map((p) => p.ui!)
      .sort();

    expect(
      codes.length,
      `「后端有能力、前端没入口」的功能点从 ${BASELINE} 变成了 ${codes.length}。\n` +
        `  变多 = 后端又补了一个域而前端没跟，那个能力只有超管能通过接口用。\n` +
        `  变少 = 好事，把 BASELINE 调下来。\n  当前清单：\n    ${codes.join("\n    ")}`,
    ).toBeLessThanOrEqual(BASELINE);
  });
});
