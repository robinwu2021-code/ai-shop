#!/usr/bin/env python3
"""泛零售：由领域对象文档里的「对象关系」表画对象关系图（SVG）。

输入  docs/technical/泛零售-领域对象-<域>.md
        · 每个对象一个三级标题  ### GO-Xnn 名称，下面第一项是 **是什么**
        · 第一部分末尾一张表   | 从 | 关系 | 到 | 说明 |
          关系取值：包含、引用、派生自、经端口读；别的域写成「订单域：xxx」
输出  docs/technical/diagrams/retail-general-<product|order>-objects.svg

画法  一个聚合一张卡片（聚合根在表头，成员逐行）；卡片之间一种关系只画一条线。
      别的域不画成卡片也不连线，只在卡片底部用紫字注明「被谁读」「读谁」，细节看文档里的表。
      列的次序按依赖深度：读别人的在左，被读的在右。

用法  python3 scripts/gen-general-retail-diagrams.py          # 重新生成
      python3 scripts/gen-general-retail-diagrams.py --check  # 只校验是否最新
"""
import html
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOMAINS = [
    ("商品域", "product", ROOT / "docs/technical/泛零售-领域对象-商品域.md"),
    ("订单域", "order", ROOT / "docs/technical/泛零售-领域对象-订单域.md"),
]
OUT_DIR = ROOT / "docs/technical/diagrams"
FONT = "-apple-system,'PingFang SC','Microsoft YaHei','Noto Sans CJK SC',sans-serif"
KINDS = ("引用", "派生自", "经端口读")
STYLE = {
    "引用": ("#475569", "", "ah"),
    "派生自": ("#B45309", "6 4", "ahd"),
    "经端口读": ("#7C5CD6", "", "ahp"),
}
HEAD_H, ROW_H, GAP_X, GAP_Y, PAD = 30, 22, 120, 26, 24


def width(s, size):
    """按字估宽：汉字算一个字宽，其余算 0.58 个。"""
    return sum(size if ord(c) > 0x2E7F else size * 0.58 for c in s)


def parse(path):
    text = path.read_text(encoding="utf-8")
    objs = {}  # 名称 -> (编号, 种类, 「是什么」原文)
    for m in re.finditer(r"^### (GO-[A-Z]\d+) (.+?)\s*\n+\*\*是什么\*\*[：:]?\s*(.+)$", text, re.M):
        what = m.group(3)
        kind = "聚合根" if "聚合根" in what else "值对象" if "值对象" in what else "实体"
        objs[m.group(2).strip()] = (m.group(1), kind, what)
    head = "| 从 | 关系 | 到 | 说明 |"
    if head not in text:
        sys.exit(f"{path.name}：没找到「对象关系」表（表头 {head}）")
    rels = []
    for line in text[text.index(head):].split("\n")[2:]:
        if not line.startswith("|"):
            break
        cells = [c.strip() for c in line.strip().strip("|").split(" | ")]
        if len(cells) >= 3:
            rels.append((cells[0], cells[1], cells[2]))
    return objs, rels


