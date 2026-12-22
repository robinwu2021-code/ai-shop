// 一个 Controller 只装一个资源。
//
// **判据是「路径第一段的种数」，不是端点数。**
// 第一段是 B 端的容器段（`/biz/store`、`/biz/merchant`、`/biz/payment`）时再往下数一段，见 CONTAINERS。
// 按端点数定阈值会逼人把一个资源硬拆成两半来达标 —— 那比不管更糟。
// 前缀数超标则不同：它**直接说明这个类装了不止一个资源**，而且指向重构方向。
//
// 由来（2026-08-26 架构评审）：96 个控制器里中位数 3~5 个端点，粒度本身健康；
// 问题在另一头 —— `BizMerchantController` 一个类 40 个端点 / 1022 行 /
// **九个不相干的节**（店铺资料、资质、送货方式、预约排期、社区提报、收款进件、
// 门店管理、员工授权、角色），路径前缀 10 个。
//
// ⚠️ 那九个节里**预约排期是本次加进去的**。加的时候理由是「和送货方式同类、
// 权限也一样」—— 理由本身没错，错在没回头看这个类已经多大了。
// 一个 1022 行的类，每个人加的时候都有一个局部合理的理由。这条守卫就是补那一眼。
//
// 用法：
//   node scripts/check-controller-cohesion.mjs           # 列出来
//   node scripts/check-controller-cohesion.mjs --check    # 超过基线就非零退出
import { readFileSync, readdirSync, statSync, existsSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const BASELINE = join(ROOT, "backend/known-fat-controllers.txt");
/**
 * 阈值 3，不是 1。
 *
 * 定 1 试过：99 个里 44 个超标，而其中大半是**同一个资源的近亲**——
 * `members` / `member-tags` / `member-settings` 是一件事的三个面，
 * 路径分段不同不代表它们是三个资源。把它们拆成三个控制器不会让谁更好找。
 *
 * 3 这个数是照着分布定的：中位控制器 3~5 个端点、1~2 个资源，
 * 3 已经是「明显装多了」。它挑出来的 8 个里，最少的也有 3 个不相干的段。
 * **判据宁可宽**：误报一多就没人看了，而真正的那几个会跟着被埋掉。
 */
const LIMIT = 3;
/**
 * 容器段：路径第一段是「挂东西的地方」而不是资源本身，要再往下数一段。
 *
 * 只数第一段的话，`/biz/store/announcement`、`/biz/store/categories`、`/biz/store/payment`
 * 全算成同一个资源 `store` —— 一个类在 `/biz/store` 底下装多少不相干的东西都是 1，闸门看不到
 * （零售评审 §4.7；`/biz/store` 底下现在有 25 种第二段，分在 16 个类里）。
 *
 * 所以这三段按「第一段/第二段」计资源：`store/announcement` 与 `store/categories` 是两个。
 * 第二段是路径变量或没有第二段时，仍按第一段算。
 *
 * **只认 B 端，带着端前缀写**：B 端的 store / merchant / payment 是「我这家店」这个上下文，
 * 底下挂的才是资源。运营端与顾客端不一样 —— `/ops/merchant/archive`、`/ops/store/close`、
 * `/mp/store/nearby` 的第二段是对同一个资源的动作或查法（接口路径不带参数之后动作都写成了一段），
 * 往下数会把「一个资源五个动作」数成五个资源。试过不分端：新超标 7 个，其中 4 个是这种误报。
 *
 * **名单宁可短**：`/biz/inventory`、`/biz/print`、`/biz/auth` 底下第二段也多，但那是同一个模块的
 * 命名空间，模块内的入口本来就该在一起。要加一段：加进来，跑一遍，把新超标的类登记进基线。
 */
const CONTAINERS = new Set(["biz/store", "biz/merchant", "biz/payment"]);

const files = [];
(function walk(d) {
  for (const f of readdirSync(d)) {
    const p = join(d, f);
    if (statSync(p).isDirectory()) {
      if (f === "target" || f === "test") continue;
      walk(p);
    } else if (f.endsWith("Controller.java")) files.push(p);
  }
})(join(ROOT, "backend"));

const rows = [];
for (const p of files) {
  const src = readFileSync(p, "utf8");
  if (!/@RestController\b/.test(src) || /@RestControllerAdvice/.test(src)) continue;
  const name = p.split("/").pop().replace(".java", "");

  // 类上的 @RequestMapping 前缀 + 方法上的完整路径，都归一到「第一段」
  const base = src.match(/@RequestMapping\("([^"]+)"\)/)?.[1] ?? "";
  const segs = new Set();
  for (const m of src.matchAll(/@(?:Get|Post|Put|Delete|Patch)Mapping\(\s*(?:value\s*=\s*)?"([^"]*)"/g)) {
    const full = m[1].startsWith("/") ? m[1] : `${base}/${m[1]}`;
    // 去掉端前缀（ops/biz/mp/callback），取下一段 —— 那才是「资源」
    const parts = full.split("/").filter(Boolean);
    const i = ["ops", "biz", "mp", "callback"].includes(parts[0]) ? 1 : 0;
    let seg = parts[i];
    // 路径变量与配置占位不算资源
    const isResource = (x) => x && !x.startsWith("{") && !x.startsWith("$");
    // 容器段再往下数一段（见 CONTAINERS）
    if (i === 1 && CONTAINERS.has(`${parts[0]}/${seg}`) && isResource(parts[i + 1])) seg = `${seg}/${parts[i + 1]}`;
    if (isResource(seg)) segs.add(seg);
  }
  // 单复数归一：`/biz/roles` 与 `/biz/role/{code}` 是同一个资源的两种写法，
  // 数成 2 个是判据的假阳性 —— 它会把「这个类装多了」的信号浪费在一处命名不一致上。
  //
  // **只在单数形与复数形同时出现在同一个类里时才合并**，这是能写的最窄的规则：
  // 它动不了任何只用一种写法的控制器（`communities` 不会被削成 `communitie`），
  // 也不碰 `spec-dims`/`spec-values` 这种真的是不同资源的连字符复合词。
  // 全量跑下来它只碰到 3 个类：BizStaff(4→3)、MpStore(4→3)、OpsOrder(2→1)。
  for (const s of [...segs]) {
    if (s.endsWith("s") && segs.has(s.slice(0, -1))) segs.delete(s);
  }
  if (segs.size > LIMIT) rows.push({ name, segs: [...segs].sort() });
}

rows.sort((a, b) => b.segs.length - a.segs.length);

const known = existsSync(BASELINE)
  ? new Set(readFileSync(BASELINE, "utf8").split("\n").map((l) => l.trim())
      .filter((l) => l && !l.startsWith("#")))
  : new Set();
const fresh = rows.filter((r) => !known.has(r.name));

console.log(`控制器 ${files.length}｜装了不止一个资源的 ${rows.length}（已知欠账 ${known.size}）`);
for (const r of rows) {
  console.log(`   ${fresh.includes(r) ? "★新增" : "     "} ${String(r.segs.length).padStart(2)} 个资源  ${r.name.padEnd(30)} ${r.segs.join(" ")}`);
}

// 基线里已经不超标的行 —— 拆完了却忘了删。
// 不报的话棘轮就锈住了：那个类将来长回 8 个资源也没人吭声，因为它还在名单上。
const stale = [...known].filter((n) => !rows.some((r) => r.name === n));

if (stale.length) {
  console.log(`\n✅ 已经不超标了，把这 ${stale.length} 行从基线里删掉：`);
  for (const n of stale) console.log(`      ${n}`);
}

if (process.argv.includes("--check") && fresh.length) {
  console.error(`\n✗ ${fresh.length} 个控制器装了不止一个资源。`);
  console.error("  要么把新端点放到对应资源的控制器里（没有就新建一个），");
  console.error("  要么登记进 backend/known-fat-controllers.txt 并写明为什么。");
  console.error("  ⚠️ 别为了达标把一个资源硬拆成两半 —— 判据是资源数，不是端点数。");
  process.exit(1);
}

if (process.argv.includes("--check") && stale.length) {
  console.error(`\n✗ 基线里有 ${stale.length} 行已经不超标了，删掉它。`);
  console.error("  留着的话这几个类将来长回去不会有人发现 —— 名单上的类是免检的。");
  process.exit(1);
}
