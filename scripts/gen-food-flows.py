#!/usr/bin/env python3
"""餐饮：由场景步骤表生成场景调用链文档与两张主线泳道图，并到代码里核对名字。

读  docs/technical/餐饮-场景调用链.tsv     手工维护的真源：每个场景每一步的接口、方法、表、事件、断点
写  docs/technical/餐饮-场景调用链.md      只改 GEN 标记之间的部分，前面的结论手写
    docs/technical/diagrams/dine-flow-prepay.svg、dine-flow-postpay.svg

核对的是「名字在不在代码里」，不证明调用顺序对，也不等于运行过。
代码里找不到、而 TSV 的 base 写 dev 的，算「在开发分支」；写 v2 的算「名字对不上」，要改 TSV。

用法  python3 scripts/gen-food-flows.py                 # 重新生成
      python3 scripts/gen-food-flows.py --check         # 只校验是否最新、名字对不对得上
      python3 scripts/gen-food-flows.py --root <目录>   # 用另一份代码核对，只报告不写
"""
import csv
import html
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TECH = ROOT / "docs/technical"
TSV, MD = TECH / "餐饮-场景调用链.tsv", TECH / "餐饮-场景调用链.md"
SVGS = {"PF-01": TECH / "diagrams/dine-flow-prepay.svg", "SF-01": TECH / "diagrams/dine-flow-postpay.svg"}
START, END = "<!-- GEN:START 由 scripts/gen-food-flows.py 生成，不要手改 -->", "<!-- GEN:END -->"
COLS = "scene step actor do endpoint chain reads writes event state fail source client note base".split()
GROUPS = [("PF", "先付后吃"), ("SF", "先吃后付"), ("CF", "两种流程共用")]
TITLES = {
    "PF-01": "顾客扫桌码自己点、线上付、上菜", "PF-02": "店员代客桌边先付", "PF-03": "外带自取先付",
    "PF-04": "先付再加菜、同桌多人点", "PF-05": "没付款：撤单与超时关单", "PF-06": "付款中断与续付",
    "PF-07": "付款后顾客申请退菜", "PF-08": "付款后店员退菜、缺货退菜", "PF-09": "先付桌的释放与占用历史",
    "PF-10": "先付顾客叫服务员、催菜",
    "SF-01": "店员开台点菜到收款清台", "SF-02": "顾客扫码入桌自己点", "SF-03": "加菜、叫起、催菜",
    "SF-04": "付款前退菜、缺货、换菜", "SF-05": "换台、并台、拆单、移批次", "SF-06": "结账用会员、活动、券",
    "SF-07": "结账锁定与各种收款方式", "SF-08": "几个人分开付", "SF-09": "付清后退菜退款",
    "SF-10": "顾客请求结账、自己付整桌", "SF-11": "没点菜就走：取消开台与放台",
    "CF-01": "开店准备：开通、设定、桌台、桌码、菜单", "CF-02": "打印", "CF-03": "实时推送与提醒",
    "CF-04": "异常补做", "CF-05": "营业日与日结",
}
SKIP = re.compile(r"/(test|food-embedded-test|target)/|/src/[a-z-]*test[a-z-]*/")


def rows():
    with TSV.open(encoding="utf-8", newline="") as f:
        r = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        head = next(r)
        assert head == COLS, f"表头不对：{head}"
        out = []
        for n, line in enumerate(r, 2):
            assert len(line) == len(COLS), f"TSV 第 {n} 行有 {len(line)} 列，应为 {len(COLS)}"
            out.append(dict(zip(COLS, (c.strip() for c in line)), line=n))
    return out


class Code:
    """名字索引：类 → 源码、映射路径、出现过的表名。只读 main 源码。"""

    def __init__(self, root):
        self.cls, text = {}, []
        for top in ("backend", "backend-plugins/shop-industry-food"):
            for p in (root / top).rglob("*.java"):
                if SKIP.search(p.as_posix()):
                    continue
                s = p.read_text(encoding="utf-8", errors="ignore")
                text.append(s)
                for c in set(re.findall(r"\b(?:class|interface|record|enum)\s+(\w+)", s)):
                    self.cls.setdefault(c, []).append(s)
        self.all = "\n".join(text)
        self.words = set(re.findall(r"\b[a-z][a-z0-9]*(?:_[a-z0-9]+)+\b", self.all))
        self.paths = set()
        for s in text:
            base = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"\s*\)[\s\S]{0,400}?\bclass\b', s)
            pre = base.group(1) if base else ""
            for verb, args in re.findall(r"@(Get|Post|Put|Delete|Patch)Mapping(?:\(([^)]*)\))?", s):
                for path in re.findall(r'"([^"]*)"', args or "") or [""]:
                    full = path if path.startswith(("/mp", "/biz", "/ops", "/internal")) else pre + path
                    self.paths.add(verb.upper() + " " + re.sub(r"\{[^}]*\}", "{}", full))

        # 端上用的固定路径由网关按别名表改写成控制器里的路径，两种写法都算有
        alias = root / "backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv"
        for line in alias.read_text(encoding="utf-8").splitlines():
            c = line.split("\t")
            if len(c) >= 3 and not line.startswith("#"):
                target = f"{c[3] if len(c) > 3 and c[3] else c[0]} " + re.sub(r"\{[^}]*\}", "{}", c[2])
                if target in self.paths:
                    self.paths.add(f"{c[0]} {c[1]}")

    def missing(self, r):
        bad = []
        for ep in re.findall(r"\b(GET|POST|PUT|DELETE|PATCH) (/[^\s；、,`]+)", r["endpoint"]):
            if f"{ep[0]} " + re.sub(r"\{[^}]*\}", "{}", ep[1]) not in self.paths:
                bad.append(" ".join(ep))
        for part in filter(None, (x.strip() for x in r["chain"].split("→"))):
            m = re.fullmatch(r"(\w+)#(\w+)", part)
            if not m:
                bad.append(f"写法不对：{part}")
            elif m.group(1) not in self.cls:
                bad.append(m.group(1))
            elif not any(re.search(rf"\b{m.group(2)}\s*\(", s) for s in self.cls[m.group(1)]):
                bad.append(part)
        for t in filter(None, re.split(r"[,，、\s]+", r["reads"] + "," + r["writes"])):
            if t not in self.words:
                bad.append(t)
        return bad


