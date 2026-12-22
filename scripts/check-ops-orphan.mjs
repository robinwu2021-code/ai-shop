// 后端有、运营端**没有出口**的 /ops 端点。
//
// 与 check-ops-contract.mjs **方向相反，两个都要跑**：
//   · check-ops-contract  运营端调了 → 后端有没有   （画了没后端 → 接真后端时 404）
//   · 本脚本              后端有了   → 运营端调没调 （做了没入口 → 功能存在但没人用得上）
//
// 只扫一边会漏掉一整类问题，而漏掉的那一类**更难发现**：
// 「画了没后端」在切真后端时会立刻报错；「做了没入口」不报任何错 ——
// 它表现为「这个功能我们做过啊」，而运营点不到。
// 2026-08-26 首次扫出 18 条，其中 13 条是整条自营应付+发票链路 ——
// 而那是当时唯一真能把钱付出去的路。
//
// 用法：
//   node scripts/check-ops-orphan.mjs           # 列出来
//   node scripts/check-ops-orphan.mjs --check   # 超过基线就非零退出
import { readFileSync, readdirSync, existsSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { scanEndpoints } from "./gen-perm-endpoint-matrix.mjs";
import { readDeferredDelivery } from "./lib/backend-ui-delivery.mjs";
import { realPaths } from "./lib/noid-paths.mjs";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const HTTP_DIR = join(ROOT, "ops-web/lib/api/https");
const BASELINE = join(ROOT, "ops-web/known-orphan-endpoints.txt");

/**
 * `{no}`（后端）与 `${x}`（前端模板串）都压成 `*`，两边才比得了。
 *
 * ⚠️ **`${...}` 必须先替换**。反过来的话 `{x}` 那条会先吃掉 `${x}` 的花括号、
 * 留下一个孤立的 `$`，于是 `/a/${no}` 归一成 `/a/$*` 而后端是 `/a/*` —— 永远对不上。
 * 第一版就是这个顺序，凭空多报了 7 条「无出口」。
 */
const norm = (p) => p.replace(/\$\{[^}]*\}/g, "*").replace(/\{[^}]*\}/g, "*").replace(/\/+$/, "");

/**
 * 走不了 https 层、但确实是出口的调用点。
 *
 * **只列具体文件，不放宽成整个 `lib/`** —— 那样注释里提到一句路径也会被当成
 * 「有出口」，而这道闸的全部价值就在于它说的是真话。
 *
 * - `lib/stream.ts`：SSE 长连接。它用 `fetch` 而不是浏览器原生 `EventSource`，
 *   因为后者不支持自定义请求头，而运营端的会话在头里。正是这个写法绕开了
 *   只扫 https 目录的检测 —— `/ops/stream` 于是被报成「做了没入口」，
 *   而 `app/jobs/page.tsx` 一直在用它。
 */
const EXTRA_CALL_SITES = ["ops-web/lib/stream.ts"];

