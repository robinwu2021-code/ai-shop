#!/usr/bin/env python3
"""泛零售：由场景步骤表与两个域的节点表，生成场景调用链、场景流程图和对账文档。

读  docs/requirements/泛零售-场景清单.md          各场景 ### GS-xx 下的步骤表 | 步 | 谁 | 做什么 | 节点 | 功能 |
    docs/requirements/泛零售-功能清单-<域>.md      功能表
    docs/technical/泛零售-领域对象-<域>.md         对象、状态迁移、节点表
写  docs/technical/泛零售-场景调用链.md、.tsv      每个场景每一步落到哪个接口、服务方法、表
    docs/technical/diagrams/retail-general-flow-GS-xx.svg   每个场景一张泳道图
    docs/technical/泛零售-对账.md                  功能、场景、对象、节点四样东西对账的结果

调用链只是把文档里已经写下的落点按场景串起来，不读代码；节点的落点错了，这里跟着错。

用法  python3 scripts/gen-general-retail-flows.py          # 重新生成
      python3 scripts/gen-general-retail-flows.py --check  # 只校验是否最新
"""
import html
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCENES = ROOT / "docs/requirements/泛零售-场景清单.md"
DOMAINS = [("商品域", "P"), ("订单域", "O")]
TECH, DIAG = ROOT / "docs/technical", ROOT / "docs/technical/diagrams"
FONT = "-apple-system,'PingFang SC','Microsoft YaHei','Noto Sans CJK SC',sans-serif"
NODE_HEAD = ["编号", "动作", "对象", "谁触发", "前置", "结果", "接口", "服务方法", "表", "权限码", "旧编号", "现状"]
FEAT_HEAD = ["编号", "功能", "通用性", "适用种类", "后端", "Pocket", "H5", "运营端", "旧编号", "用到的场景", "缺口"]
STEP_HEAD = ["步", "谁", "做什么", "节点", "功能"]
TRANS_HEAD = ["从", "到", "节点", "谁能触发"]
COLOR = {"ok": ("#ECFDF5", "#059669"), "warn": ("#FFFBEB", "#D97706"), "bad": ("#FEF2F2", "#DC2626"), "ext": ("#F5F3FF", "#7C5CD6")}
LEGEND = [("ok", "节点都已实现"), ("warn", "有节点是部分或未核"), ("bad", "有节点未实现，或该有的节点没有"), ("ext", "别的域做的")]


def tables(text, head):
    title, on = "", False
    for line in text.split("\n"):
        if line.startswith("### "):
            title = line[4:].strip()
        if not line.startswith("|"):
            on = False
            continue
        row = [c.strip() for c in line.strip().strip("|").split(" | ")]
        if row == head:
            on = True
        elif on and not set(line) <= set("|-: ") and len(row) == len(head):
            yield title, dict(zip(head, row))


def load():
    text = SCENES.read_text(encoding="utf-8")
    scenes = {}  # GS -> {title, status, steps}
    for m in re.finditer(r"^\| (GS-\d+) \| ([^|]+?) \|.*\| ([^|]+?) \|$", text, re.M):
        if m.group(1) not in scenes:
            st = re.match(r"(能走通|部分能|不能|未核)", m.group(3).strip())
            scenes[m.group(1)] = {"title": m.group(2).strip(), "status": st.group(1) if st else "？", "steps": []}
    for title, row in tables(text, STEP_HEAD):
        gs = re.match(r"GS-\d+", title)
        if gs and gs.group(0) in scenes:
            scenes[gs.group(0)]["steps"].append(row)
    nodes, feats, objs, trans = {}, {}, {}, []
    for domain, _ in DOMAINS:
        o_path, f_path = TECH / f"泛零售-领域对象-{domain}.md", ROOT / f"docs/requirements/泛零售-功能清单-{domain}.md"
        if not (o_path.exists() and f_path.exists()):
            continue
        t = o_path.read_text(encoding="utf-8")
        for m in re.finditer(r"^### (GO-[A-Z]\d+) (.+)$", t, re.M):
            objs[m.group(1)] = m.group(2).strip()
        for _, row in tables(t, NODE_HEAD):
            nodes[row["编号"]] = dict(row, 域=domain)
        for title, row in tables(t, TRANS_HEAD):
            trans.append((title, row))
        for _, row in tables(f_path.read_text(encoding="utf-8"), FEAT_HEAD):
            feats[row["编号"]] = dict(row, 域=domain)
    return scenes, nodes, feats, objs, trans