def state_of(r, bad):
    if r["endpoint"] == "无" or "断点" in r["note"]:
        return "断点"
    if bad:
        return "在开发分支" if r["base"] == "dev" else "名字对不上"
    return "有"


def esc(s):
    return s.replace("|", "\\|")


def code(s, sep=r"[,，、]\s*"):
    return "<br>".join(f"`{x}`" for x in re.split(sep, s) if x)


def body(rs):
    o = [START, "", "## 总表", "",
         "| 场景 | 标题 | 步数 | 在开发分支 | 断点 |", "|---|---|---:|---:|---:|"]
    by = {}
    for r in rs:
        by.setdefault(r["scene"], []).append(r)
    for g, name in GROUPS:
        ids = [s for s in TITLES if s.startswith(g) and s in by]
        o.append(f"| **{name}** | {len(ids)} 个场景 | {sum(len(by[s]) for s in ids)} | "
                 f"{sum(r['st'] == '在开发分支' for s in ids for r in by[s])} | {sum(r['st'] == '断点' for s in ids for r in by[s])} |")
        for s in ids:
            n = [sum(r["st"] == k for r in by[s]) for k in ("在开发分支", "断点")]
            o.append(f"| [{s}](#{s.lower()}) | {TITLES[s]} | {len(by[s])} | {n[0] or ''} | {n[1] or ''} |")
    for g, name in GROUPS:
        o += ["", f"## {name}"]
        for s in (x for x in TITLES if x.startswith(g) and x in by):
            o += ["", f'<a id="{s.lower()}"></a>', "", f"### {s} {TITLES[s]}", ""]
            if s in SVGS:
                o += [f"![{s} 泳道图](diagrams/{SVGS[s].name})", ""]
            o += ["| 步 | 谁 | 做什么 | 接口或触发 | 调用链 | 读 | 写 | 状态与事件 | 出错时 | 端 | 现状 |",
                  "|---|---|---|---|---|---|---|---|---|---|---|"]
            for r in by[s]:
                chain = " → ".join(f"`{x.strip()}`" for x in r["chain"].split("→") if x.strip())
                ep = re.sub(r"((?:GET|POST|PUT|DELETE|PATCH) /[^\s；、,]+)", r"`\1`", r["endpoint"])
                se = "<br>".join(x for x in (esc(r["state"]), f"发 `{r['event']}`" if r["event"] else "") if x)
                now = r["st"] + (f"：{esc(r['note'])}" if r["note"] else "")
                do = esc(r["do"]) + (f"<br><sub>{r['source']}</sub>" if r["source"] else "")
                o.append("| " + " | ".join((r["step"], r["actor"], do, ep, chain, code(r["reads"]), code(r["writes"]),
                                             se, esc(r["fail"]), r["client"], now)) + " |")
    return "\n".join(o + ["", END])


def width(s, size):
    return sum(size if ord(c) > 0x2E7F else size * 0.58 for c in s)


def wrap(s, size, limit):
    lines, cur = [], ""
    for ch in s:
        if cur and width(cur + ch, size) > limit:
            lines.append(cur)
            cur = ch
        else:
            cur += ch
    return lines + [cur] if cur else lines


