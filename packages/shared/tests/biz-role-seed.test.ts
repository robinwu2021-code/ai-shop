// B 端「角色 → 权限码」有**两个源**，这条守卫钉住它们逐条相等。
//
//   · 运行时读**库**：`mch_role.perms`（`BizIdentityResolverImpl` 每请求解析）
//   · 兜底与产物读**代码**：`BizPerms.ROLE_PERMS`
//     —— `BizContext.can()` 在解析不到门店权限时回落它；
//        《B端功能点-权限码-页面》那份矩阵也是从它生成的
//
// 两处不一致的后果分两个方向，都不报错：
//
//   · 库改了、代码没改 → 生成的矩阵文档在说谎（「店长能改商品」而实际不能），
//     而文档正是客服与运营回答「他看得到什么」的依据；
//   · 代码改了、库没改 → 平时无感（走的是库那份），直到解析器回落的那一刻
//     权限**换了一套**。回落路径本就是为「别让所有人一起失权」准备的，
//     它在那一刻给错权限，比直接失权更难查。
//
// 运营端早就有对称的一条（`ops-web/lib/perm-map.test.ts` +《TDD-权限种子一致性守卫》：
// 「库里的角色→后端权限码，必须与 Perms.ROLE_PERMS 逐条相等」）—— B 端一直缺。
//
// **比的是种子 SQL，不是活库**：守卫要能在没有数据库的机器上跑，
// 而且新环境的库正是由这段 SQL 建起来的 —— 它才是「库里应该是什么」的定义。
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";


const ROOT = join(import.meta.dirname, "../../..");
const BIZ_PERMS = join(ROOT, "backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java");
const SEED = join(ROOT, "backend/shop-app/src/main/resources/db/migration/V71__mch_role.sql");

/** `BizPerms.ROLE_PERMS`：角色码 → 权限码集合 */
function fromJava(): Record<string, Set<string>> {
  const src = readFileSync(BIZ_PERMS, "utf8");
  const at = src.indexOf("ROLE_PERMS = Map.");
  /*
   * 找不到就等于这条守卫静默失效 —— 后面的 matchAll 扫不出任何角色，
   * 漂移恒为空，测试永远绿。写法从 `Map.of` 换成 `Map.ofEntries` 时就会这样。
   */
  expect(at, "在 BizPerms.java 里找不到 ROLE_PERMS —— 写法变了，这条守卫已经查不到东西")
    .toBeGreaterThan(0);
  const block = src.slice(at, src.indexOf("\n\n", at));

  const out: Record<string, Set<string>> = {};
  for (const m of block.matchAll(/(\w+),\s*List\.of\(([^)]*)\)/g)) {
    const role = m[1]!;
    const codes = new Set<string>();
    /*
     * `List.of` 里既有字面量（`"*"`）也有常量引用（`ORDER_VIEW`），都要归一成码本身。
     * `*` 不符合「小写开头」那条，单独认 —— 漏了它会给 OWNER 报一条永远修不掉的漂移。
     */
    for (const lit of m[2]!.matchAll(/"(\*|[a-z][a-z:_-]*)"|\b([A-Z][A-Z_]+)\b/g)) {
      if (lit[1]) {
        codes.add(lit[1]);
      } else if (lit[2]) {
        const c = src.match(new RegExp(`String\\s+${lit[2]}\\s*=\\s*"([^"]+)"`));
        if (c) codes.add(c[1]!);
      }
    }
    out[role] = codes;
  }
  return out;
}

