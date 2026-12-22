#!/usr/bin/env python3
"""泛零售：把场景走到的节点，跟接口、库表、代码三样东西对一遍。

读  两份领域对象文档的节点表（接口、服务方法、表三栏）与场景清单的步骤表（经 gen-general-retail-flows.py）
    docs/technical/泛零售-盘点/接口.tsv、表.tsv、端口.tsv      从代码生成的底表
    backend、backend-plugins 下的 src/main/java                类、方法、@TableName、SQL 与路径字面量
写  docs/technical/泛零售-对齐.md、.tsv

三个方向：
  正向  节点表里写的每个接口、每张表、每个服务方法，在底表或代码里找不找得到
  反向  底表里零售两个域的接口、表、端口，有没有节点或对象认领
  场景  每个场景的主路径落到多少接口、表、方法，其中对不上的有几个

只核「写的东西在不在」，不核「行为对不对」；没有运行任何代码。

用法  python3 scripts/check-general-retail-align.py          # 重新生成
      python3 scripts/check-general-retail-align.py --check  # 只校验是否最新
"""
import csv
import importlib.util
import os
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TECH = ROOT / "docs/technical"
INV = TECH / "泛零售-盘点"
spec = importlib.util.spec_from_file_location("flows", ROOT / "scripts/gen-general-retail-flows.py")
flows = importlib.util.module_from_spec(spec)
spec.loader.exec_module(flows)

OK, OUTSIDE, MISS, SKIP = "对上", "底表外，代码里有", "没找到", "简写，没核"


def tsv(name):
    with open(INV / name, encoding="utf-8") as f:
        return list(csv.DictReader(f, delimiter="\t"))


def norm(path):
    return re.sub(r"\{[^}]*\}", "{}", path.rstrip("/"))


def scan_code():
    classes, tables, text = defaultdict(list), set(), {}
    walk = [w for top in ("backend", "backend-plugins") for w in os.walk(ROOT / top)]
    for base, dirs, files in walk:
        dirs[:] = [d for d in dirs if d not in ("target", "node_modules", ".git", "test")]
        if "/src/main/java" not in base.replace(os.sep, "/"):
            continue
        for fn in files:
            if fn.endswith(".java"):
                p = Path(base) / fn
                t = p.read_text(encoding="utf-8", errors="ignore")
                classes[fn[:-5]].append(p)
                text[p] = t
                tables.update(re.findall(r'@TableName\(\s*(?:value\s*=\s*)?"([a-z0-9_]+)"', t))
    return classes, tables, text