def step_kind(step, nodes):
    cell = step["节点"]
    ns = [n for n in re.findall(r"GN-[A-Z]\d+", cell) if n in nodes]
    if cell.startswith("外："):
        return "ext", ns
    if not ns:
        return "bad", ns
    states = {nodes[n]["现状"] for n in ns}
    return ("bad" if "未实现" in states else "warn" if states - {"已实现"} else "ok"), ns


def lane_of(step, ns, nodes):
    who = step["谁"]
    if who not in ("系统", "系统定时"):
        return who
    if step["节点"].startswith("外："):
        return step["节点"].split("、")[0][2:]
    return nodes[ns[0]]["域"] if ns else who


def width(s, size):
    return sum(size if ord(c) > 0x2E7F else size * 0.58 for c in s)


def wrap(s, size, limit):
    lines, cur = [], ""
    for ch in s:
        if width(cur + ch, size) > limit:
            lines.append(cur)
            cur = ch
        else:
            cur += ch
    return lines + [cur] if cur else lines


def flow_svg(gs, scene, nodes):
    steps = scene["steps"]
    box_w, col_w, label_w, top = 172, 196, 104, 92
    items, lanes = [], []
    for st in steps:
        kind, ns = step_kind(st, nodes)
        lane = lane_of(st, ns, nodes)
        if lane not in lanes:
            lanes.append(lane)
        text = wrap(st["做什么"], 12, box_w - 20)
        tag = "、".join(ns) if ns else st["节点"]
        tags = wrap(tag, 10.5, box_w - 20)
        items.append({"n": st["步"], "lane": lane, "kind": kind, "text": text, "tags": tags,
                      "h": 30 + 16 * len(text) + 14 * len(tags) + 8})
    people = [l for l in lanes if l in {st["谁"] for st in steps if st["谁"] not in ("系统", "系统定时")}]
    system = [l for l in ("订单域", "商品域") if l in lanes]
    lanes = people + system + [l for l in lanes if l not in people and l not in system]
    lane_h = {l: max(i["h"] for i in items if i["lane"] == l) + 28 for l in lanes}
    lane_y, y = {}, top
    for l in lanes:
        lane_y[l] = y
        y += lane_h[l]
    w, h = label_w + col_w * len(items) + 24, y + 20
    e = html.escape
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}" font-family="{FONT}" role="img" aria-labelledby="t d">',
         f'<title id="t">{e(gs)} {e(scene["title"])} 流程图</title>',
         f'<desc id="d">场景 {e(gs)} 的主路径，共 {len(items)} 步，按做这一步的人或域分成 {len(lanes)} 条泳道：{e("、".join(lanes))}。'
         f'每个方框是一步，下方小字是它落在的业务节点；方框颜色表示节点的现状。场景现状：{e(scene["status"])}。</desc>',
         '<defs><marker id="a" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#475569"/></marker></defs>',
         f'<rect width="{w}" height="{h}" fill="#fff"/>',
         f'<text x="16" y="30" font-size="16" font-weight="600" fill="#1F2933">{e(gs)} {e(scene["title"])}</text>',
         f'<text x="16" y="50" font-size="12" fill="#52606D">主路径 {len(items)} 步 · 现状：{e(scene["status"])} · 变体与异常见场景清单</text>']
    lx = 16
    for kind, label in LEGEND:
        fill, line = COLOR[kind]
        o.append(f'<rect x="{lx}" y="62" width="14" height="14" rx="3" fill="{fill}" stroke="{line}"/>'
                 f'<text x="{lx + 20}" y="74" font-size="11.5" fill="#1F2933">{label}</text>')
        lx += 20 + width(label, 11.5) + 22
    for n, l in enumerate(lanes):
        o.append(f'<rect x="8" y="{lane_y[l]}" width="{w - 16}" height="{lane_h[l]}" fill="{"#F8FAFC" if n % 2 == 0 else "#fff"}" stroke="#E2E8F0"/>')
        for k, part in enumerate(wrap(l, 12.5, label_w - 20)):
            o.append(f'<text x="18" y="{lane_y[l] + 24 + k * 17}" font-size="12.5" font-weight="600" fill="#334155">{e(part)}</text>')
    pos = []
    for k, i in enumerate(items):
        x = label_w + col_w * k + (col_w - box_w) / 2
        yy = lane_y[i["lane"]] + (lane_h[i["lane"]] - i["h"]) / 2
        pos.append((x, yy))
    for k in range(len(items) - 1):
        (x1, y1), (x2, y2) = pos[k], pos[k + 1]
        a, b = (x1 + box_w, y1 + items[k]["h"] / 2), (x2, y2 + items[k + 1]["h"] / 2)
        bend = (b[0] - a[0]) / 2
        o.append(f'<path d="M{a[0]:.1f} {a[1]:.1f}C{a[0] + bend:.1f} {a[1]:.1f} {b[0] - bend:.1f} {b[1]:.1f} {b[0]:.1f} {b[1]:.1f}" fill="none" stroke="#475569" stroke-width="1.3" marker-end="url(#a)"/>')
    for i, (x, yy) in zip(items, pos):
        fill, line = COLOR[i["kind"]]
        o.append(f'<rect x="{x:.1f}" y="{yy:.1f}" width="{box_w}" height="{i["h"]}" rx="6" fill="{fill}" stroke="{line}" stroke-width="1.2"/>')
        o.append(f'<text x="{x + 10:.1f}" y="{yy + 19:.1f}" font-size="11.5" font-weight="600" fill="{line}">第 {e(i["n"])} 步</text>')
        for k, t in enumerate(i["text"]):
            o.append(f'<text x="{x + 10:.1f}" y="{yy + 38 + k * 16:.1f}" font-size="12" fill="#1F2933">{e(t)}</text>')
        for k, t in enumerate(i["tags"]):
            o.append(f'<text x="{x + 10:.1f}" y="{yy + 38 + len(i["text"]) * 16 + 2 + k * 14:.1f}" font-size="10.5" fill="#52606D">{e(t)}</text>')
    o.append("</svg>")
    return "\n".join(o) + "\n"


