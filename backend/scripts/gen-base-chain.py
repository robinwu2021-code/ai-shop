#!/usr/bin/env python3
"""基础功能域调用链生成器：Pocket 页面 → API → Controller 方法 → Service 方法 → Mapper 方法 → n_base 表。

范围：落在 n_base（平台基础库与基础能力库合并后的库）的表。表清单与分组以
[n_base 上线交接](../../docs/handoff/n-base-window-2026-12-02/n_base上线交接.md) §一 为准（1.1–1.6），
另读 `docs/technical/基础功能域清单/n_base实库表.tsv`（.61 实库导出，人工刷新）核对两边是否一致。

做法：复用 `gen-retail-chain.py` 的页面追踪与服务端追踪（口径见其 README §1），但页面取 Pocket 全部模块（含美业、餐饮），
再按「链路触达 n_base 表」过滤各层；另从全部服务端端点（不限 Pocket 是否调用，含运营端、C 端）出一张端点 → n_base 表。
`BizIdentityResolverImpl`（门店身份解析）是每个 /biz 请求的公共上下文，链路里不展开，单列在 README。

用法：python3 backend/scripts/gen-base-chain.py [--check]
"""
import collections
import importlib.util
import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs/technical/基础功能域清单"
HANDOFF = ROOT / "docs/handoff/n-base-window-2026-12-02/n_base上线交接.md"
LIVE = OUT / "n_base实库表.tsv"   # 表 \t 行数 \t 注释（.61 information_schema 导出）

GENERATED = ["00-n_base表.tsv", "01-页面.tsv", "02-API.tsv", "03-Controller.tsv", "04-Service.tsv", "05-Mapper.tsv",
             "06-数据库.tsv", "10-页面-API.tsv", "11-API-表.tsv", "12-全部端点-表.tsv", "10-关联.md", "README.md"]


def load_rc():
    p = ROOT / "backend/scripts/gen-retail-chain.py"
    sys.path.insert(0, str(p.parent))
    spec = importlib.util.spec_from_file_location("retail_chain", p)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def read_tsv(path):
    lines = path.read_text(encoding="utf-8").splitlines()
    head = lines[0].split("\t")
    return head, [l.split("\t") for l in lines[1:] if l]


def tsv(rows):
    return "\n".join("\t".join(str(c).replace("\t", " ").replace("\n", " ") for c in r) for r in rows) + "\n"


def nbase_groups():
    """交接文档 §一：表 → (分组, 类别)"""
    groups, sec = {}, None
    for line in HANDOFF.read_text(encoding="utf-8").splitlines():
        m = re.match(r"### (1\.[1-7]) (.+?)（", line)
        if m:
            sec = None if m.group(1) == "1.7" else m.group(1) + " " + m.group(2)
            continue
        if line.startswith("## ") and not line.startswith("## 一"):
            sec = None
        if sec and line.startswith("|") and "`" in line:
            cells = [c.strip() for c in line.strip("|").split("|")]
            kind = re.sub(r"[*`]", "", cells[1]) if len(cells) > 1 else ""
            for t in re.findall(r"`([a-z][a-z0-9_]+)`", cells[0]):
                groups.setdefault(t, (sec, kind))
    return groups


def sql_refs(tables):
    """生产代码里 SQL 字符串、@TableName 直接写到表名的类（JdbcTemplate、端口实现、手写 SQL）：表 → {类}"""
    refs = collections.defaultdict(set)
    pat = re.compile(r"(?<![A-Za-z0-9_])(" + "|".join(sorted(map(re.escape, tables), key=len, reverse=True)) + r")(?![A-Za-z0-9_])")
    for base in ("backend", "backend-plugins"):
        for f in (ROOT / base).rglob("*.java"):
            fs = str(f)
            if "/src/main/java/" not in fs or "/.claude/" in fs:
                continue
            src = f.read_text(encoding="utf-8", errors="ignore")
            for lit in re.findall(r'"(?:[^"\\\n]|\\.)*"|"""[\s\S]*?"""', src):
                for t in pat.findall(lit):
                    refs[t].add(f.stem)
    return refs


def side(path):
    seg = path.strip("/").split("/")[0] if path.strip("/") else ""
    return {"biz": "B端", "ops": "运营端", "admin": "运营端", "api": "C端", "c": "C端", "app": "C端",
            "common": "公共", "auth": "公共", "open": "开放", "internal": "内部"}.get(seg, "其他")