def build(objs, rels):
    """把对象归到聚合卡片，把关系收成卡片之间的线。"""
    parent = {}
    for a, kind, b in rels:
        if kind == "包含" and a != b and a in objs and b in objs:
            parent[b] = a
    for name, (_, kind, what) in objs.items():
        if name in parent or kind == "聚合根":
            continue
        m = re.search(r"属于(.+?)聚合", what)
        if m and m.group(1) in objs and m.group(1) != name:
            parent[name] = m.group(1)

    def root(n):
        seen = set()
        while n in parent and n not in seen:
            seen.add(n)
            n = parent[n]
        return n

    cards = {}  # 卡片键 -> {"title", "rows", "ext"}
    for name in objs:
        r = root(name)
        cards.setdefault(r, {"title": f"{objs[r][0]} {r}", "rows": [], "readers": [], "reads": []})
        if name != r:
            cards[r]["rows"].append(f"{objs[name][0]} {name} · {objs[name][1]}")

    edges = set()
    unknown = set()
    for a, kind, b in rels:
        if kind not in KINDS:
            if kind != "包含":
                unknown.add(kind)
            continue
        for n in (a, b):
            if n not in objs and "：" not in n:
                unknown.add(n)
        if a in objs and b in objs:
            if root(a) != root(b):
                edges.add((root(a), root(b), kind))
        elif b in objs:  # 别的域读这里
            dom = a.partition("：")[0]
            if dom not in cards[root(b)]["readers"]:
                cards[root(b)]["readers"].append(dom)
        elif a in objs:  # 这里读别的域
            dom = b.partition("：")[0]
            if dom not in cards[root(a)]["reads"]:
                cards[root(a)]["reads"].append(dom)
    for c in cards.values():
        c["foot"] = [t for t in ("被读：" + "、".join(c["readers"]) if c["readers"] else "",
                                 "读：" + "、".join(c["reads"]) if c["reads"] else "") if t]
    return cards, sorted(edges), sorted(unknown)


def layout(cards, edges):
    """分列、排序、定坐标。跨多列的线在中间每列占一个空位（占位点），不从别的卡片底下穿过。"""
    out = defaultdict(set)
    for a, b, _ in edges:
        out[a].add(b)
    depth, visiting = {}, set()

    def dep(n):  # 到最远的「谁也不读」的卡片有几步；成环的边不算
        if n in depth:
            return depth[n]
        visiting.add(n)
        d = 0
        for t in sorted(out[n]):
            if t not in visiting:
                d = max(d, dep(t) + 1)
        visiting.discard(n)
        depth[n] = d
        return d

    top = max((dep(n) for n in cards), default=0)
    for k, c in cards.items():
        w = max([width(c["title"], 13)] + [width(r, 12) for r in c["rows"]] + [width(r, 11) for r in c["foot"]]) + 28
        n = len(c["rows"]) + len(c["foot"])
        c.update(col=top - depth[k], w=max(150, w), h=HEAD_H + ROW_H * n + (6 if n else 0), gap=GAP_Y)

    # 每条线拆成一串节点：起点卡片、中间各列的占位点、终点卡片（都按从左到右）
    nodes = dict(cards)
    routes = []
    for a, b, kind in edges:
        rev = cards[b]["col"] < cards[a]["col"]
        lo, hi = (b, a) if rev else (a, b)
        chain = [lo]
        for c in range(cards[lo]["col"] + 1, cards[hi]["col"]):
            key = f"·{a}→{b}·{kind}·{c}"
            nodes[key] = {"col": c, "w": 0, "h": 8, "gap": 12, "dummy": True, "title": key}
            chain.append(key)
        chain.append(hi)
        routes.append({"a": a, "b": b, "kind": kind, "rev": rev, "chain": chain})

    nb = defaultdict(set)
    for r in routes:
        for u, v in zip(r["chain"], r["chain"][1:]):
            nb[u].add(v)
            nb[v].add(u)
    cols = defaultdict(list)
    for k, n in nodes.items():
        cols[n["col"]].append(k)
    for ks in cols.values():
        ks.sort(key=lambda k: nodes[k]["title"])

    def place():
        for ks in cols.values():
            y = 0
            for k in ks:
                nodes[k]["y"] = y
                y += nodes[k]["h"] + nodes[k]["gap"]

    def mid(k):
        return nodes[k]["y"] + nodes[k]["h"] / 2

    place()
    for sweep in range(8):  # 按相邻列里对端的平均高度排，线少交叉些
        for c in (sorted(cols) if sweep % 2 == 0 else sorted(cols, reverse=True)):
            key = {}
            for k in cols[c]:
                ys = [mid(n) for n in nb[k] if nodes[n]["col"] != c]
                key[k] = sum(ys) / len(ys) if ys else mid(k)
            cols[c].sort(key=lambda k: (key[k], nodes[k]["title"]))
            place()

    x, tall = PAD, 0
    for c in sorted(cols):
        w = max(nodes[k]["w"] for k in cols[c])
        for k in cols[c]:
            nodes[k]["x"], nodes[k]["w"] = x, w
        tall = max(tall, sum(nodes[k]["h"] + nodes[k]["gap"] for k in cols[c]) - nodes[cols[c][-1]]["gap"])
        x += w + GAP_X
    for c in cols:  # 每列竖向居中
        h = sum(nodes[k]["h"] + nodes[k]["gap"] for k in cols[c]) - nodes[cols[c][-1]]["gap"]
        for k in cols[c]:
            nodes[k]["y"] += (tall - h) / 2
    return nodes, routes, x - GAP_X + PAD, tall