def svg(scene, rs):
    """竖向泳道：一列一种人，从上往下是先后。"""
    color = {"有": ("#ECFDF5", "#047857"), "在开发分支": ("#EFF6FF", "#1D4ED8"), "断点": ("#FEF2F2", "#B91C1C"), "名字对不上": ("#FFFBEB", "#B45309")}
    font = "-apple-system,'PingFang SC','Microsoft YaHei','Noto Sans CJK SC',sans-serif"
    order = ["顾客", "服务员", "收银员", "店长", "后厨", "系统", "平台"]
    first = lambda a: next((x for x in order if a.startswith(x)), "系统")
    lanes = [x for x in order if any(first(r["actor"]) == x for r in rs)]
    col, box, left, top = 250, 226, 16, 116
    w, y, e, pos = left * 2 + col * len(lanes), top + 8, html.escape, []
    for r in rs:
        text = wrap(r["do"], 12.5, box - 20)
        sub = [ln for ln in wrap(r["endpoint"] if r["endpoint"] not in ("同上", "") else "", 10.5, box - 20)]
        h = 30 + 17 * len(text) + 14 * len(sub) + 6
        pos.append((left + col * lanes.index(first(r["actor"])) + (col - box) / 2, y, h, r, text, sub))
        y += h + 22
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {y + 8}" width="{w}" height="{y + 8}" font-family="{font}" role="img" aria-labelledby="t d">',
         f'<title id="t">{scene} {TITLES[scene]}</title><desc id="d">从上到下共 {len(rs)} 步，按谁来做分成 {len(lanes)} 列：{"、".join(lanes)}。方框颜色表示代码现状。</desc>',
         '<defs><marker id="a" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#475569"/></marker></defs>',
         f'<rect width="{w}" height="{y + 8}" fill="#fff"/>',
         f'<text x="{left}" y="30" font-size="17" font-weight="600" fill="#1F2933">{scene} {TITLES[scene]}</text>']
    lx = left
    for k in [k for k in color if any(r["st"] == k for r in rs)]:
        label = {"有": "代码已在本仓库"}.get(k, k)
        o.append(f'<rect x="{lx}" y="46" width="14" height="14" rx="3" fill="{color[k][0]}" stroke="{color[k][1]}"/><text x="{lx + 20}" y="58" font-size="12" fill="#1F2933">{label}</text>')
        lx += 20 + width(label, 12) + 24
    for n, lane in enumerate(lanes):
        x = left + col * n
        o.append(f'<rect x="{x}" y="76" width="{col}" height="{y - 76}" fill="{"#F8FAFC" if n % 2 == 0 else "#fff"}" stroke="#E2E8F0"/>'
                 f'<text x="{x + col / 2}" y="99" font-size="13.5" font-weight="600" fill="#334155" text-anchor="middle">{lane}</text>')
    for (x1, y1, h1, *_), (x2, y2, *_) in zip(pos, pos[1:]):
        a, b, m = x1 + box / 2, x2 + box / 2, (y1 + h1 + y2) / 2
        o.append(f'<path d="M{a} {y1 + h1}V{m}H{b}V{y2 - 1}" fill="none" stroke="#475569" stroke-width="1.3" marker-end="url(#a)"/>')
    for x, yy, h, r, text, sub in pos:
        fill, line = color[r["st"]]
        o.append(f'<rect x="{x}" y="{yy}" width="{box}" height="{h}" rx="6" fill="{fill}" stroke="{line}" stroke-width="1.2"/>'
                 f'<text x="{x + 10}" y="{yy + 18}" font-size="11.5" font-weight="600" fill="{line}">第 {e(r["step"])} 步</text>')
        o += [f'<text x="{x + 10}" y="{yy + 37 + k * 17}" font-size="12.5" fill="#1F2933">{e(t)}</text>' for k, t in enumerate(text)]
        o += [f'<text x="{x + 10}" y="{yy + 37 + len(text) * 17 + k * 14}" font-size="10.5" fill="#52606D">{e(t)}</text>' for k, t in enumerate(sub)]
    return "\n".join(o + ["</svg>"]) + "\n"


def main():
    root = Path(sys.argv[sys.argv.index("--root") + 1]) if "--root" in sys.argv else ROOT
    src, rs, wrong = Code(root), rows(), []
    for r in rs:
        bad = src.missing(r)
        r["st"] = state_of(r, bad)
        if bad and (r["base"] != "dev" or root != ROOT):
            wrong.append(f"  第 {r['line']} 行 {r['scene']} 步 {r['step']}：{'；'.join(bad)}")
        if r["scene"] not in TITLES:
            wrong.append(f"  第 {r['line']} 行：没有登记的场景 {r['scene']}")
    if wrong:
        print(f"✗ {len(wrong)} 行的名字在代码里找不到：\n" + "\n".join(wrong))
    if root != ROOT:
        print(f"核对了 {len(rs)} 行，{len(wrong)} 行有问题")
        return 1 if wrong else 0
    old = MD.read_text(encoding="utf-8")
    want = {MD: old[:old.index(START)] + body(rs) + old[old.index(END) + len(END):]}
    want |= {p: svg(s, [r for r in rs if r["scene"] == s]) for s, p in SVGS.items()}
    stale = [p for p, t in want.items() if not p.exists() or p.read_text(encoding="utf-8") != t]
    if "--check" in sys.argv:
        if stale:
            print("✗ 要重新生成：" + "、".join(p.name for p in stale))
        elif not wrong:
            print(f"✓ 餐饮场景调用链是最新的（{len(rs)} 步）")
        return 1 if stale or wrong else 0
    for p in stale:
        p.write_text(want[p], encoding="utf-8")
    print(f"✓ {len({r['scene'] for r in rs})} 个场景、{len(rs)} 步；改了 {len(stale)} 个文件")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main())