def main():
    check = "--check" in sys.argv
    groups = nbase_groups()
    live = {}
    if LIVE.exists():
        for line in LIVE.read_text(encoding="utf-8").splitlines():
            p = line.split("\t")
            if p and p[0]:
                live[p[0]] = p[1:] + ["", ""]
    if live:   # 交接文档里还提到触发器等非表名：以实库为准
        groups = {t: g for t, g in groups.items() if t in live}
    for t in live:
        if t.startswith("nf_bak_"):
            groups.setdefault(t, ("1.6 迁移备份表", "备份"))
    nbase = set(groups) | set(live)

    rc = load_rc()
    with tempfile.TemporaryDirectory() as tmp:
        rc.OUT = Path(tmp)
        rc.EXCLUDED_MODULES = set()
        rc.MODULE_GROUP.update({"feature/beauty": "美业", "feature/dine": "餐饮"})
        argv, sys.argv = sys.argv, [sys.argv[0]]
        rc.main()
        sys.argv = argv
        layer = {n: read_tsv(Path(tmp) / n) for n in
                 ["01-页面.tsv", "02-API.tsv", "03-Controller.tsv", "04-Service.tsv", "05-Mapper.tsv",
                  "06-数据库.tsv", "10-页面-API.tsv", "11-API-表.tsv"]}
    ctx_tables = {t: ms for t, ms in rc.CONTEXT_TABLES.items() if t != "__apis__"}

    # ---- 以 11-API-表 为准：触达 n_base 表的链路行
    h, chain = layer["11-API-表.tsv"]
    ti = h.index("表")
    chain_b = [r for r in chain if r[ti] in nbase]
    apis = {r[0] for r in chain_b}
    svcs = {r[2] for r in chain_b}
    maps = {r[3] for r in chain_b}
    ctls = {r[1] for r in chain_b}

    h, pa = layer["10-页面-API.tsv"]
    pa_b = [r for r in pa if r[3] in apis or r[4] in apis]
    pages = {r[0] for r in pa_b}

    def keep(name, pred):
        head, rows = layer[name]
        return [head] + [r for r in rows if pred(head, r)]

    out = {}
    out["01-页面.tsv"] = keep("01-页面.tsv", lambda hd, r: r[hd.index("页面键（模块/Screen）")] in pages)
    out["02-API.tsv"] = keep("02-API.tsv", lambda hd, r: r[0] in apis)
    out["03-Controller.tsv"] = keep("03-Controller.tsv", lambda hd, r: r[0] in ctls)
    out["04-Service.tsv"] = keep("04-Service.tsv", lambda hd, r: r[0] in svcs)
    out["05-Mapper.tsv"] = keep("05-Mapper.tsv", lambda hd, r: r[0] in maps)
    out["06-数据库.tsv"] = keep("06-数据库.tsv", lambda hd, r: r[0] in nbase)
    out["10-页面-API.tsv"] = [layer["10-页面-API.tsv"][0]] + pa_b
    out["11-API-表.tsv"] = [layer["11-API-表.tsv"][0]] + chain_b

    # ---- 全部服务端端点 → n_base 表（不限 Pocket）
    eps = rc.endpoints(rc.dbmap_ix, rc.SvcTracer(rc.dbmap_ix))
    all_rows = [["端", "API 键", "Controller#方法", "Pocket 页面数", "触达 n_base 表", "经过的服务方法数", "其他库的表"]]
    ep_tables = collections.defaultdict(set)
    page_cnt = collections.Counter(r[3] for r in pa_b)
    for k in sorted(eps):
        for e in eps[k]:
            tbs = {c[4] for c in e["calls"]}
            hit = sorted(tbs & nbase)
            if not hit:
                continue
            for t in hit:
                ep_tables[t].add(k)
            all_rows.append([side(e["path"]), k, e["ctl"], page_cnt.get(k, 0), ",".join(hit), len(e["svcs"]),
                             ",".join(sorted(tbs - nbase))])
    out["12-全部端点-表.tsv"] = all_rows

    # ---- n_base 表清单（交接文档分组 + 实库 + 三种触达）
    hb, tabs = layer["06-数据库.tsv"]
    tab_pages = {r[0]: r[hb.index("页面数")] for r in tabs}
    tab_apis = {r[0]: r[hb.index("API 数")] for r in tabs}
    refs = sql_refs(nbase)
    t_rows = [["表", "分组（交接 §一）", "类别", ".61 实库", ".61 行数", "表注释", "Pocket 页面数", "Pocket API 数",
               "全部端点数", "身份解析上下文读", "SQL 字符串引用的类数", "SQL 字符串引用的类"]]
    for t in sorted(nbase, key=lambda t: (groups.get(t, ("9 未分组", ""))[0], t)):
        g, kind = groups.get(t, ("（交接文档未列）", ""))
        lv = live.get(t)
        t_rows.append([t, g, kind, "有" if lv else ("缺" if live else "未导出"), lv[0] if lv else "",
                       lv[1] if lv else "", tab_pages.get(t, 0), tab_apis.get(t, 0), len(ep_tables.get(t, ())),
                       "是" if t in ctx_tables else "", len(refs.get(t, ())), "、".join(sorted(refs.get(t, ()))[:12])
                       + (" …" if len(refs.get(t, ())) > 12 else "")])
    out["00-n_base表.tsv"] = t_rows

    texts = {n: tsv(rows) for n, rows in out.items()}
    texts["10-关联.md"] = render_pages(out)
    texts["README.md"] = render_readme(out, groups, live, ctx_tables, rc)

    stale = []
    OUT.mkdir(parents=True, exist_ok=True)
    for name, text in texts.items():
        path = OUT / name
        old = path.read_text(encoding="utf-8") if path.exists() else None
        if old != text:
            stale.append(name)
            if not check:
                path.write_text(text, encoding="utf-8")
    if check and stale:
        sys.exit("基础功能域清单已过期，重跑 gen-base-chain.py：" + "、".join(stale))
    print(f"基础功能域：页面 {len(out['01-页面.tsv']) - 1}，API {len(apis)}，Controller 方法 {len(ctls)}，"
          f"服务方法 {len(svcs)}，Mapper 方法 {len(maps)}，n_base 表 {len(nbase)}，全部端点 {len(all_rows) - 1} 行"
          + ("（已过期）" if stale else ""))


