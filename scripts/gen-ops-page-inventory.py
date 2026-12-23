#!/usr/bin/env python3
"""运营端「菜单 → 页面 → 核心表 → 增删查改 → 抽屉/弹窗」清单。

全部从代码推出来，不手写：
  · ops-web/lib/nav.ts                    菜单（主菜单 / 分组 / 子功能 / 链接）
  · ops-web/lib/platform-menu-aliases.json、platform-nav.ts  不在 nav.ts 里的入口（客户管理、支付中心、电子发票二级菜单）
  · ops-web/app/**                        页签由哪个文件承载、调了哪些 api.*、开了哪些抽屉
  · ops-web/lib/api/https/*.ts            api 方法 → 端点
  · docs/technical/API清单/endpoints.tsv  端点 → 触达的表
  · ops-web/known-mock-endpoints.txt      页面在调、后端还没有的端点（check-ops-contract.mjs 保证它准）

用法： python3 scripts/gen-ops-page-inventory.py [--check]
"""
import collections, csv, json, pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
WEB = ROOT / "ops-web"
DOC = ROOT / "docs/technical/reference/运营端-菜单页面功能清单.md"
MISSING = WEB / "known-mock-endpoints.txt"
TSV = ROOT / "docs/technical/API清单/endpoints.tsv"
# 每个写端点都会顺带写的表，不是任何页面的「核心表」
NOISE = {"sys_audit_log", "sys_outbox", "sys_setting", "sys_notify_log", "notify_message", "ops_staff"}
# 页面一打开就跳去支付中心的旧入口：原组件还在，但没人看得到，不算「后端没有」
JUMPS = {"/orders?tab=pay", "/orders?tab=repair", "/finance?tab=pay-channels"}
DRAWER = re.compile(r"<(Drawer|FormDrawer|FormDialog|AdmissionDetailDrawer)(?=[\s>])")


def nav():
    src = (WEB / "lib/nav.ts").read_text()
    src = src[src.index("export const NAV: NavSection[]"):]
    src = src[:src.index("\n];")]
    section = None
    for line in src.splitlines():
        if line.strip().startswith("//"):
            continue
        m = re.search(r'\bkey: "(\w+)", label: "([^"]+)"', line)
        if m:
            section = m.group(2)
            continue
        m = re.search(r'\{ href: "([^"]+)", label: "([^"]+)"', line)
        if m:
            g = re.search(r'group: "([^"]+)"', line)
            yield section, g.group(1) if g else "—", m.group(2), m.group(1), "gated:" in line
    names = {"customers": "客户管理", "payment-center": "支付中心"}
    aliases = json.loads((WEB / "lib/platform-menu-aliases.json").read_text())
    for a in sorted(aliases, key=lambda a: a["href"].split("?")[0]):
        yield names[a["href"].strip("/").split("?")[0]], a["group"], a["label"], a["href"], False
    for href, label in re.findall(r"\{ href: '(/e-invoices[^']*)', label: '([^']+)'", (WEB / "lib/platform-nav.ts").read_text()):
        yield "电子发票", "电子发票", label, href, False


def norm(p):
    return re.sub(r"\$?\{[^}]*\}", "*", p.split("?")[0])


def api_methods():
    out = {}
    for f in (WEB / "lib/api/https").glob("*.ts"):
        if f.name.endswith(".test.ts"):
            continue
        s = f.read_text()
        heads = list(re.finditer(r"^  (?:async )?(\w+)(?::|\()", s, re.M))
        for i, h in enumerate(heads):
            body = s[h.start(): heads[i + 1].start() if i + 1 < len(heads) else len(s)]
            calls = re.findall(r"\.(get|post|put|del|delete|patch)(?:<[^(]*>)?\(\s*[\"'`]([^\"'`]+)", body)
            if calls:
                out.setdefault(h.group(1), []).extend((v.upper().replace("DELETE", "DEL").replace("DEL", "DELETE"), norm(p)) for v, p in calls)
    return out