/** V71 种子里 `entity_no='*'` 的那几行：角色码 → 权限码集合 */
function fromSeed(): Record<string, Set<string>> {
  const sql = readFileSync(SEED, "utf8");
  const out: Record<string, Set<string>> = {};
  // 形如 ('*', 'MANAGER', '店长', '["biz:receive",…]', 1, …)
  for (const m of sql.matchAll(/\(\s*'\*'\s*,\s*'(\w+)'\s*,\s*'[^']*'\s*,\s*'(\[[^']*\])'/g)) {
    out[m[1]!] = new Set(JSON.parse(m[2]!) as string[]);
  }
  // V71 remains immutable; later additive migrations contribute to the effective role seed.
  // 模块自带的迁移序列在平台之后执行（发票 db/invoice，ADR-063），它们追加的权限码属于终态
  const dirs = [join(SEED, ".."), join(ROOT, "backend/invoice/invoice-domain/src/main/resources/db/invoice")];
  for (const dir of dirs) for (const file of readdirSync(dir).filter((f) => /^V\d+__.*\.sql$/.test(f))
    .sort((a, b) => Number(a.match(/^V(\d+)/)![1]) - Number(b.match(/^V(\d+)/)![1]))) {
    for (const statement of readFileSync(join(dir, file), "utf8").split(";")) {
      // 追加：JSON_ARRAY_APPEND(perms,'$','码')；移除：JSON_REMOVE(perms,JSON_UNQUOTE(JSON_SEARCH(perms,'one','码')))（V748 店员去 biz:stock）
      const append = /UPDATE\s+mch_role\s+SET\s+perms\s*=\s*JSON_ARRAY_APPEND/i.test(statement);
      const remove = /UPDATE\s+mch_role\s+SET\s+perms\s*=\s*JSON_REMOVE/i.test(statement);
      if (!append && !remove) continue;
      if (!/entity_no\s*=\s*'\*'/.test(statement) || !/builtin\s*=\s*1/.test(statement)) continue;
      const role = statement.match(/role_code\s*=\s*'(\w+)'/i)?.[1];
      const code = append
        ? statement.match(/JSON_ARRAY_APPEND\(perms\s*,\s*'\$'\s*,\s*'([^']+)'\)/i)?.[1]
        : statement.match(/JSON_SEARCH\(perms\s*,\s*'one'\s*,\s*'([^']+)'\)/i)?.[1];
      if (!role || !code || !out[role]) throw new Error(`Unparsed role permission update: ${file}`);
      if (append) out[role]!.add(code);
      else out[role]!.delete(code);
    }
  }
  // n_base 切换后，18 号脚本替换这七岗的映射。OWNER 仍使用原种子。
  const p0 = readFileSync(join(ROOT, "deploy/ume/n-base-four-domains/18-role-p0.sql"), "utf8");
  const roles = p0.match(/INSERT INTO p0_role[^;]+;/)?.[0] ?? "";
  const points = p0.match(/INSERT INTO p0_point VALUES[^;]+;/)?.[0] ?? "";
  const managed = new Set([...roles.matchAll(/\('([A-Z_]+)',/g)].map(m => m[1]!));
  if (managed.size !== 7 || managed.has("OWNER")) throw new Error("Invalid P0 roles");
  for (const role of managed) out[role] = new Set();
  for (const [, role, code] of points.matchAll(/\('([A-Z_]+)','([^']+)'\)/g)) {
    if (!managed.has(role!)) throw new Error("Unknown P0 role: " + role);
    out[role!]!.add(code!);
  }
  return out;
}

describe("B 端角色种子", () => {
  const java = fromJava();
  const seed = fromSeed();

  it("两个源都解析得到（正则失效时不要静默通过）", () => {
    expect(Object.keys(java).length, "BizPerms.ROLE_PERMS 解析为空").toBeGreaterThanOrEqual(6);
    expect(Object.keys(seed).length, "V71 种子解析为空").toBeGreaterThanOrEqual(6);
  });

  it("★★★ 预置角色的权限码：代码与种子必须逐条相等", () => {
    const drift: string[] = [];
    for (const role of new Set([...Object.keys(java), ...Object.keys(seed)])) {
      const inJava = java[role];
      const inSeed = seed[role];
      if (!inJava) {
        drift.push(`${role}：只在种子里有，BizPerms 里没有`);
        continue;
      }
      if (!inSeed) {
        drift.push(`${role}：只在 BizPerms 里有，种子里没有 —— 新环境建库后这个角色是零权限`);
        continue;
      }
      const onlyJava = [...inJava].filter((c) => !inSeed.has(c));
      const onlySeed = [...inSeed].filter((c) => !inJava.has(c));
      if (onlyJava.length || onlySeed.length) {
        drift.push(`${role}：代码多 [${onlyJava}]，种子多 [${onlySeed}]`);
      }
    }

    expect(
      drift.sort(),
      "角色→权限码的两个源对不上 ——\n"
        + "  运行时读库（mch_role），而回落路径与生成的矩阵文档读代码（BizPerms.ROLE_PERMS）。\n"
        + "  库改了代码没改：矩阵文档在说谎；代码改了库没改：回落那一刻权限换了一套。\n"
        + "  两个方向都不报错。改一处就要改两处，或者干脆把其中一个源去掉。\n  "
        + drift.join("\n  "),
    ).toEqual([]);
  });

  it("★★★ 权限码里不许出现模块通配 —— B 端只认精确码与老板的裸 `*`", () => {
    /*
     * **两端的通配语义不一样，而这是有意的**：
     *
     *   · 运营端走 `Permissions.matches`，认 `*` 也认 `merchant:*`（68 个码，
     *     超管与模块负责人都需要「这个模块全给」）；
     *   · B 端三处判权（`BizContext.can`、`BizPerms.can`、b-app 的 `can()`）
     *     一律精确比对，只额外认一个裸 `*`（老板）。13 个码，
     *     而且**给商家角色配模块通配等于把「以后新增的码」也一并授出去** ——
     *     老板不会知道他哪天多授了一样东西。
     *
     * 危险的不是这个差异本身，是**按运营端的直觉往 B 端写一个 `biz:*`**：
     * 三处都匹配不上，于是那个角色<b>静默变成零权限</b>。
     * 它是 fail-closed（安全），但不报错 —— 表现是「明明授了角色，什么都点不了」，
     * 而老板会去怀疑功能坏了。所以在种子这一层直接禁掉。
     *
     * 自定义角色那一侧已经拦住了（`assignableCodes()` 里没有任何通配），
     * 这里管的是**直接写进库的那几行**。
     */
    const offenders: string[] = [];
    for (const [role, codes] of Object.entries(seed)) {
      for (const c of codes) {
        if (c === "*") {
          if (role !== "OWNER") offenders.push(`${role} 带了裸 * —— 只有老板能是通配`);
          continue;
        }
        if (c.includes("*")) offenders.push(`${role} 带了模块通配 ${c} —— B 端匹配不上，等于零权限`);
      }
    }
    expect(offenders, offenders.join("\n  ")).toEqual([]);
  });

  it("★★ 预置角色都不许带 biz:store:admin —— 授权权不能授出去", () => {
    /*
     * 老板之外任何角色拿到它，就等于能把自己提成老板（改门店、挂收款号、给别人授权）。
     * 自定义角色那一侧后端已经硬拒（`MerchantRoleServiceImpl` 抛 70006），
     * 但**预置角色是直接写进库的，绕过了那道校验** —— 所以这里单独钉一条。
     */
    const offenders = Object.entries(seed)
      .filter(([role, codes]) => role !== "OWNER" && codes.has("biz:store:admin"))
      .map(([role]) => role);
    expect(offenders, "这些预置角色带了 biz:store:admin：" + offenders.join("、")).toEqual([]);
  });
});
