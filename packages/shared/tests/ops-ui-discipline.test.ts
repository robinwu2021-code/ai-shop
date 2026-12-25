import ts from "typescript";
// 运营端的界面纪律：把**此刻已经干净**的那几条钉住。
//
// 2026-08-28 第一次给 ops-web 做界面盘点（此前它一直不在 `gen-ui-lib.py` 的判据里，
// 理由写在那份清单顶上：React/Next，用不了 `sh-*`，是另一套体系 ——
// 但「不适用那套判据」被读成了「没查过」，而这两件事差得很远）。
//
// 实测下来它比两个小程序端干净得多：
//   · 24 个 `page.tsx` **全部**引用 `components/ui`
//   · 0 页自己搭 `<table>`（69 个文件用 `DataTable`）
//   · 0 页自己搭弹层（`fixed inset-0`；53 个文件用 `Drawer` / `ConfirmDialog`）
//   · 页面里 0 处写死 hex（126 处里 101 处在 `globals.css` 那份 token 定义里，
//     其余在 mock 数据、测试、文案，还有一条是解释对比度的注释）
//
// ⚠️ **2026-08-28 订正一条我自己报错的结论。** 上面这份盘点里原本写着
// 「它自己那份 DOM 体检（`app/dev/ui/audit.ts`）扫 1341 元素 / 164 可聚焦 · **0 处违规**」。
// 那个 0 是真的，但**覆盖面不是整个运营端**：`audit.ts` 的 `specimens()` 只取
// `[data-specimen]` 盒子里的元素 —— 也就是 `/dev/ui` 那个**组件画廊**，
// **不是那 24 个真实页面**。我把「画廊干净」讲成了「运营端干净」。
//
// 照它同一套判据去扫真实页面，当场 **62 处裸可聚焦元素没有焦点环**
//（58 个原生标签 + 4 个 Next `<Link>`）。而 Tailwind preflight 把浏览器默认焦点环
// 抹掉了、`globals.css` 里又没有全局兜底 —— 实测 `outline: none` 且 `box-shadow: none`，
// **键盘聚焦完全无痕**。62 处已全部补上 `focus-ring`，浏览器逐页复验 0 无环。
//
// 「一个只覆盖一半的清单，最危险的不是漏，是它把『没查过』呈现成『查过了没问题』」——
// 这句话就写在 `known-handrolled-ui.txt` 顶上，而我这次栽在自己引用过的那句话上。
//
// **那份 DOM 体检还有个结构性问题：只有人打开 `/dev/ui` 点一下才会跑。**
// 它不在任何闸门上 —— 和三份 spec 生成器同一个毛病（见那一笔提交）。
// 用无头浏览器把它挂进 pre-push 太重（那道闸门现在是几十毫秒），
// 但 `audit.ts` 十条规则里有六条**读的是 class 字符串、不是 computed 样式** ——
// 那些根本不需要浏览器，直接从 JSX 源码就能判。下面把它们静态化。
// 真正还得靠人点的只剩**对比度**与**圆角实测值**（那两条要 computed style）。
import { readFileSync } from "node:fs";
import { globSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

const ROOT = join(import.meta.dirname, "../../..");
const OPS = "ops-web";

/** dev-only 的组件总览页自己就是「把各种形状摆出来」，不受这几条约束 */
const CATALOG = /^ops-web\/app\/dev\/ui\//;

/**
 * 允许写死颜色的地方，**逐个记原因**。
 *
 * `apply-map.tsx`：高德的 `CircleMarker` 画在 canvas 上，吃的是颜色字符串，
 * 读不了 CSS 变量。而且这个蓝点是**故意不跟主色走**的 ——
 * 它要与高德默认的红色钉子一眼分得开（源码上一行的注释写着这条），
 * 换成 `--primary` 的话在 crimson / business 这类红主色皮肤下两者会撞成一个色，
 * 「查重」这件事反而更糊涂。也就是说：这里的写死是**判据的例外，不是欠账**。
 */
const HEX_OK = new Set(["ops-web/app/communities/apply-map.tsx"]);

const FOCUSABLE_TAGS = ["button", "input", "select", "textarea", "a", "Link"];
const HAS_RING = /(^|[\s"'`])focus-ring([\s"'`]|$)|focus-visible:(ring|outline-|shadow)/;

/**
 * 扫出 JSX 里 `<tag ...>` 的属性文本。
 *
 * **必须认花括号与引号**：用 `<tag[^>]*>` 这种写法，`onClick={() => x}` 里的 `>`
 * 会把属性文本从中间截断，于是 `className` 读成空 —— 而空 className 恰好等于
 * 「没有焦点环」，误报一大片。写这道闸时就是这样先错了一版。
 * 顺带去掉注释：`// 原生 <input type="date">` 这种会被当成真元素。
 */
function jsxElements(src: string, tags: string[]) {
  const clean = src.replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "))
                   .replace(/(^|[^:])\/\/[^\n]*/g, (m) => m.replace(/[^\n]/g, " "));
  const out: { tag: string; attrs: string; line: number }[] = [];
  for (const m of clean.matchAll(new RegExp(`<(${tags.join("|")})(?=[\\s/>])`, "g"))) {
    let i = m.index! + m[0].length, depth = 0, q: string | null = null;
    while (i < clean.length) {
      const c = clean[i];
      if (q) { if (c === q && clean[i - 1] !== "\\") q = null; }
      else if (c === '"' || c === "'" || c === "`") q = c;
      else if (c === "{") depth++;
      else if (c === "}") depth--;
      else if (c === ">" && depth === 0) break;
      i++;
    }
    out.push({ tag: m[1], attrs: clean.slice(m.index! + m[0].length, i),
               line: clean.slice(0, m.index).split("\n").length });
  }
  return out;
}

/** 取 className= 的值（含 `{cn(...)}` 这种表达式，按花括号配对） */
function classAttr(attrs: string): string {
  const m = /className=/.exec(attrs);
  if (!m) return "";
  const i = m.index + m[0].length;
  if (attrs[i] === '"') { const j = attrs.indexOf('"', i + 1); return j > 0 ? attrs.slice(i + 1, j) : ""; }
  if (attrs[i] === "{") {
    let d = 0;
    for (let j = i; j < attrs.length; j++) {
      if (attrs[j] === "{") d++;
      else if (attrs[j] === "}" && --d === 0) return attrs.slice(i, j + 1);
    }
  }
  return "";
}

/** 在所有 className 字面量里找命中；给了 tags 就只看那些标签上的 */
function scanClasses(re: RegExp, keep: (m: RegExpMatchArray) => boolean, tags?: string[]): string[] {
  const bad: string[] = [];
  for (const f of globSync(`${OPS}/**/*.tsx`, { cwd: ROOT })) {
    if (CATALOG.test(f) || f.includes("node_modules")) continue;
    const src = readFileSync(join(ROOT, f), "utf8");
    const els = jsxElements(src, tags ?? ["[A-Za-z][\\w.]*"]);
    for (const el of els) {
      for (const m of classAttr(el.attrs).matchAll(re)) {
        if (keep(m)) bad.push(`${f}:${el.line} <${el.tag}> ${m[0].trim()}`);
      }
    }
  }
  return bad;
}

/**
 * className 里**拼装函数展开后**的类名。
 *
 * 静态扫只看得见字面量，而 `className={segmentedItemClass(active)}` 这一种
 * 一个字面量都没有 —— 上面的注释早就写着这是盲区，可**盲区的结果是误报不是漏报**，
 * 那比漏报更糟：`communities/distribution-tab.tsx:144` 被报了很久，
 * 而 `segmentedItemClass` 自己就带着 `focus-ring`，那个按钮一直是有环的。
 *
 * 代价看得见：另外三个调用点写成 `"focus-ring " + segmentedItemClass(...)` ——
 * **加的那一份是多余的**，加它只是为了让闸门闭嘴。一条报假的规则会训练人
 * 去迎合它，而不是去修真问题。
 *
 * 所以顺着调用去看一眼：className 里出现 `someFn(`，就在 ops-web 里找
 * `someFn` 的定义，把它函数体里的字符串也算进这个元素的类名。
 * 按**声明**判，不按名字判（同 `gen-ui-lib.py` 的 ROLLED 判据）。
 */
const helperBodies = new Map<string, string>();
function helperBody(name: string): string {
  if (helperBodies.has(name)) return helperBodies.get(name)!;
  let body = "";
  for (const f of globSync(`${OPS}/**/*.{ts,tsx}`, { cwd: ROOT })) {
    if (f.includes("node_modules") || f.includes("/out/")) continue;
    const src = readFileSync(join(ROOT, f), "utf8");
    const m = new RegExp(`(?:export\\s+)?(?:function\\s+${name}\\b|const\\s+${name}\\s*=)`).exec(src);
    if (!m) continue;
    // 从声明处起截 1200 字符就够看清它拼了哪些类名 —— 不做真正的括号配对：
    // 这一层只是「查得到就算」，查不到仍按无环报，不会因为解析不动而放行
    body = src.slice(m.index, m.index + 1200);
    break;
  }
  helperBodies.set(name, body);
  return body;
}

function effectiveClass(cls: string): string {
  let out = cls;
  for (const m of cls.matchAll(/\b([a-z][A-Za-z0-9_]*)\s*\(/g)) {
    if (m[1] === "cn" || m[1] === "clsx") continue;       // 它们只是拼接，内容就在原地
    out += " " + helperBody(m[1]!);
  }
  return out;
}

function pages(): string[] {
  return globSync(`${OPS}/app/**/page.tsx`, { cwd: ROOT });
}

/** Redirect shells render no business controls; they must not acquire fake UI imports. */
function redirectOnlyPage(source: string): boolean {
  const file = ts.createSourceFile("page.tsx", source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const redirects = new Set<string>();
  const routers = new Set<string>();
  const routerVariables = new Set<string>();
  const nullComponents = new Set<string>();
  for (const statement of file.statements) {
    if (ts.isImportDeclaration(statement) && ts.isStringLiteral(statement.moduleSpecifier)
        && statement.moduleSpecifier.text === "next/navigation") {
      const bindings = statement.importClause?.namedBindings;
      if (bindings && ts.isNamedImports(bindings)) for (const binding of bindings.elements) {
        const imported = binding.propertyName?.text ?? binding.name.text;
        if (imported === "redirect") redirects.add(binding.name.text);
        if (imported === "useRouter") routers.add(binding.name.text);
      }
    }
    if (ts.isFunctionDeclaration(statement) && statement.name && statement.body) {
      const returns = statement.body.statements.filter(ts.isReturnStatement);
      if (returns.length && returns.every(r => r.expression?.kind === ts.SyntaxKind.NullKeyword)) {
        nullComponents.add(statement.name.text);
      }
    }
  }
  let navigation = false;
  let renderedControls = false;
  function visit(node: ts.Node) {
    if (ts.isVariableDeclaration(node) && ts.isIdentifier(node.name) && node.initializer
        && ts.isCallExpression(node.initializer) && ts.isIdentifier(node.initializer.expression)
        && routers.has(node.initializer.expression.text)) routerVariables.add(node.name.text);
    if (ts.isCallExpression(node)) {
      const expression = node.expression;
      if (ts.isIdentifier(expression) && redirects.has(expression.text)) navigation = true;
      if (ts.isPropertyAccessExpression(expression) && ts.isIdentifier(expression.expression)
          && routerVariables.has(expression.expression.text) && expression.name.text === "replace") navigation = true;
    }
    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const name = node.tagName.getText(file);
      if (name !== "Suspense" && !nullComponents.has(name)) renderedControls = true;
    }
    ts.forEachChild(node, visit);
  }
  visit(file);
  return navigation && !renderedControls;
}

function hiddenInput(tag: string, attrs: string): boolean {
  return tag === "input" && /\btype\s*=\s*(?:["']hidden["']|\{\s*["']hidden["']\s*\})/.test(attrs);
}

describe("运营端界面纪律", () => {
  it("★ 每个页面都从 ui 层取件，不自己从零搭", () => {
    const bad = pages().filter(
      (f) => {
        const source = readFileSync(join(ROOT, f), "utf8");
        return !/components\/ui/.test(source) && !redirectOnlyPage(source);
      },
    );
    expect(bad, `这些页面一个 ui 层的件都没用上：\n${bad.join("\n")}`).toEqual([]);
  });

  it("★★ 页面里不许写死 hex —— 颜色走 token，否则换肤与明暗都跟不上", () => {
    const bad: string[] = [];
    for (const f of globSync(`${OPS}/app/**/*.tsx`, { cwd: ROOT })) {
      if (CATALOG.test(f) || HEX_OK.has(f)) continue;
      const src = readFileSync(join(ROOT, f), "utf8");
      // 只看代码，不看注释：badge.tsx 里那个 hex 是在解释「为什么不能用它」
      const code = src.replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
      if (/#[0-9a-fA-F]{6}\b/.test(code)) bad.push(f);
    }
    expect(bad, `写死的颜色不跟皮肤、也不跟明暗：\n${bad.join("\n")}`).toEqual([]);
  });

  it("★★ 页面不许自己搭表格与弹层 —— 库里有 DataTable / Drawer / ConfirmDialog", () => {
    const bad: string[] = [];
    for (const f of globSync(`${OPS}/app/**/*.tsx`, { cwd: ROOT })) {
      if (CATALOG.test(f)) continue;
      const src = readFileSync(join(ROOT, f), "utf8");
      if (/<table\b/.test(src)) bad.push(`${f} → 自己搭了 <table>，用 DataTable`);
      // 自己搭的遮罩层：铺满视口 + 定位。库里的 Drawer/ConfirmDialog 已经处理了
      // 焦点陷阱、Esc、滚动锁与层级 —— 手搭的那份一样都不会有
      if (/fixed\s+inset-0/.test(src)) bad.push(`${f} → 自己搭了遮罩，用 Drawer / ConfirmDialog`);
    }
    expect(bad, bad.join("\n")).toEqual([]);
  });

  /*
   * 下面四条**照抄 `ops-web/app/dev/ui/audit.ts` 的判据**，不另立一套 ——
   * 两处判据用两套口径，迟早对不上（这个仓库栽过）。那边读运行时的 class 字符串，
   * 这边读 JSX 源码里的 class 字面量，规则本身逐字一致。
   *
   * **覆盖面要说清楚**：静态扫只看得见 `className` 里的**字面量**部分。
   * 类名如果整个由变量拼出来（`className={someVar}`），这里看不到 —— 那种情况少，
   * 但存在。所以这几条是「拦住新写的违规」，不是「证明一处都没有」。
   */
  it("★★★ 可聚焦元素必须有焦点环 —— Tailwind preflight 抹掉了浏览器默认环，没有兜底", () => {
    const bad: string[] = [];
    for (const f of globSync(`${OPS}/**/*.tsx`, { cwd: ROOT })) {
      if (CATALOG.test(f) || f.includes("node_modules")) continue;
      for (const el of jsxElements(readFileSync(join(ROOT, f), "utf8"), FOCUSABLE_TAGS)) {
        if (el.tag === "a" && !/\bhref\b/.test(el.attrs)) continue;
        if (hiddenInput(el.tag, el.attrs)) continue;
        // `<Link>` 渲染成 <a>，同样可聚焦。第一版漏了它，浏览器里还剩 33 个无环
        if (el.attrs.includes("data-audit-skip")) continue;
        if (HAS_RING.test(effectiveClass(classAttr(el.attrs)))) continue;
        bad.push(`${f}:${el.line} <${el.tag}>`);
      }
    }
    expect(bad, `这些元素键盘聚焦时完全无痕（加 focus-ring）：\n  ${bad.join("\n  ")}`).toEqual([]);
  });

  it("★★ 浮层层级走 z-[var(--z-…)]，不写死数字", () => {
    const bad = scanClasses(/(?:^|\s)z-\[?(\d+)\]?(?:\s|$)/g, (m) => Number(m[1]) >= 20);
    expect(bad, `写死的层级早晚互相压：\n  ${bad.join("\n  ")}`).toEqual([]);
  });

  it("★★ 阴影只有 shadow-card / shadow-pop 两档", () => {
    const bad = scanClasses(/(?:^|\s)shadow-(sm|md|lg|xl|2xl|inner)(?:\s|$)/g, () => true);
    expect(bad, `不在档上的阴影：\n  ${bad.join("\n  ")}`).toEqual([]);
  });

  it("★★ 过渡时长走 var(--dur)，控件高走 var(--ctl-h) —— 否则密度与动效开关失效", () => {
    const bad = [
      ...scanClasses(/(?:^|\s)duration-(\d+)(?:\s|$)/g, () => true),
      ...scanClasses(/(?:^|\s)h-(8|9|10|11)(?:\s|$)/g, () => true, FOCUSABLE_TAGS),
    ];
    expect(bad, `写死的时长/控件高：\n  ${bad.join("\n  ")}`).toEqual([]);
  });
});


it("redirect-only shells are excluded, rendered controls still require UI components", () => {
  expect(redirectOnlyPage('import {redirect} from "next/navigation"; export default function Page(){redirect("/settings")}')).toBe(true);
  expect(redirectOnlyPage('import {redirect} from "next/navigation"; export default function Page(){redirect("/settings");return <button>Retry</button>}')).toBe(false);
  expect(redirectOnlyPage('export default function Page(){return null}')).toBe(false);
});
it("hidden fields cannot receive keyboard focus; visible inputs remain audited", () => {
  expect(hiddenInput("input", ' type="hidden" name="scope"')).toBe(true);
  expect(hiddenInput("input", ' type={"hidden"} name="scope"')).toBe(true);
  expect(hiddenInput("input", ' type="text" name="scope"')).toBe(false);
  expect(hiddenInput("button", ' type="hidden"')).toBe(false);
});

/**
 * 金额换算、手机号与门店状态只在 `packages/core` 写一份。三端都查。
 * 确实不同的写在 `ok` 里并注明原因；换掉之后要把那一行删掉。
 */
describe("公共核心包：换算与校验不再各写一份", () => {
  const RULES: { name: string; re: RegExp; use: string; ok: Record<string, string> }[] = [
    {
      name: "除以 100",
      re: /\/ ?(?:100(?![\d_.])|10 ?\*\*)/,
      use: "@ai-shop/core/money 的 formatMoney / toMajorText / minorToMajor，万分比用 percentOfBp / bpToPercent",
      ok: { "b-app/src/components/biz/biz-pay-qr.vue": "二维码格子尺寸取两位小数，不是金额" },
    },
    {
      name: "乘以 100",
      re: /Number\([^()]*\) ?\* ?100(?![\d_])/,
      use: "@ai-shop/core/money 的 majorToMinor / percentToBp",
      ok: {},
    },
    {
      name: "千分位正则",
      re: /\\B\(\?=\(/,
      use: "@ai-shop/core/money 的 groupedMajor / groupedMajorOfMinorText",
      ok: {},
    },
    {
      name: "手机号正则",
      re: /\^(?:1\[3-9\]\\d\{9\}|\\d\{11\})\$/,
      use: "@ai-shop/core/validate 的 isPhone",
      ok: {
        "ops-web/app/orders/proxy-create-drawer.tsx": "只查 11 位；换成 isPhone 会挡掉现在能提交的号码，等用户决定",
        "ops-web/lib/api/mocks/order.ts": "与代客下单页同一口径",
      },
    },
    {
      name: "手写待确认命令（同一文件里既生成键又落盘）",
      re: /^(?=[\s\S]*(?:idempotencyKey\(|randomUUID\(|Math\.random\(\)))(?=[\s\S]*(?:setStorageSync|(?:local|session)Storage\.setItem))/,
      use: "@shared/ports/pending-command 的 uniPendingCommand，或 @ai-shop/core/pending-command 自己接存储",
      ok: {
        "c-app/src/shared/checkout-key.ts": "按结算内容认同一次下单、带有效期，规则与待确认命令不同，全仓只此一份",
        "c-app/src/pages/store/index.vue": "存的是访客编号，不是命令",
        "b-app/src/pages/management/index.vue": "存的是所选管理空间；新建空间的键只在内存",
      },
    },
    {
      name: "手写明确被拒的错误码表",
      re: /\[\s*10400\s*,\s*10403/,
      use: "@ai-shop/core/pending-command 的 REJECTED_CODES / REJECTED_OR_BLOCKED_CODES / rejectedWith",
      ok: {},
    },
    {
      name: "自写门店状态或轨迹步骤",
      re: /(?:function|const) (?:storeStateOf|storeStateLabel|storeCanToggle|traceStepIndex|traceStepKey|traceHasSteps)\b/,
      use: "@ai-shop/core/store-state、@ai-shop/core/trace-step",
      ok: {},
    },
  ];

  const files = [
    ...globSync("{b-app,c-app}/src/**/*.{ts,vue}", { cwd: ROOT }),
    ...globSync("ops-web/{app,lib,components}/**/*.{ts,tsx}", { cwd: ROOT }),
    ...globSync("packages/{ui,shared}/src/**/*.{ts,vue}", { cwd: ROOT }),
  ].filter((f) => !/\.test\.|\.d\.ts$/.test(f) && !CATALOG.test(f));
  const sources = files.map((f) => [
    f,
    readFileSync(join(ROOT, f), "utf8").replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|\s)\/\/.*$/gm, ""),
  ] as const);

  it("扫描面没有塌掉", () => {
    for (const app of ["b-app/", "c-app/", "ops-web/", "packages/"])
      expect(files.filter((f) => f.startsWith(app)).length, app).toBeGreaterThan(30);
  });

  it.each(RULES)("★★ $name", ({ re, use, ok }) => {
    const hits = sources.filter(([, s]) => re.test(s)).map(([f]) => f);
    expect(hits.filter((f) => !(f in ok)), `改用 ${use}`).toEqual([]);
    expect(Object.keys(ok).filter((f) => !hits.includes(f)), "已经换掉，从 ok 里删掉").toEqual([]);
  });
});

/**
 * 日期时间只在 `packages/core/src/datetime.ts` 写一份：时间戳按调用方给的偏移显示，不带时区的时间串只重排。
 *
 * `PENDING` 是按设备时区（少数按 UTC）取年月日的存量。换成公共件会改变显示，有的还会改变查询范围与截止时刻，
 * 在等用户定「按门店市场时区还是设备时区」（docs/technical/TDD-公共组件提取.md §7 D4）。
 * 数字是该文件里的处数：多了是新增，少了把数字改小，换完把那一行删掉。
 */
describe("公共核心包：日期时间不再各写一份", () => {
  const PENDING: Record<string, number> = {
    "b-app/src/components/points/StorePointStatements.vue": 1,
    "b-app/src/pages/activities/index.vue": 2,
    "b-app/src/pages/activity-edit/index.vue": 3,
    "b-app/src/pages/biz-mall-order/index.vue": 6,
    "b-app/src/pages/coupon-edit/index.vue": 4,
    "b-app/src/pages/coupon-issues/index.vue": 4,
    "b-app/src/pages/goods-edit/index.vue": 2,
    "b-app/src/pages/home/index.vue": 4,
    "b-app/src/pages/income/index.vue": 7,
    "b-app/src/pages/marketing/index.vue": 2,
    "b-app/src/pages/member-segments/index.vue": 4,
    "b-app/src/pages/pay-collect/index.vue": 2,
    "b-app/src/pages/pay-flow/index.vue": 10,
    "b-app/src/pages/period/index.vue": 4,
    "b-app/src/pages/periods/index.vue": 2,
    "b-app/src/pages/platform-activities/index.vue": 2,
    "b-app/src/pages/platform-activity-apply/index.vue": 2,
    "b-app/src/pages/qualifications/index.vue": 1,
    "b-app/src/pages/reach-task/index.vue": 3,
    "b-app/src/pages/reach-tasks/index.vue": 2,
    "b-app/src/pages/schedule/index.vue": 2,
    "b-app/src/pages/statement/index.vue": 4,
    "b-app/src/pages/stock-report/index.vue": 5,
    "b-app/src/pages/store-notice/index.vue": 15,
    "b-app/src/pages/stored-value-summary/index.vue": 8,
    "b-app/src/pages/verify/index.vue": 2,
    "b-app/src/shared/coupon-text.ts": 2,
    "b-app/src/shared/mall.ts": 5,
    "b-app/src/shared/quick-dates.ts": 4,
    "c-app/src/components/biz/biz-coupon-strip.vue": 2,
    "c-app/src/pages/coupon-code/index.vue": 2,
    "c-app/src/pages/coupons/index.vue": 2,
    "c-app/src/pages/goods/index.vue": 5,
    "c-app/src/pages/order-confirm/index.vue": 4,
    "c-app/src/pages/order/index.vue": 4,
    "checkout-h5/src/views/pay.ts": 1,
    "ops-web/app/finance/channel-message-tab.tsx": 1,
    "ops-web/app/finance/settle-stats-tab.tsx": 1,
    "ops-web/app/mall/platform-cash-report.tsx": 3,
    "ops-web/app/mall/platform-order-list.tsx": 3,
    "ops-web/app/mall/shared.tsx": 1,
    "ops-web/app/marketing/platform-forms.tsx": 6,
    "ops-web/app/merchants/plan-refund-review.tsx": 2,
    "ops-web/app/merchants/plans-tab.tsx": 1,
    "ops-web/app/merchants/qualification-tab.tsx": 2,
    "ops-web/app/payment-center/data-scopes-tab.tsx": 3,
    "ops-web/app/points/accounts/page.tsx": 1,
    "ops-web/app/points/adjustments.tsx": 2,
    "ops-web/app/points/budget/page.tsx": 2,
    "ops-web/app/points/earning-events.tsx": 1,
    "ops-web/app/points/earning-rules-panel.tsx": 2,
    "ops-web/app/points/manual-refunds.tsx": 2,
    "ops-web/app/points/settlement-dialogs.tsx": 1,
    "ops-web/app/points/settlements-tab.tsx": 2,
    "ops-web/app/points/transactions/page.tsx": 4,
    "ops-web/app/products/topics-tab.tsx": 2,
    "ops-web/components/layout/api-keys.tsx": 1,
    "ops-web/components/layout/notify-bell.tsx": 4,
    "ops-web/lib/mall-offline-review.ts": 2,
    "ops-web/lib/utils.ts": 3,
    "packages/ui/src/components/sh-trace.vue": 4,
  };
  /** 不是在等 D4 的 */
  const KEEP: Record<string, [number, string]> = {
    "c-app/src/shared/stored-value-time.ts": [1, "按门店时区名显示，固定偏移表里没有的时区只能走 Intl"],
    "b-app/src/shared/stored-value-form.ts": [1, "校验「2026-02-30」这类不存在的日期，不显示"],
    "ops-web/lib/export-csv.ts": [1, "导出文件名取浏览器当天，偏移已交给公共件"],
  };
  const DEVICE_TIME = new RegExp([
    /\.get(?:UTC)?(?:FullYear|Month|Date|Hours|Minutes)\(\)/,
    /\.toDateString\(\)|getTimezoneOffset\(\)|toISOString\(\)\.(?:slice|substring)/,
    /toLocale(?:Date|Time)String\(|(?:new Date\([^()]*\)|\bd)\.toLocaleString\(|DateTimeFormat\(/,
    /\.setHours\(|new Date\([^()]*T(?:00:00:00|23:59:59|\$\{\w+\.value\}:00)/,
  ].map((r) => r.source).join("|"), "g");

  const sources = [
    ...globSync("{b-app,c-app,checkout-h5}/src/**/*.{ts,vue}", { cwd: ROOT }),
    ...globSync("ops-web/{app,lib,components}/**/*.{ts,tsx}", { cwd: ROOT }),
    ...globSync("packages/{ui,shared}/src/**/*.{ts,vue}", { cwd: ROOT }),
  ].filter((f) => !/\.test\.|\.d\.ts$|\/mocks?\/|\/mock\.ts$|^ops-web\/app\/dev\//.test(f)).map((f) => [
    f,
    readFileSync(join(ROOT, f), "utf8").replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|\s)\/\/.*$/gm, ""),
  ] as const);

  it("扫描面没有塌掉", () => {
    for (const app of ["b-app/", "c-app/", "ops-web/", "packages/", "checkout-h5/"])
      expect(sources.filter(([f]) => f.startsWith(app)).length, app).toBeGreaterThan(10);
  });

  it("★★ 不再新增自己取年月日、按设备时区格式化的地方", () => {
    const found = Object.fromEntries(sources
      .map(([f, s]) => [f, s.match(DEVICE_TIME)?.length ?? 0] as const).filter(([, n]) => n > 0));
    const known = { ...PENDING, ...Object.fromEntries(Object.entries(KEEP).map(([f, [n]]) => [f, n])) };
    expect(found, "新增的改用 @ai-shop/core/datetime 或 @shared/utils/datetime；减少了就改小登记数").toEqual(known);
  });

  it.each([
    ["手写切时间串", /\.slice\((?:5|11), ?16\)|\.replace\("T", " "\)/, "wallDateTime / wallMonthDayTime / wallTime", []],
    ["手写倒计时", /% ?3600\) ?\/ ?60/, "countdown / countdownShort",
      ["checkout-h5/src/views/pay.ts"]], // 不足 1 小时不显示「00:」，格式与公共件不同，全仓只此一份
  ])("★★ %s", (_, re, use, ok) => {
    expect(sources.filter(([, s]) => re.test(s)).map(([f]) => f), `改用 @ai-shop/core/datetime 的 ${use}`).toEqual(ok);
  });
});