def main():
    scenes, nodes, feats, objs, trans = flows.load()
    api_rows, table_rows, port_rows = tsv("接口.tsv"), tsv("表.tsv"), tsv("端口.tsv")
    api_set = {(r["方法"], norm(r["路径"])) for r in api_rows}
    table_set = {r["表名"] for r in table_rows}
    classes, code_tables, text = scan_code()
    all_code = "\n".join(text.values())
    doc_text = "".join((TECH / f"泛零售-领域对象-{d}.md").read_text(encoding="utf-8") for d, _ in flows.DOMAINS)

    used_by = defaultdict(set)  # 节点 -> 场景
    for gs, sc in scenes.items():
        for st in sc["steps"]:
            for n in flows.step_kind(st, nodes)[1]:
                used_by[n].add(gs)

    items = []  # (节点, 类别, 项, 结果)
    ref_api, ref_tables = set(), set()
    for n, nd in nodes.items():
        cell = nd["接口"]
        for m, p in re.findall(r"\b(GET|POST|PUT|DELETE|PATCH)\s+(/[A-Za-z0-9_\-/{}.:]+)", cell):
            key = (m, norm(p))
            ref_api.add(key)
            if key in api_set:
                res = OK
            else:
                tail = "/" + norm(p).split("/")[-1]
                res = OUTSIDE if f'"{norm(p)}"' in all_code or (len(tail) > 4 and f'{tail}"' in all_code) else MISS
            items.append((n, "接口", f"{m} {p}", res))
        for p in re.findall(r"`(/[A-Za-z0-9_\-/{}.]+)`", cell):
            items.append((n, "接口", p, SKIP))
        for t in dict.fromkeys(re.findall(r"`([a-z]{2,5}_[a-z0-9_]+)`", nd["表"])):
            ref_tables.add(t)
            res = OK if t in table_set else OUTSIDE if t in code_tables or re.search(rf"\b{t}\b", all_code) else MISS
            items.append((n, "表", t, res))
        last = None
        for cls, meth in re.findall(r"([A-Z][A-Za-z0-9]+)?#([a-zA-Z0-9_]+)", nd["服务方法"]):
            last = cls or last
            if not last:
                items.append((n, "方法", f"#{meth}", SKIP))
                continue
            files = classes.get(last, []) + classes.get(last + "Impl", [])
            if not files:
                res = MISS
            else:
                res = OK if any(re.search(rf"\b{re.escape(meth)}\s*\(", text[f]) for f in files) else "类在，方法没找到"
            items.append((n, "方法", f"{last}#{meth}", res))

    head = subprocess.run(["git", "log", "-1", "--format=%h"], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    kinds = ("接口", "表", "方法")
    md = ["# 泛零售对齐：场景 × 接口 × 库表 × 代码", "",
          "> 状态：脚本生成 · 只核名字在不在，没有运行过",
          "> 依据：[泛零售功能重整方案](泛零售-重整方案.md) §4。本文由 `python3 scripts/check-general-retail-align.py` 生成，不要手改。",
          "> 它核的是「节点表里写的接口、表、服务方法在不在」，对照物是[盘点底表](泛零售-盘点/README.md)与后端源码；"
          "**不核行为对不对，没有运行任何代码**。逐项结果在 [泛零售-对齐.tsv](泛零售-对齐.tsv)。", "",
          "## 1 正向：节点表里写的，找不找得到", "",
          "| 类别 | 写了多少处 | 对上 | 底表外，代码里有 | 类在，方法没找到 | 没找到 | 简写，没核 |", "|---|---:|---:|---:|---:|---:|---:|"]
    for k in kinds:
        c = Counter(r for _, kk, _, r in items if kk == k)
        md.append(f"| {k} | {sum(c.values())} | {c[OK]} | {c[OUTSIDE]} | {c['类在，方法没找到']} | {c[MISS]} | {c[SKIP]} |")
    md += ["", "「底表外，代码里有」：盘点底表只收商品域、订单域的接口与表，别的域（库存、会员、支付组）的不在里面，改到源码里找。", "",
           "### 1.1 没找到或方法没找到的", "",
           "这些要么是节点表写错了名字，要么是代码改了名、文档没跟上，要么确实没有。逐条要回代码定。", "",
           "| 节点 | 动作 | 现状 | 类别 | 写的是 | 结果 | 走到它的场景 |", "|---|---|---|---|---|---|---|"]
    bad = [(n, k, it, r) for n, k, it, r in items if r in (MISS, "类在，方法没找到")]
    for n, k, it, r in bad:
        md.append(f"| {n} | {nodes[n]['动作']} | {nodes[n]['现状']} | {k} | `{it}` | {r} | {'、'.join(sorted(used_by[n])) or '—'} |")
    if not bad:
        md.append("| — | 没有 | | | | | |")
    no_landing = [n for n, nd in nodes.items() if nd["现状"] in ("已实现", "部分") and not any(i[0] == n and i[3] in (OK, OUTSIDE) for i in items)]
    md += ["", f"### 1.2 标着已实现或部分、却没有任何一个对得上的落点的节点：{len(no_landing)} 个", "",
           "| 节点 | 动作 | 现状 | 接口栏 | 服务方法栏 |", "|---|---|---|---|---|"]
    md += [f"| {n} | {nodes[n]['动作']} | {nodes[n]['现状']} | {nodes[n]['接口'][:60]} | {nodes[n]['服务方法'][:80]} |" for n in no_landing] or ["| — | 没有 | | | |"]

    # 反向
    md += ["", "## 2 反向：底表里有的，有没有节点认领", "", "### 2.1 接口", "",
           "| 域 | 端 | 底表里的接口 | 有节点写到 | 没有节点写到 |", "|---|---|---:|---:|---:|"]
    cnt = defaultdict(lambda: [0, 0])
    orphan_api = []
    for r in api_rows:
        key = (r["域"], r["端"])
        hit = (r["方法"], norm(r["路径"])) in ref_api
        cnt[key][0 if hit else 1] += 1
        if not hit:
            orphan_api.append(r)
    for (d, e), (a, b) in sorted(cnt.items()):
        md.append(f"| {d} | {e} | {a + b} | {a} | {b} |")
    md += ["", f"底表 {len(api_rows)} 行（同一路径不同控制器各算一行），没有节点写到的 {len(orphan_api)} 行。"
           "没写到不等于没人管：节点是按动作归并的，一个节点常常只写主接口；归域依据是「只凭触达的表」的接口，多半属于别的域。"
           "逐行在 TSV 里，类别是「接口（反向）」。", "",
           "没有节点写到的接口，按底表的归域依据分：", "", "| 归域依据 | 没写到 | 其中路径带参数（旧写法） |", "|---|---:|---:|"]
    by_why = Counter(r["归域依据"] for r in orphan_api)
    md += [f"| {w} | {k} | {sum(1 for r in orphan_api if r['归域依据'] == w and '{' in r['路径'])} |" for w, k in by_why.most_common()]
    md += ["", "「控制器在域的包里」的那些最该看：它们明确属于这两个域，却没有节点认领。按控制器列：", "",
           "| 控制器 | 域 | 端 | 没写到的接口 |", "|---|---|---|---|"]
    own = defaultdict(list)
    for r in orphan_api:
        if r["归域依据"] == "控制器在域的包里":
            own[(r["控制器类#方法"].split("#")[0], r["域"], r["端"])].append(f"`{r['方法']} {r['路径']}`")
    md += [f"| `{c}` | {d} | {e} | {'<br>'.join(v)} |" for (c, d, e), v in sorted(own.items(), key=lambda kv: -len(kv[1]))]
    md += ["",
           "按控制器看，没有节点写到的接口最多的 15 个：", "", "| 控制器 | 域 | 端 | 没写到的接口数 |", "|---|---|---|---:|"]
    by_ctl = Counter((r["控制器类#方法"].split("#")[0], r["域"], r["端"]) for r in orphan_api)
    md += [f"| `{c}` | {d} | {e} | {k} |" for (c, d, e), k in by_ctl.most_common(15)]
    md += ["", "### 2.2 表", "", "| 域 | 表 | 节点用到 | 只在对象或差距里提到 | 文档没提到 |", "|---|---:|---:|---:|---:|"]
    tcnt, silent = defaultdict(lambda: [0, 0, 0]), []
    for r in table_rows:
        lvl = 0 if r["表名"] in ref_tables else 1 if f"`{r['表名']}`" in doc_text else 2
        tcnt[r["域"]][lvl] += 1
        if lvl == 2:
            silent.append(r)
    for d, (a, b, c) in sorted(tcnt.items()):
        md.append(f"| {d} | {a + b + c} | {a} | {b} | {c} |")
    md += ["", "文档完全没提到的表：", "", "| 域 | 表 | 实体类 | 触达端点数 | 表注释 |", "|---|---|---|---:|---|"]
    md += [f"| {r['域']} | `{r['表名']}` | {r['实体类']} | {r['触达端点数']} | {r['表注释（截短）']} |" for r in silent] or ["| — | 没有 | | | |"]
    silent_ports = [r for r in port_rows if r["接口"] not in doc_text]
    md += ["", "### 2.3 端口", "",
           f"底表里 {len(port_rows)} 个端口与内部接口，两份领域对象文档提到 {len(port_rows) - len(silent_ports)} 个，没提到 {len(silent_ports)} 个："
           + ("、".join(f"`{r['接口']}`" for r in silent_ports) or "没有") + "。", ""]

    # 场景
    md += ["## 3 按场景：主路径落到多少接口、表、方法", "",
           "「对不上」= 没找到 + 类在方法没找到。对不上是 0，只说明写的名字都在，不说明这条路能走通。", "",
           "| 场景 | 标题 | 现状 | 步 | 节点 | 接口 | 表 | 方法 | 对不上 | 别的域 | 该有而没有 |", "|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
    by_node = defaultdict(list)
    for it in items:
        by_node[it[0]].append(it)
    for gs, sc in scenes.items():
        ns, ext, gap = set(), 0, 0
        for st in sc["steps"]:
            kind, n = flows.step_kind(st, nodes)
            ns.update(n)
            ext += kind == "ext"
            gap += kind == "bad" and not n
        its = {(k, it, r) for n in ns for _, k, it, r in by_node[n]}
        c = Counter(k for k, _, r in its if r != SKIP)
        wrong = sum(1 for _, _, r in its if r in (MISS, "类在，方法没找到"))
        md.append(f"| {gs} | {sc['title']} | {sc['status']} | {len(sc['steps'])} | {len(ns)} | {c['接口']} | {c['表']} | {c['方法']} | {wrong} | {ext} | {gap} |")

    out_tsv = ["\t".join(["节点", "类别", "项", "结果", "节点现状", "走到它的场景"])]
    out_tsv += ["\t".join([n, k, it, r, nodes[n]["现状"], "、".join(sorted(used_by[n]))]) for n, k, it, r in items]
    out_tsv += ["\t".join(["—", "接口（反向）", f"{r['方法']} {r['路径']}", "没有节点写到", r["域"] + " " + r["端"], r["控制器类#方法"]]) for r in orphan_api]
    out = {TECH / "泛零售-对齐.md": "\n".join(md) + "\n", TECH / "泛零售-对齐.tsv": "\n".join(out_tsv) + "\n"}
    if "--check" in sys.argv:
        strip = lambda t: re.sub(r"v2@[0-9a-f]+", "", t)
        stale = [p.name for p, t in out.items() if not p.exists() or strip(p.read_text(encoding="utf-8")) != strip(t)]
        if stale:
            sys.exit("✗ 过期：" + "、".join(stale) + "（跑 python3 scripts/check-general-retail-align.py）")
        print("✓ 对齐文档是最新的")
        return
    for p, t in out.items():
        p.write_text(t, encoding="utf-8")
    c = Counter((k, r) for _, k, _, r in items)
    print(f"✓ 节点 {len(nodes)}；接口 {sum(v for (k, _), v in c.items() if k == '接口')}、表 {sum(v for (k, _), v in c.items() if k == '表')}、方法 {sum(v for (k, _), v in c.items() if k == '方法')} 处；"
          f"对不上 {len(bad)} 处；没有落点的已实现节点 {len(no_landing)} 个")


if __name__ == "__main__":
    main()