def render_pages(out):
    """按页面阅读：页面 → API → n_base 表"""
    h1, *p_rows = out["01-页面.tsv"]
    chain = collections.defaultdict(set)
    for r in out["11-API-表.tsv"][1:]:
        chain[r[0]].add(r[6])
    by_page = collections.defaultdict(list)
    for r in out["10-页面-API.tsv"][1:]:
        by_page[r[0]].append(r)
    lines = ["# 基础功能域 · 按页面阅读", "",
             "> 生成：`python3 backend/scripts/gen-base-chain.py`。每页只列触达 n_base 表的接口；方法级链路见 [11-API-表.tsv](11-API-表.tsv)。", ""]
    gi, ki, ni, ci = (h1.index(x) for x in ("分组", "页面键（模块/Screen）", "页面名", "原型编号"))
    cur = None
    for r in sorted(p_rows, key=lambda r: (r[gi], r[ki])):
        if r[gi] != cur:
            cur = r[gi]
            lines += [f"## {cur}", ""]
        lines += [f"### `{r[ki]}` {r[ni]} {('（' + r[ci] + '）') if r[ci] else ''}".rstrip(), "",
                  "| 时机 | API | n_base 表 |", "|---|---|---|"]
        for pr in sorted(by_page[r[ki]], key=lambda x: (x[2] != "首屏", x[3])):
            key = pr[4] if pr[4] in chain else pr[3]
            tb = "、".join(f"`{t}`" for t in sorted(chain.get(key, ())))
            if tb:
                lines.append(f"| {pr[2]} | `{pr[3]}` | {tb} |")
        lines.append("")
    return "\n".join(lines)