export function calledPaths() {
  const out = new Set();
  const files = readdirSync(HTTP_DIR).map((f) => join(HTTP_DIR, f));
  for (const rel of EXTRA_CALL_SITES) {
    const abs = join(ROOT, rel);
    if (existsSync(abs)) files.push(abs);
  }
  for (const f of files) {
    const src = readFileSync(f, "utf8");
    // 模板串里带 ${} 的也要收 —— 它们正是带路径参数的那些
    for (const m of src.matchAll(/["`](?:\$\{[^}\n]+\})?(\/ops\/[^"`\n]*)/g)) {
      for (const p of realPaths(m[1])) out.add(norm(p));
    }
  }
  return out;
}

// Source-authority reads consumed by the independently deployed PAY service, not an OPS page.
// AiShopBizIdentityClient.operatorEntity forwards the authenticated STAFF session to this exact GET.
// Covered by CustomerReportingMysqlTest and the actual two-main browser recovery acceptance.
// Independent PAY OPS frontend: ops-web/lib/onboarding/recognition.ts, DocumentRecognition in the material form.
// Host permission and Taiwan scope remain enforced by OpsOnboardingDocumentController.
const SERVICE_CONSUMERS = new Set(["GET /ops/customers/operating-entity", "GET /ops/customers/operating-entities/*", "POST /ops/onboarding-documents/recognize"]);
// Administrator credential management is a direct API consumer contract, documented for operational tooling.
const operatorToolSpec = join(ROOT, "docs/api/ops-management.openapi.json");
if (existsSync(operatorToolSpec)) {
  const { paths } = JSON.parse(readFileSync(operatorToolSpec, "utf8"));
  for (const [path, methods] of Object.entries(paths)) {
    for (const [method, operation] of Object.entries(methods)) {
      if (operation["x-credential-admission"] === "SESSION"
          && operation["x-permission-codes"]?.includes("iam:staff:api-key-manage")) {
        SERVICE_CONSUMERS.add(`${method.toUpperCase()} ${norm(path)}`);
      }
    }
  }
}
export const hasServiceConsumer = ({method, path}) => SERVICE_CONSUMERS.has(`${method} ${norm(path)}`);

export function orphans() {
  const called = new Set(calledPaths());
  /*
   * **精确匹配，不再认前缀。**
   *
   * 原来那一行是 `p === c || p.startsWith(c)`，理由写的是「调用方可能写
   * `/ops/x` 再拼 `/${no}/y`」—— 而那种写法归一之后本来就是精确相等：
   * 调用点的模板串与后端的花括号都被 norm 压成同一个通配符，两边逐字相同。
   * **前缀规则一个真实用例都不服务。**
   *
   * （⚠️ 别在这段注释里写出那个通配符的字面形式 —— 它后面跟着斜杠就是
   * 块注释的结束符，整个文件当场语法错。写这段时就踩了一次。）
   *
   * 它服务的是反面：任何挂在已被调用的前缀下的新端点都自动算「有出口」。
   * 2026-09-17 新开 `POST /ops/merchants/apply-on-behalf` 时撞到 ——
   * 一行 ops-web 代码都还没写，闸门就说它有出口了。
   *
   * 收紧之后当场露出 8 条一直藏着的：闸门此前报「无出口 1」，实际是 9。
   * 它们逐条登记进基线（那是这道闸自己给的出口），**债因此可见了**。
   */
  return scanEndpoints().filter((e) => !called.has(norm(e.path)) && !hasServiceConsumer(e));
}

const allRows = orphans();
/*
 * 分阶段清单按域分文件：docs/api/backend-ops-ui-delivery.json（权益）+ backend-ops-ui-delivery-<域>.json，
 * 再加定价配置那份；每份写明自己的 plan 与 contract(s)。同一端点不许登记在两份里。
 */
const deferred = new Set();
const manifests = [
  ['docs/api/backend-ops-ui-delivery.json', {}],
  ...readdirSync(join(ROOT, 'docs/api')).filter((f) => /^backend-ops-ui-delivery-[\w-]+\.json$/.test(f)).sort()
    .map((f) => [`docs/api/${f}`, {}]),
  ['docs/api/pricing-config-ops-ui-delivery.json', { contract: 'docs/api/pricing-config.openapi.json' }],
];
for (const [file, extra] of manifests) {
  for (const key of readDeferredDelivery(ROOT, file, {
    app: 'ops-web', prefix: '/ops', handlers: scanEndpoints(), missing: allRows, ...extra,
  })) {
    if (deferred.has(key)) throw new Error(`Staged API listed in two delivery manifests: ${key}`);
    deferred.add(key);
  }
}
const rows = allRows.filter(row => !deferred.has(`${row.method} ${norm(row.path)}`));
const check = process.argv.includes("--check");
const known = existsSync(BASELINE)
  ? new Set(readFileSync(BASELINE, "utf8").split("\n").map((l) => l.trim())
      .filter((l) => l && !l.startsWith("#")))
  : new Set();

const fresh = rows.filter((r) => !known.has(`${r.method} ${r.path}`));

console.log(`/ops 端点 ${scanEndpoints().length}｜运营端有出口 ${scanEndpoints().length - allRows.length}｜后端先行待接入 ${deferred.size}｜未分类无出口 ${rows.length}（已知欠账 ${known.size}）`);
for (const r of rows) {
  console.log(`   ${fresh.includes(r) ? "★新增" : "     "} ${r.method} ${r.path}`);
}

// 基线里已经接上出口的行 —— 补完了却忘了删。
// 与 check-controller-cohesion 的同一个漏洞：名单上的条目是免检的，
// 不删的话它将来被摘掉出口也不会有人发现，而这份清单的整个价值就是「只准变短」。
const stale = [...known].filter((k) => !rows.some((r) => `${r.method} ${r.path}` === k));

if (stale.length) {
  console.log(`\n✅ 这 ${stale.length} 条已经有出口了，把它们从基线里删掉：`);
  for (const k of stale) console.log(`      ${k}`);
}

if (check && fresh.length) {
  console.error(`\n✗ 新增了 ${fresh.length} 条「做了没入口」的端点。`);
  console.error("  要么给它加运营端出口，要么登记进 ops-web/known-orphan-endpoints.txt 并写明为什么。");
  process.exit(1);
}

if (check && stale.length) {
  console.error(`\n✗ 基线里有 ${stale.length} 条已经接上出口了，删掉它们。`);
  console.error("  留着的话，将来那个出口被摘掉也不会有人发现 —— 名单上的条目是免检的。");
  process.exit(1);
}