def build(scenes, nodes, feats, objs, trans):
    head = subprocess.run(["git", "log", "-1", "--format=%h", "--", str(SCENES), str(TECH / "泛零售-领域对象-商品域.md"),
                           str(TECH / "泛零售-领域对象-订单域.md")], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    out = {}
    tsv = ["\t".join(["场景", "步", "谁", "做什么", "节点", "域", "动作", "对象", "接口", "服务方法", "表", "权限码", "现状"])]
    md = ["# 泛零售场景调用链", "",
          f"> 状态：脚本生成 · 来源文档最后改于 {head}",
          "> 依据：[泛零售功能重整方案](泛零售-重整方案.md) §3.5。本文由 `python3 scripts/gen-general-retail-flows.py` 生成，不要手改。",
          "> 它把[场景清单](../requirements/泛零售-场景清单.md)里每一步挂的节点，换成节点表里写下的接口、服务方法和表。"
          "**落点取自两份领域对象文档，没有另读代码，也没有运行过**；机器可读的一份是 [泛零售-场景调用链.tsv](泛零售-场景调用链.tsv)。", "",
          "## 0 总表", "",
          "| 场景 | 标题 | 现状 | 步数 | 商品域节点 | 订单域节点 | 别的域 | 该有而没有 |", "|---|---|---|---:|---:|---:|---:|---:|"]
    body, used = [], defaultdict(set)
    for gs, sc in scenes.items():
        cnt = Counter()
        rows = []
        for st in sc["steps"]:
            kind, ns = step_kind(st, nodes)
            cnt["外"] += kind == "ext"
            cnt["缺"] += kind == "bad" and not ns
            if not ns:
                rows.append(f"| {st['步']} | {st['谁']} | {st['做什么']} | {st['节点']} | — | — | — | — |")
                tsv.append("\t".join([gs, st["步"], st["谁"], st["做什么"], st["节点"]] + [""] * 8))
            for n in ns:
                nd = nodes[n]
                used[n].add(gs)
                cnt[nd["域"]] += 1
                rows.append(f"| {st['步']} | {st['谁']} | {st['做什么']} | {n} {nd['动作']} | {nd['接口']} | {nd['服务方法']} | {nd['表']} | {nd['现状']} |")
                tsv.append("\t".join([gs, st["步"], st["谁"], st["做什么"], n, nd["域"], nd["动作"], nd["对象"],
                                      nd["接口"].replace("<br>", "；"), nd["服务方法"].replace("<br>", "；"), nd["表"].replace("<br>", "；"), nd["权限码"], nd["现状"]]))
        md.append(f"| [{gs}](#{gs.lower()}) | {sc['title']} | {sc['status']} | {len(sc['steps'])} | {cnt['商品域']} | {cnt['订单域']} | {cnt['外']} | {cnt['缺']} |")
        body += ["", f'<a id="{gs.lower()}"></a>', "", f"## {gs} {sc['title']}", "",
                 f"![{gs} 流程图](diagrams/retail-general-flow-{gs}.svg)", "",
                 "| 步 | 谁 | 做什么 | 节点 | 接口 | 服务方法 | 表 | 现状 |", "|---|---|---|---|---|---|---|---|"] + rows
        out[DIAG / f"retail-general-flow-{gs}.svg"] = flow_svg(gs, sc, nodes)
    out[TECH / "泛零售-场景调用链.md"] = "\n".join(md + body) + "\n"
    out[TECH / "泛零售-场景调用链.tsv"] = "\n".join(tsv) + "\n"

    # 对账
    step_feats = defaultdict(set)
    gaps, loose = [], []
    for gs, sc in scenes.items():
        for st in sc["steps"]:
            for f in re.findall(r"GR-[A-Z]\d+", st["功能"]):
                step_feats[f].add(gs)
            kind, ns = step_kind(st, nodes)
            if kind == "bad" and not ns:
                gaps.append(f"| {gs} | {st['步']} | {st['做什么']} |")
            for n in ns:
                if nodes[n]["现状"] != "已实现":
                    loose.append(f"| {gs} | {st['步']} | {n} {nodes[n]['动作']} | {nodes[n]['现状']} |")
    unused_f = [f for f, r in feats.items() if r["通用性"] != "不属于" and f not in step_feats and not re.search(r"GS-\d+", r["用到的场景"])]
    in_trans = {n for _, r in trans for n in re.findall(r"GN-[A-Z]\d+", r["节点"])}
    no_node_trans = [(t, r) for t, r in trans if not re.findall(r"GN-[A-Z]\d+", r["节点"])]
    attr_only = [n for n, r in nodes.items() if n not in in_trans and "只读" not in r["前置"] + r["结果"] + r["动作"]]
    unused_n = [n for n in nodes if n not in used]
    r = ["# 泛零售对账", "",
         f"> 状态：脚本生成 · 来源文档最后改于 {head}",
         "> 依据：[泛零售功能重整方案](泛零售-重整方案.md) §4。本文由 `python3 scripts/gen-general-retail-flows.py` 生成，不要手改；"
         "同一套检查可以单独跑：`python3 scripts/check-general-retail.py`。", "",
         "## 1 数字", "",
         "| | 商品域 | 订单域 | 合计 |", "|---|---:|---:|---:|"]
    for label, src, key in (("功能", feats, None), ("节点", nodes, None)):
        c = Counter(v["域"] for v in src.values())
        r.append(f"| {label} | {c['商品域']} | {c['订单域']} | {len(src)} |")
    c = Counter("商品域" if o[3] == "P" else "订单域" for o in objs)
    r += [f"| 对象 | {c['商品域']} | {c['订单域']} | {len(objs)} |",
          f"| 状态迁移 | | | {len(trans)} |", "",
          f"场景 {len(scenes)} 个，主路径共 {sum(len(s['steps']) for s in scenes.values())} 步。", "",
          "## 2 五项检查", "",
          "| # | 检查 | 结果 |", "|---|---|---|",
          f"| ① | 每个功能至少被一个场景用到 | {len(feats) - len(unused_f)} / {len(feats)}（不计「不属于」的 {sum(1 for v in feats.values() if v['通用性'] == '不属于')} 项），没用到的 {len(unused_f)} 项见 §3 |",
          f"| ② | 每个场景的每一步都落在一个节点上，或明确是别的域做的 | 该有而没有节点的 {len(gaps)} 步，见 §4 |",
          f"| ③ | 每个节点属于一次状态迁移或一次读取 | {len(nodes) - len(attr_only)} / {len(nodes)}；其余 {len(attr_only)} 个是只改属性、不改状态的节点，见 §6 |",
          f"| ④ | 每条状态迁移都有节点 | {len(trans) - len(no_node_trans)} / {len(trans)}" + (f"，没有节点的 {len(no_node_trans)} 条见 §7" if no_node_trans else "") + " |",
          f"| ⑤ | 场景走到的节点都已实现 | 场景走到 {len(used)} 个节点，其中现状不是「已实现」的步有 {len(loose)} 处，见 §5 |", "",
          f"另：{len(unused_n)} 个节点没有出现在任何场景的主路径里（变体里提到的不算），见 §8。", "",
          "## 3 没有场景用到的功能", "", "| 编号 | 功能 | 通用性 |", "|---|---|---|"]
    r += [f"| {f} | {feats[f]['功能']} | {feats[f]['通用性']} |" for f in unused_f] or ["| — | 没有 | |"]
    r += ["", "## 4 该有而没有的节点", "", "场景步骤表里「节点」写「缺」的步。", "", "| 场景 | 步 | 缺什么 |", "|---|---|---|"] + (gaps or ["| — | — | 没有 |"])
    r += ["", "## 5 场景走到、但现状不是已实现的节点", "", "| 场景 | 步 | 节点 | 现状 |", "|---|---|---|---|"] + (loose or ["| — | — | 没有 | |"])
    r += ["", "## 6 只改属性、不改状态的节点", "", "这些节点不在任何状态迁移上，也不是只读；逐条看过的话应当都是改资料、改设置一类。", "",
          "| 节点 | 动作 | 对象 |", "|---|---|---|"] + [f"| {n} | {nodes[n]['动作']} | {nodes[n]['对象']} |" for n in attr_only]
    if no_node_trans:
        r += ["", "## 7 没有节点的状态迁移", "", "| 对象 | 从 | 到 |", "|---|---|---|"] + [f"| {t} | {row['从']} | {row['到']} |" for t, row in no_node_trans]
    r += ["", "## 8 没有出现在任何场景主路径里的节点", "",
          "不等于没用：有的只在变体里出现，有的是维护类动作（改类目、改计价配置），有的属于没列成场景的功能。", "",
          "| 节点 | 动作 | 现状 |", "|---|---|---|"] + [f"| {n} | {nodes[n]['动作']} | {nodes[n]['现状']} |" for n in unused_n]
    out[TECH / "泛零售-对账.md"] = "\n".join(r) + "\n"
    return out


def main():
    out = build(*load())
    if "--check" in sys.argv:
        stale = [p.name for p, t in out.items() if not p.exists() or p.read_text(encoding="utf-8") != t]
        extra = [p.name for p in DIAG.glob("retail-general-flow-GS-*.svg") if p not in out]
        if stale or extra:
            sys.exit(f"✗ 过期 {len(stale)} 个、多余 {len(extra)} 个：" + "、".join((stale + extra)[:6]) + "（跑 python3 scripts/gen-general-retail-flows.py）")
        print("✓ 场景调用链、流程图、对账文档是最新的")
        return
    for p, t in out.items():
        p.write_text(t, encoding="utf-8")
    print(f"✓ 写出 {len(out)} 个文件：调用链 2、对账 1、流程图 {len(out) - 3}")


if __name__ == "__main__":
    main()