def render(domain, cards, nodes, routes, w, tall):
    top = 96
    h = tall + top + PAD
    e = html.escape
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:.0f} {h:.0f}" width="{w:.0f}" height="{h:.0f}" '
         f'font-family="{FONT}" role="img" aria-labelledby="t d">',
         f'<title id="t">泛零售{domain}对象关系图</title>',
         f'<desc id="d">{domain}的聚合各画成一张卡片，聚合根在表头，成员逐行。'
         f'线从读的一方指向被读的一方：实线是引用，虚线是派生。别的域不画线，卡片底部的紫字写明被哪些域读、读哪些域。'
         f'共 {len(cards)} 张卡片、{len(routes)} 条线。</desc>',
         '<defs>' + "".join(
             f'<marker id="{mk}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
             f'<path d="M0 0L10 5L0 10z" fill="{color}"/></marker>' for color, _, mk in (STYLE[k] for k in KINDS[:2])) + '</defs>',
         f'<rect width="{w:.0f}" height="{h:.0f}" fill="#fff"/>',
         f'<text x="{PAD}" y="32" font-size="17" font-weight="600" fill="#1F2933">泛零售 · {domain}对象关系</text>',
         f'<text x="{PAD}" y="54" font-size="12" fill="#52606D">一个聚合一张卡片；线从读的一方指向被读的一方，两张卡片之间一种关系只画一条；细节见文档里的「对象关系」表</text>']
    lx = PAD
    for kind in KINDS[:2]:
        color, dash, mk = STYLE[kind]
        d = f' stroke-dasharray="{dash}"' if dash else ""
        o.append(f'<path d="M{lx} 74H{lx + 34}" stroke="{color}" stroke-width="1.6"{d} marker-end="url(#{mk})"/>'
                 f'<text x="{lx + 42}" y="78" font-size="12" fill="#1F2933">{kind}</text>')
        lx += 42 + width(kind, 12) + 28
    o.append(f'<text x="{lx}" y="78" font-size="12" fill="#6D4FC4">被读：别的域经端口读这个聚合　读：这个聚合读别的域</text>')

    def mid(k):
        return nodes[k]["y"] + nodes[k]["h"] / 2

    # 卡片左右两侧的接线点，按下一站的高低排开
    right, left = defaultdict(list), defaultdict(list)
    for i, r in enumerate(routes):
        c = r["chain"]
        if nodes[c[0]]["col"] == nodes[c[-1]]["col"]:
            right[c[0]].append((mid(c[-1]), i, "s"))
            right[c[-1]].append((mid(c[0]), i, "e"))
        else:
            right[c[0]].append((mid(c[1]), i, "s"))
            left[c[-1]].append((mid(c[-2]), i, "e"))
    port = {}
    for side in (right, left):
        for k, lst in side.items():
            lst.sort()
            for n, (_, i, end) in enumerate(lst):
                port[(i, end)] = nodes[k]["y"] + nodes[k]["h"] * (n + 1) / (len(lst) + 1) + top

    for i, r in enumerate(routes):
        color, dash, mk = STYLE[r["kind"]]
        c = r["chain"]
        first, last = nodes[c[0]], nodes[c[-1]]
        if first["col"] == last["col"]:  # 同一列：从右侧绕出去再回来
            x1, bx = first["x"] + first["w"], first["x"] + first["w"] + 50
            p = f'M{x1:.1f} {port[(i, "s")]:.1f}C{bx:.1f} {port[(i, "s")]:.1f} {bx:.1f} {port[(i, "e")]:.1f} {x1:.1f} {port[(i, "e")]:.1f}'
        else:
            pts = [(first["x"] + first["w"], port[(i, "s")])]
            for k in c[1:-1]:
                pts += [(nodes[k]["x"], mid(k) + top), (nodes[k]["x"] + nodes[k]["w"], mid(k) + top)]
            pts.append((last["x"], port[(i, "e")]))
            p = f"M{pts[0][0]:.1f} {pts[0][1]:.1f}"
            for n in range(1, len(pts)):
                (x1, y1), (x2, y2) = pts[n - 1], pts[n]
                if n % 2 == 1:  # 列与列之间：曲线
                    bend = (x2 - x1) * 0.5
                    p += f"C{x1 + bend:.1f} {y1:.1f} {x2 - bend:.1f} {y2:.1f} {x2:.1f} {y2:.1f}"
                else:  # 穿过一列：直线
                    p += f"L{x2:.1f} {y2:.1f}"
        end = "marker-start" if r["rev"] else "marker-end"
        d = f' stroke-dasharray="{dash}"' if dash else ""
        o.append(f'<path d="{p}" fill="none" stroke="{color}" stroke-width="1.3" opacity="0.85"{d} {end}="url(#{mk})"/>')

    for k in sorted(cards, key=lambda k: (cards[k]["x"], cards[k]["y"])):
        c = cards[k]
        x, y = c["x"], c["y"] + top
        o.append(f'<rect x="{x:.1f}" y="{y:.1f}" width="{c["w"]:.1f}" height="{c["h"]:.1f}" rx="6" fill="#fff" stroke="#94A3B8"/>')
        if c["rows"] or c["foot"]:
            o.append(f'<path d="M{x:.1f} {y + HEAD_H:.1f}H{x + c["w"]:.1f}V{y + 6:.1f}a6 6 0 0 0 -6 -6H{x + 6:.1f}a6 6 0 0 0 -6 6z" fill="#F1F5F9" stroke="#94A3B8"/>')
        o.append(f'<text x="{x + 12:.1f}" y="{y + 20:.1f}" font-size="13" font-weight="600" fill="#1F2933">{e(c["title"])}</text>')
        for i, r in enumerate(c["rows"]):
            o.append(f'<text x="{x + 12:.1f}" y="{y + HEAD_H + 17 + i * ROW_H:.1f}" font-size="12" fill="#3E4C59">{e(r)}</text>')
        for i, r in enumerate(c["foot"], len(c["rows"])):
            o.append(f'<text x="{x + 12:.1f}" y="{y + HEAD_H + 17 + i * ROW_H:.1f}" font-size="11" fill="#6D4FC4">{e(r)}</text>')
    o.append("</svg>")
    return "\n".join(o) + "\n"


def main():
    check = "--check" in sys.argv
    stale = []
    for domain, slug, path in DOMAINS:
        if not path.exists():
            continue
        objs, rels = parse(path)
        cards, edges, unknown = build(objs, rels)
        if unknown:
            print(f"! {path.name}：关系表里有认不得的名称或关系：{'、'.join(unknown)}", file=sys.stderr)
        nodes, routes, w, tall = layout(cards, edges)
        svg = render(domain, cards, nodes, routes, w, tall)
        out = OUT_DIR / f"retail-general-{slug}-objects.svg"
        if check:
            if not out.exists() or out.read_text(encoding="utf-8") != svg:
                stale.append(out.name)
        else:
            out.write_text(svg, encoding="utf-8")
            print(f"✓ {out.relative_to(ROOT)}：{len(objs)} 个对象、{len(cards)} 张卡片、{len(edges)} 条线")
    if check:
        if stale:
            sys.exit("✗ 过期：" + "、".join(stale) + "（跑 python3 scripts/gen-general-retail-diagrams.py）")
        print("✓ 对象关系图是最新的")


if __name__ == "__main__":
    main()