def endpoints():
    out = collections.defaultdict(set)
    with TSV.open() as fh:
        for r in csv.DictReader(fh, delimiter="\t"):
            tables = {t.strip() for t in (r["触达表"] or "").split(",") if t.strip()}
            for p in (r["现路径"], r["新路径"]):
                out[(r["方法"], norm(p))] |= tables
    return out


def closure(path):
    """文件 + 它引用的同级业务文件（不进 components / lib）。"""
    seen, todo = [], [path]
    while todo:
        p = todo.pop()
        if p in seen or not p.exists():
            continue
        seen.append(p)
        for imp in re.findall(r'from "(\.[^"]+)"', p.read_text()):
            q = (p.parent / (imp + ".tsx")).resolve()
            if q.exists():
                todo.append(q)
    return seen


def carrier(href):
    """这个菜单项由哪些文件承载；第二个值表示它是否还写在 page.tsx 里。"""
    path, _, query = href.partition("?")
    page = WEB / "app" / path.strip("/") / "page.tsx"
    if not page.exists():
        return [], False
    s = page.read_text()
    if path == "/payment-center":  # 页签 → 组件是一张映射表，不是 {tab === … &&}
        tab = query.partition("tab=")[2]
        name = re.search(r'^  "?%s"?: (\w+),' % re.escape(tab), s, re.M).group(1)
        return closure((page.parent / (re.search(r'\{ %s \} from "(\.[^"]+)"' % name, s).group(1) + ".tsx")).resolve()), False
    tab = dict(kv.split("=", 1) for kv in query.split("&") if "=" in kv).get("tab")
    keys = re.search(r"TAB_KEYS\s*=\s*\[(.*?)\]", s, re.S)
    if not keys:
        return closure(page), False
    tab = tab or re.findall(r'"([\w-]+)"', keys.group(1))[0]
    # 只认这个页签自己的分支：`{tab === "x" && …` 到下一个同级 `{` 或空行为止
    for m in re.finditer(r'^( *)\{\(?[^{}\n]*tab === "%s"[^{}\n]*&& (.*?)(?=^\1\S|\Z)' % re.escape(tab), s, re.S | re.M):
        for name in re.findall(r"<([A-Z]\w+)", m.group(2)):
            imp = re.search(r'import \{[^}]*\b%s\b[^}]*\} from "(\.[^"]+)"' % name, s)
            # 小卡片、小面板只是这一页的一部分，页签主体仍在 page.tsx 里
            if imp and not re.search(r"(Card|Panel|Notice|Axes|Drawer|Dialog|Badge)$", name):
                f = (page.parent / (imp.group(1) + ".tsx")).resolve()
                if f.exists():
                    return closure(f), False
    # 几个页签挤在一行里的写法：`{tab==="x"&&<XTab/>}`
    m = re.search(r'tab\s*===\s*"%s"\s*&&\s*<([A-Z]\w+)' % re.escape(tab), s)
    imp = m and re.search(r'import \{[^}]*\b%s\b[^}]*\} from "(\.[^"]+)"' % m.group(1), s)
    if imp:
        return closure((page.parent / (imp.group(1) + ".tsx")).resolve()), False
    return [page], True