def render_readme(out, groups, live, ctx_tables, rc):
    n = {k: len(v) - 1 for k, v in out.items()}
    t_rows = out["00-n_base表.tsv"][1:]
    by_group = collections.Counter(r[1] for r in t_rows)
    port_only = [r[0] for r in t_rows if r[6] == 0 and r[8] == 0 and not r[9] and r[10] and not r[0].startswith("nf_bak")]
    untouched = [r[0] for r in t_rows if r[6] == 0 and r[8] == 0 and not r[9] and not r[10] and not r[0].startswith("nf_bak")]
    missing_live = [r[0] for r in t_rows if r[3] == "缺"]
    not_in_doc = [r[0] for r in t_rows if r[1] == "（交接文档未列）"]
    side_cnt = collections.Counter(r[0] for r in out["12-全部端点-表.tsv"][1:])
    top = sorted(t_rows, key=lambda r: (-int(r[6]), -r[8]))[:12]
    pages = out["01-页面.tsv"]
    pg_group = collections.Counter(r[pages[0].index("分组")] for r in pages[1:])
    kinds = collections.Counter(r[4] for r in out["11-API-表.tsv"][1:])
    lines = [
        "# 基础功能域清单：页面 → API → Controller → Service → Mapper → n_base 表", "",
        "> 生成：`python3 backend/scripts/gen-base-chain.py`（`--check` 只比对；需要同级目录 `../pocket`）。除 `n_base实库表.tsv`（.61 导出）、"
        "[20-任务清单.md](20-任务清单.md)、[30-测试交接.md](30-测试交接.md) 外都是生成的，不手改。",
        "> 口径同 [零售调用链](../交易开发清单/70-零售调用链/README.md) §1（追踪方法与局限）与 [整理策略](../交易开发清单/00-整理策略.md)（分层清单 + 关联键）；"
        "范围换成「链路触达 n_base 表」，页面取 Pocket 全部模块（含美业、餐饮）。", "",
        "## 1 统计", "",
        "| 层 | 数量 | 明细 |", "|---|---:|---|",
        f"| n_base 表 | {n['00-n_base表.tsv']}（.61 实库 {len(live)}） | [00-n_base表.tsv](00-n_base表.tsv) |",
        f"| Pocket 页面（触达 n_base） | {n['01-页面.tsv']} | [01-页面.tsv](01-页面.tsv) |",
        f"| API（Pocket 调用且触达 n_base） | {len({r[0] for r in out['02-API.tsv'][1:]})} | [02-API.tsv](02-API.tsv) |",
        f"| Controller 方法 | {n['03-Controller.tsv']} | [03-Controller.tsv](03-Controller.tsv) |",
        f"| 服务方法 | {n['04-Service.tsv']} | [04-Service.tsv](04-Service.tsv) |",
        f"| Mapper 方法 | {n['05-Mapper.tsv']}（链路行按种类：" + "、".join(f"{k or '空'} {v}" for k, v in sorted(kinds.items())) + "） | [05-Mapper.tsv](05-Mapper.tsv) |",
        f"| 表（Pocket 链路触达） | {n['06-数据库.tsv']} | [06-数据库.tsv](06-数据库.tsv) |",
        f"| 全部服务端端点（不限 Pocket） | {n['12-全部端点-表.tsv']}（" + "、".join(f"{k} {v}" for k, v in side_cnt.most_common()) + "） | [12-全部端点-表.tsv](12-全部端点-表.tsv) |",
        f"| 关联 | 页面→API {n['10-页面-API.tsv']} 行；API→表 {n['11-API-表.tsv']} 行 | [10-页面-API.tsv](10-页面-API.tsv)、[11-API-表.tsv](11-API-表.tsv)；按页面读 [10-关联.md](10-关联.md) |",
        "",
        "**n_base 分组**：" + "、".join(f"{g} {c}" for g, c in sorted(by_group.items())), "",
        "**页面分组**：" + "、".join(f"{g} {c}" for g, c in sorted(pg_group.items())), "",
        "## 2 公共上下文：门店身份解析（每个 /biz 请求都经过，链路里不展开）", "",
        "`BizIdentityResolverImpl` 在网关解析「谁、哪个主体、哪家店、什么权限」，读下列 n_base 表。改这些表会影响全部 B 端接口。"
        "另经 `StoreRoleGrants`、`storePermissionGrants` 读门店角色与权限码授权（`mch_grant`、`mch_role`、`mch_role_point`、`sys_function_point`），"
        "这两处经端口实现，下表追不到：", "",
        "| 表 | 读它的 Mapper 方法 |", "|---|---|",
    ]
    for t in sorted(ctx_tables):
        lines.append(f"| `{t}` | " + "；".join(f"`{m}`" for m in sorted(ctx_tables[t])[:4]) + (" …" if len(ctx_tables[t]) > 4 else "") + " |")
    lines += ["", "## 3 被最多页面触达的 n_base 表", "", "| 表 | 分组 | Pocket 页面数 | Pocket API 数 | 全部端点数 |", "|---|---|---:|---:|---:|"]
    for r in top:
        lines.append(f"| `{r[0]}` | {r[1]} | {r[6]} | {r[7]} | {r[8]} |")
    lines += ["", "## 4 对账", "",
              f"- 交接文档 §一 与 .61 实库：实库缺 {len(missing_live)} 张" + ("（" + "、".join(f"`{t}`" for t in missing_live) + "）" if missing_live else "")
              + f"；实库有而交接文档未列 {len(not_in_doc)} 张" + ("（" + "、".join(f"`{t}`" for t in not_in_doc) + "）" if not_in_doc else "") + "。",
              f"- 端点链路追不到、但生产代码里有类用 SQL 字符串或 `@TableName` 直接访问的表 {len(port_only)} 张（经 JdbcTemplate、端口实现、会话存储等，"
              "链路在 `*Port`/`*Facade` 处止步）：" + ("、".join(f"`{t}`" for t in port_only) or "无") + "。类名见 00-n_base表.tsv 末两列；测试按功能覆盖（见 30-测试交接）。",
              f"- 端点追不到、代码里也找不到表名的 {len(untouched)} 张（不含备份表）：" + ("、".join(f"`{t}`" for t in untouched) or "无")
              + "。可能是动态拼表名或确实没有入口。", "",
              "## 5 下一步", "",
              "- 本会话任务与状态：[20-任务清单.md](20-任务清单.md)",
              "- 交给测试会话的统一测试范围：[30-测试交接.md](30-测试交接.md)", ""]
    return "\n".join(lines)


if __name__ == "__main__":
    main()