def main():
    methods, eps = api_methods(), endpoints()
    missing = {(v, norm(p)) for v, p in re.findall(r"^(GET|POST|PUT|DELETE) (\S+)", MISSING.read_text(), re.M)}
    rows, inline = [], 0
    for section, group, label, href, gated in nav():
        files, is_inline = carrier(href)
        inline += is_inline
        near_pay = href.startswith("/payment-center")
        src = "" if near_pay else "\n".join(f.read_text() for f in files)
        verbs, tables, writes = collections.Counter(), collections.Counter(), collections.Counter()
        called = set()
        for name in set(re.findall(r"\bapi\s*\.\s*(\w+)", src)):
            for verb, p in methods.get(name, []):
                called.add((verb, p))
                low = name.lower()
                kind = ("查" if verb == "GET" else
                        "删" if verb == "DELETE" or re.match(r"(remove|delete|archive)", low) else
                        "增" if re.match(r"(create|add|new|issue|open|submit)", low) else
                        "改")
                if re.match(r"(save|upsert)", low):
                    verbs["增"] += 1
                verbs[kind] += 1
                for t in eps.get((verb, p), set()) - NOISE:
                    (tables if verb == "GET" else writes)[t] += 1
        drawers = sum(len(DRAWER.findall(f.read_text())) for f in files)
        rows.append((section, group, label, href, gated,
                     (str(files[0].relative_to(WEB / "app")) if files else "—"), is_inline,
                     (tables, writes), "".join(k for k in "增删查改" if verbs[k]) or "—", drawers,
                     "跳转支付中心" if href in JUMPS else f"缺 {len(called & missing)}/{len(called)}" if called & missing else ""))
    # 核心表 = 读写都碰到的优先；到处都碰的表（门店、主体）按出现的页面数降权
    seen_by = collections.Counter(t for f, (r, w) in {x[5]: x[7] for x in rows}.items() for t in set(r) | set(w))

    def pick(r, w):
        score = {t: (r[t] + 2 * w[t]) / seen_by[t] for t in set(r) | set(w)}
        both = {t: n for t, n in score.items() if r[t] and w[t]} or score
        return [t for t, _ in sorted(both.items(), key=lambda x: (-x[1], x[0]))[:2]]

    # 平台商城的端点清单只登记到鉴权时读的账号与角色表，推不出业务表，留空比写错好
    rows = [x[:7] + ([] if x[3].startswith("/mall") else pick(*x[7]),) + x[8:] for x in rows]
    lacking = [x for x in rows if x[-1].startswith("缺")]
    dead = [x for x in lacking if len(set(re.findall(r"\d+", x[-1]))) == 1]
    out = ["# 运营端 · 菜单页面功能清单", "",
           "> 状态：**生成物**，勿手改 —— 由 `python3 scripts/gen-ops-page-inventory.py` 生成。",
           "> 页面怎么拼、什么用抽屉什么用弹窗，见 [规范-运营端-列表与抽屉](../design/规范-运营端-列表与抽屉.md)。", "",
           f"共 {len(rows)} 个子功能，其中 {inline} 个仍写在 `page.tsx` 里、与同页其它页签混在一起"
           "（标 ⚠，它们的表与动作是**整页合计**，不是单个页签的）。",
           f"{len(lacking)} 个子功能调了后端没有的接口，其中 {len(dead)} 个**一个接口都没有** —— mock 下看着正常，连真后端打不开。", "",
           "- **核心表**：由页面调用的端点反查触达表推出，读写都碰到的优先；空白表示端点清单里没有对应记录（平台商城、结算分账等）。",
           "- **动作**：按 API 方法名与 HTTP 方法归类，`save*` 同时算增和改。",
           "- **浮层**：该页面文件（含它引用的同级组件）里抽屉与弹窗的个数，不含确认框。",
           "- **后端**：`缺 a/b` 是这一页调的 b 个接口里有 a 个后端还没有；空白是都有；`跳转支付中心` 是旧入口，打开即跳走。只看接口在不在，不看表在不在。",
           "- 支付中心走 near-pay，接口与表不在这个仓库，所以核心表、动作、后端三列留空。", ""]
    cur = None
    for sec, group, label, href, gated, f, inl, core, crud, n, gap in rows:
        if sec != cur:
            cur = sec
            out += ["", f"## {sec}", "", "| 分组 | 子功能 | 链接 | 页面文件 | 核心表 | 动作 | 浮层 | 后端 |", "|---|---|---|---|---|---|--:|---|"]
        out.append(f"| {group} | {label}{'（按部署开关）' if gated else ''} | `{href}` | {'⚠ ' if inl else ''}`{f}` | "
                   f"{'、'.join(f'`{t}`' for t in core)} | {crud} | {n} | {gap} |")
    text = "\n".join(out) + "\n"
    if "--check" in sys.argv:
        ok = DOC.exists() and DOC.read_text() == text
        print("✓ 清单是最新的" if ok else "✗ 清单过期：python3 scripts/gen-ops-page-inventory.py")
        sys.exit(0 if ok else 1)
    DOC.write_text(text)
    print(f"✓ {len(rows)} 个子功能，{inline} 个写在 page.tsx 里")


main()
