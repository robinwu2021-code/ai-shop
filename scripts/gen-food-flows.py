#!/usr/bin/env python3
"""餐饮流程：由四张手工维护的表生成总览、逐步调用链与两张完整流程图，并到代码里核对名字。

真源（制表符分隔，手工改）
    docs/technical/餐饮-流程/场景.tsv    有哪些场景：什么时候走、开始与结束状态、转去哪里、测试
    docs/technical/餐饮-流程/节点.tsv    流程分成哪些节点
    docs/technical/餐饮-流程/流程图.tsv  两张完整流程图的方框、出口与回头线
    docs/technical/餐饮-流程/步骤.tsv    每个场景每一步：节点、接口、方法、表、状态、缺口
生成
    docs/technical/餐饮-流程总览.md      只改 GEN 标记之间；前面的结论手写
    docs/technical/餐饮-场景调用链.md    同上
    docs/technical/diagrams/dine-flow-prepay.svg、dine-flow-postpay.svg

核对的是「名字在不在代码里、编号对不对得上」，不证明调用顺序对，也不等于运行过。

用法  python3 scripts/gen-food-flows.py                 # 重新生成
      python3 scripts/gen-food-flows.py --check         # 只校验
      python3 scripts/gen-food-flows.py --root <目录>   # 用另一份代码核对，只报告不写
"""
import csv
import html
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TECH = ROOT / "docs/technical"
SRC = TECH / "餐饮-流程"
OVERVIEW, CHAIN = TECH / "餐饮-流程总览.md", TECH / "餐饮-场景调用链.md"
SVGS = {"PRE": TECH / "diagrams/dine-flow-prepay.svg", "POST": TECH / "diagrams/dine-flow-postpay.svg"}
MAIN = {"PF-01", "SF-01"}  # 两张图画的就是这两条主线
CHARTS = {"PRE": "先付后吃：从进店到离场", "POST": "先吃后付：从开台到清台"}
START, END = "<!-- GEN:START 由 scripts/gen-food-flows.py 生成，不要手改 -->", "<!-- GEN:END -->"
HEAD = {
    "步骤": "scene step node actor do endpoint chain reads writes event state fail source client ui note gap".split(),
    "场景": "id title flow when start end branches tests switch".split(),
    "节点": "id stage name what".split(),
    "流程图": "chart row id join who do state node exits".split(),
}
FLOWS = ["先付后吃", "先吃后付", "共用"]
JOINS = {"然后": "", "或": "或", "可选": "可选", "随时": ""}  # 与左边方框的关系；随时 = 没有先后
GAPS = {"缺陷": "代码在，但行为不对", "没有": "功能没写", "端上": "后端有，Pocket 没接", "开关": "默认关，配置后才跑", "暂停": "H5 扫码点餐或收银 POS 暂停中"}
SKIP = re.compile(r"/(test|food-embedded-test|target)/|/src/[a-z-]*test[a-z-]*/")


def table(name):
    with (SRC / f"{name}.tsv").open(encoding="utf-8", newline="") as f:
        r = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        head = next(r)
        assert head == HEAD[name], f"{name}.tsv 表头不对：{head}"
        out = []
        for n, line in enumerate(r, 2):
            assert len(line) == len(head), f"{name}.tsv 第 {n} 行有 {len(line)} 列，应为 {len(head)}"
            out.append(dict(zip(head, (c.strip() for c in line)), line=n))
    return out


class Code:
    """名字索引：类 → 源码、映射路径、出现过的表名。只读 main 源码。"""

    def __init__(self, root):
        self.cls, text = {}, []
        for top in ("backend", "backend-plugins/shop-industry-food", "backend-plugins/shop-commerce-integration"):
            for p in (root / top).rglob("*.java"):
                if SKIP.search(p.as_posix()):
                    continue
                s = p.read_text(encoding="utf-8", errors="ignore")
                text.append(s)
                for c in set(re.findall(r"\b(?:class|interface|record|enum)\s+(\w+)", s)):
                    self.cls.setdefault(c, []).append(s)
        self.all = "\n".join(text)
        self.words = set(re.findall(r"\b[a-z][a-z0-9]*(?:_[a-z0-9]+)+\b", self.all))
        self.paths, self.food, self.alias, self.entry = set(), {}, {}, {}
        for s in text:
            base = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"\s*\)[\s\S]{0,400}?\bclass\b', s)
            pre = base.group(1) if base else ""
            name = re.search(r"\bclass\s+(\w+)", s)
            for hit in re.finditer(r"@(Get|Post|Put|Delete|Patch)Mapping(?:\(([^)]*)\))?", s):
                verb, args = hit.groups()
                method = re.search(r"\bpublic\s[^;{=]*?\b(\w+)\s*\(", s[hit.end():])
                for path in re.findall(r'"([^"]*)"', args or "") or [""]:
                    full = path if path.startswith(("/mp", "/biz", "/ops", "/internal")) else pre + path
                    key = verb.upper() + " " + re.sub(r"\{[^}]*\}", "{}", full)
                    self.paths.add(key)
                    if name and method:
                        self.entry[key] = f"{name.group(1)}#{method.group(1)}"
                    if re.match(r"\w+ /(biz|mp|ops)/x/food/", key):
                        self.food[key] = name.group(1) if name else "?"

        # 端上用的固定路径由网关按别名表改写成控制器里的路径，两种写法都算有
        alias = root / "backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv"
        for line in alias.read_text(encoding="utf-8").splitlines():
            c = line.split("\t")
            if len(c) >= 3 and not line.startswith("#"):
                target = f"{c[3] if len(c) > 3 and c[3] else c[0]} " + re.sub(r"\{[^}]*\}", "{}", c[2])
                if target in self.paths:
                    self.paths.add(f"{c[0]} {c[1]}")
                    self.alias[f"{c[0]} {c[1]}"] = target

    def method(self, ep):
        """接口在哪个控制器方法里；端上的固定路径先换成控制器的路径。"""
        key = re.sub(r"\{[^}]*\}", "{}", ep.strip())
        return self.entry.get(self.alias.get(key, key))

    def missing(self, r):
        bad = []
        for ep in re.findall(r"\b(GET|POST|PUT|DELETE|PATCH) (/[^\s；、,`]+)", r["endpoint"]):
            if f"{ep[0]} " + re.sub(r"\{[^}]*\}", "{}", ep[1]) not in self.paths:
                bad.append(" ".join(ep))
        for part in parts(r["chain"]):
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


def parts(chain):
    """一格可以有几条链，用「；」隔开；「同 SF-01 第 4 步」「无」不是方法名。"""
    return [x for x in (p.strip() for p in re.split(r"[→；]", chain)) if x and x != "无" and not x.startswith("同 ")]


def refs(s):
    return re.findall(r"\b(?:PF|SF|CF)-\d\d\b", s)


def problems(src, T):
    """名字对不上代码、编号对不上表。"""
    scenes, nodes, bad = {s["id"] for s in T["场景"]}, {n["id"] for n in T["节点"]}, []
    for r in T["步骤"]:
        at = f"步骤 第 {r['line']} 行 {r['scene']} 步 {r['step']}"
        miss = src.missing(r)
        if miss:
            bad.append(f"{at}：代码里找不到 {'；'.join(miss)}")
        if r["scene"] not in scenes:
            bad.append(f"{at}：没有登记的场景")
        if r["node"] not in nodes:
            bad.append(f"{at}：没有登记的节点 {r['node']}")
        if r["gap"] and r["gap"].split("：")[0] not in GAPS:
            bad.append(f"{at}：缺口要以 {'、'.join(GAPS)} 加冒号开头")
        bad += [f"{at}：引用了不存在的 {x}" for x in refs(r["note"] + r["gap"] + r["fail"]) if x not in scenes]
    for s in T["场景"]:
        if s["flow"] not in FLOWS:
            bad.append(f"场景 {s['id']}：flow 写法不对")
        if not any(r["scene"] == s["id"] for r in T["步骤"]):
            bad.append(f"场景 {s['id']}：没有步骤")
        bad += [f"场景 {s['id']}：转去不存在的 {x}" for x in refs(s["branches"]) if x not in scenes]
    for n in sorted(nodes - {r["node"] for r in T["步骤"]}):
        bad.append(f"节点 {n}：没有任何步骤")
    ids = {(b["chart"], b["id"]) for b in T["流程图"]}
    for b in T["流程图"]:
        at = f"流程图 第 {b['line']} 行"
        if b["row"] == "回":
            bad += [f"{at}：回头线的 {x} 不在图里" for x in (b["id"], b["who"]) if not any(i == x and c == b["chart"] and k["row"] != "回" for k in T["流程图"] for c, i in [(k["chart"], k["id"])])]
        elif b["join"] not in JOINS:
            bad.append(f"{at}：join 要写 {'、'.join(JOINS)} 之一")
        elif b["node"] not in nodes:
            bad.append(f"{at}：没有登记的节点 {b['node']}")
        bad += [f"{at}：出口 {x} 不存在" for x in refs(b["exits"]) if x not in scenes]
    drawn = {x for b in T["流程图"] for x in refs(b["exits"])}
    bad += [f"场景 {s['id']}：两张流程图里都没有画到" for s in T["场景"] if s["id"] not in drawn | MAIN]
    return bad


def esc(s):
    return s.replace("|", "\\|")


def code(s, sep=r"[,，、]\s*"):
    return "<br>".join(f"`{x}`" for x in re.split(sep, s) if x)


def api(s):
    return re.sub(r"((?:GET|POST|PUT|DELETE|PATCH) /[^\s；、,]+)", r"`\1`", s).replace("；", "<br>")


def link(s, page=""):
    return re.sub(r"\b((?:PF|SF|CF)-\d\d)\b", lambda m: f"[{m[1]}]({page}#{m[1].lower()})", esc(s))


def real(r):
    """真有缺口；开关没开、暂停中的不算。"""
    return bool(r["gap"]) and not r["gap"].startswith(("开关", "暂停"))


def by_scene(T):
    d = {}
    for r in T["步骤"]:
        d.setdefault(r["scene"], []).append(r)
    return d


def overview(T, src):
    by, page = by_scene(T), CHAIN.name
    o = [START, "", "## 1 场景", "", "点编号看逐步的接口、方法和表。"]
    for f in FLOWS:
        o += ["", f"### {f}", "", "| 场景 | 名称 | 什么时候走 | 开始 → 结束 | 会转去 | 缺口 | 整链测试 |", "|---|---|---|---|---|---:|---|"]
        for s in (s for s in T["场景"] if s["flow"] == f):
            g = sum(map(real, by.get(s["id"], [])))
            o.append(f"| [{s['id']}]({page}#{s['id'].lower()}) | {esc(s['title'])} | {esc(s['when'])} | {esc(s['start'])} → {esc(s['end'])} | {link(s['branches'], page)} | {g or ''} | {'有' if s['tests'] and not s['tests'].startswith('没有') else '**没有**'} |")
    o += ["", "## 2 节点", "", "| 节点 | 阶段 | 名称 | 做什么 |", "|---|---|---|---|"]
    o += [f"| [{n['id']}](#{n['id'].lower()}) | {n['stage']} | {n['name']} | {esc(n['what'])} |" for n in T["节点"]]
    o += ["", "### 场景走过哪些节点", "", "● 走得通　◐ 走得通，但要先开开关，或 H5 暂停中　○ 有缺陷、没写或 Pocket 没接　空白 不经过"]
    for f in FLOWS:
        ss = [s for s in T["场景"] if s["flow"] == f]
        o += ["", f"**{f}**", "", "| 节点 | " + " | ".join(s["id"][3:] for s in ss) + " |", "|---|" + ":-:|" * len(ss)]
        for n in T["节点"]:
            row = []
            for s in ss:
                rs = [r for r in by.get(s["id"], []) if r["node"] == n["id"]]
                row.append("" if not rs else "○" if any(map(real, rs)) else "◐" if any(r["gap"] for r in rs) else "●")
            if any(row):
                o.append(f"| {n['id']} {n['name']} | " + " | ".join(row) + " |")
    o += ["", "## 3 完整流程图", "", "一行是一个阶段，从左到右、从上到下是先后；方框下面的小字是岔出去的场景，左边虚线是会回到前面的地方。"]
    for c, title in CHARTS.items():
        o += ["", f"### {title}", "", f"![{title}](diagrams/{SVGS[c].name})"]
    o += ["", "## 4 节点对接口与代码", "", "同一接口只列一次，方法只写前三个；写表一栏空着，表示只读，或写了什么要看调用链。事件与定时任务列在每个节点的最后。逐步的完整调用链看[场景调用链](" + page + ")。"]
    for n in T["节点"]:
        rs = [r for r in T["步骤"] if r["node"] == n["id"]]
        o += ["", f'<a id="{n["id"].lower()}"></a>', "", f"### {n['id']} {n['name']}", "", "| 谁 | 做什么 | 接口或触发 | 后端方法 | 写哪些表 | Pocket 页面 | 场景 |", "|---|---|---|---|---|---|---|"]
        seen = {}
        for r in rs:
            if r["endpoint"] in ("同上", "无", ""):
                continue
            for e in r["endpoint"].split("；"):
                seen.setdefault(e.strip(), []).append(r)
        for e, g in sorted(seen.items(), key=lambda x: not re.match(r"[A-Z]+ /", x[0])):
            own = src.method(e)
            r = next((x for x in g if own in parts(x["chain"])), None) or next((x for x in g if parts(x["chain"])), g[0])
            ui = "、".join(dict.fromkeys(x["ui"] for x in g if x["ui"]))
            # 一格几条链时只取这个接口自己的那条
            ch, writes = next((c for c in map(parts, r["chain"].split("；")) if own in c), parts(r["chain"])), r["writes"]
            if own and own not in ch:  # 一步调几个接口时，步骤里的方法链与写表只属于其中一个
                ch, writes = [own], ""
            elif own:
                ch = ch[ch.index(own):]
            sc = "、".join(dict.fromkeys(f"[{x['scene']}]({page}#{x['scene'].lower()})" for x in g))
            o.append(f"| {r['actor']} | {esc(r['do'])} | {api(e)} | {'<br>'.join(f'`{x}`' for x in ch[:3])} | {code(writes)} | {esc(ui)} | {sc} |")
    o += ["", "## 5 缺口", "", "| 类别 | 意思 | 条数 |", "|---|---|---:|"]
    gaps = [r for r in T["步骤"] if r["gap"]]
    o += [f"| {k} | {v} | {sum(r['gap'].startswith(k) for r in gaps)} |" for k, v in GAPS.items()]
    for k in GAPS:
        g = [r for r in gaps if r["gap"].startswith(k)]
        if g and k in ("开关", "暂停"):
            same = {}
            for r in g:
                same.setdefault(r["gap"].split("：", 1)[1], []).append(r)
            o += ["", f"### {k}（{GAPS[k]}）", "", "同一个开关只列一次。", "", "| 说明 | 用到的场景与步骤 |", "|---|---|"]
            for t, rs in same.items():
                d = {}
                for r in rs:
                    d.setdefault(r["scene"], []).append(r["step"])
                o.append(f"| {link(t, page)} | " + "；".join(f"[{x}]({page}#{x.lower()}) {'、'.join(v)}" for x, v in d.items()) + " |")
        elif g:
            o += ["", f"### {k}（{GAPS[k]}）", "", "| 场景与步骤 | 节点 | 说明 |", "|---|---|---|"]
            o += [f"| [{r['scene']}]({page}#{r['scene'].lower()}) 第 {r['step']} 步 | {r['node']} | {link(r['gap'].split('：', 1)[1], page)} |" for r in g]
    text = "\n".join(r["endpoint"] for r in T["步骤"])
    used = {f"{a} " + re.sub(r"\{[^}]*\}", "{}", b) for a, b in re.findall(r"\b(GET|POST|PUT|DELETE|PATCH) (/[^\s；、,`]+)", text)}
    used |= {src.alias[u] for u in used if u in src.alias}
    left = {}
    for k, c in src.food.items():
        if k not in used:
            left.setdefault(c, []).append(k)
    with (SRC / "没有端调用的接口.tsv").open(encoding="utf-8", newline="") as f:
        idle = {re.sub(r"\{[^}]*\}", "{}", r["endpoint"]) for r in csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE)}
    rest = [k for v in left.values() for k in v]
    unknown = [k for k in rest if k not in idle]
    o += ["", "## 6 没有进任何场景的餐饮接口", "",
          f"餐饮对外接口共 {len(src.food)} 个（带编号与不带编号两种写法算一个），{len(src.food) - len(rest)} 个在上面的场景里，剩下 {len(rest)} 个。其中 {len(rest) - len(unknown)} 个查过没有端调用，按功能分组与固定写法看[没有端调用的接口.tsv](餐饮-流程/没有端调用的接口.tsv)；"
          + (f"{len(unknown)} 个还没查有没有端在用：" + "、".join(f"`{k}`" for k in sorted(unknown)) + "。" if unknown else "没有漏掉的在用接口。"), "", "| 控制器 | 个数 | 接口 |", "|---|---:|---|"]
    o += [f"| `{c}` | {len(v)} | {'<br>'.join(f'`{x}`' for x in sorted(v))} |" for c, v in sorted(left.items())]
    return "\n".join(o + ["", END])


def chain_doc(T):
    by, name = by_scene(T), {n["id"]: n["name"] for n in T["节点"]}
    o = [START]
    for f in FLOWS:
        o += ["", f"## {f}"]
        for s in (s for s in T["场景"] if s["flow"] == f):
            o += ["", f'<a id="{s["id"].lower()}"></a>', "", f"### {s['id']} {s['title']}", "",
                  f"- **什么时候走**：{esc(s['when'])}", f"- **开始**：{esc(s['start'])}", f"- **结束**：{esc(s['end'])}"]
            if s["branches"]:
                o.append(f"- **会转去**：{link(s['branches'])}")
            if s["switch"]:
                o.append(f"- **要开**：{esc(s['switch'])}")
            o.append(f"- **测试**：{esc(s['tests']) or '没有'}")
            o += ["", "| 步 | 节点 | 谁 | 做什么 | 接口或触发 | 调用链 | 读 | 写 | 状态与事件 | 出错时 | 端 | 说明与缺口 |", "|---|---|---|---|---|---|---|---|---|---|---|---|"]
            for r in by[s["id"]]:
                ch = "<br>".join(link(c.strip()) if c.strip().startswith("同 ") else " → ".join(f"`{x}`" for x in parts(c)) for c in r["chain"].split("；"))
                se = "<br>".join(x for x in (esc(r["state"]), f"发 `{r['event']}`" if r["event"] else "") if x)
                do = esc(r["do"]) + (f"<br><sub>{r['source']}</sub>" if r["source"] else "")
                end = esc(r["client"]) + (f"<br>`{r['ui']}`" if r["ui"] else "")
                now = "<br>".join(x for x in (f"**{link(r['gap'])}**" if r["gap"] else "", link(r["note"])) if x)
                o.append("| " + " | ".join((r["step"], f"{r['node']} {name[r['node']]}", r["actor"], do, api(r["endpoint"]), ch, code(r["reads"]), code(r["writes"]), se, link(r["fail"]), end, now)) + " |")
    return "\n".join(o + ["", END])


def width(s, size):
    return sum(size if ord(c) > 0x2E7F else size * 0.58 for c in s)


def wrap(s, size, limit):
    lines, cur = [], ""
    for ch in s:
        if cur and width(cur + ch, size) > limit and ch not in "，。；、：）？":
            lines.append(cur)
            cur = ch
        else:
            cur += ch
    return lines + [cur] if cur else lines


def svg(chart, T):
    """一行一个阶段；行内从左到右，行末折到下一行开头。出口写在方框下，回头线走左边空白。"""
    who = {"顾客": ("#EFF6FF", "#1D4ED8"), "店员": ("#FFF7ED", "#C2410C"), "收银": ("#FDF4FF", "#A21CAF"), "店长": ("#ECFDF5", "#047857"), "后厨": ("#FEFCE8", "#A16207"), "系统": ("#F1F5F9", "#475569")}
    rows, loops, e = {}, [], html.escape
    for b in T["流程图"]:
        if b["chart"] != chart:
            continue
        if b["row"] == "回":
            loops.append(b)
        else:
            rows.setdefault(b["row"], []).append(b)
    box, gap, top = 218, 34, 96
    left = 142 + 18 * len(loops)
    cols = max(map(len, rows.values()))
    w = left + cols * box + (cols - 1) * gap + 24
    y, pos, back, o = top, {}, [], []
    for name, bs in rows.items():
        cells = []
        for b in bs:
            t, st = wrap(b["do"], 13, box - 22), wrap(b["state"], 11, box - 22)
            ex = [ln for x in b["exits"].split("；") if x for ln in wrap("↳ " + x, 11, box - 8)]
            cells.append((t, st, ex, 30 + 18 * len(t) + 15 * len(st) + 8))
        hbox, hex_ = max(c[3] for c in cells), max(15 * len(c[2]) for c in cells) + 6
        back.append(f'<rect x="{left - 14}" y="{y - 12}" width="{w - left + 4}" height="{hbox + hex_ + 28}" rx="8" fill="#FAFAFA" stroke="#E2E8F0"/>'
                 f'<text x="14" y="{y + 16}" font-size="14" font-weight="600" fill="#1F2933">{e(name)}</text>'
                    + (f'<text x="14" y="{y + 34}" font-size="11" fill="#52606D">随时发生，没有先后</text>' if bs[0]["join"] == "随时" else ""))
        for k, (b, (t, st, ex, _)) in enumerate(zip(bs, cells)):
            x, (fill, line) = left + k * (box + gap), who[b["who"]]
            pos[b["id"]] = (x, y, hbox)
            o.append(f'<rect x="{x}" y="{y}" width="{box}" height="{hbox}" rx="6" fill="{fill}" stroke="{line}" stroke-width="1.2"/>'
                     f'<text x="{x + 11}" y="{y + 19}" font-size="11.5" font-weight="600" fill="{line}">{e(b["node"])}　{b["who"]}</text>')
            o += [f'<text x="{x + 11}" y="{y + 39 + i * 18}" font-size="13" fill="#1F2933">{e(z)}</text>' for i, z in enumerate(t)]
            o += [f'<text x="{x + 11}" y="{y + 38 + len(t) * 18 + i * 15}" font-size="11" fill="#52606D">{e(z)}</text>' for i, z in enumerate(st)]
            o += [f'<text x="{x + 4}" y="{y + hbox + 21 + i * 15}" font-size="11" fill="#B91C1C">{e(z)}</text>' for i, z in enumerate(ex)]
            if k and b["join"] == "然后":
                o.append(f'<path d="M{x - gap + 1} {y + hbox / 2}H{x - 2}" stroke="#334155" stroke-width="1.5" marker-end="url(#a)"/>')
            elif k and JOINS[b["join"]]:
                o.append(f'<text x="{x - gap / 2}" y="{y + hbox / 2 + 4}" font-size="12" font-weight="600" fill="#334155" text-anchor="middle">{JOINS[b["join"]]}</text>')
        last = pos[bs[-1]["id"]]
        nxt = y + hbox + hex_ + 58
        if name != list(rows)[-1]:
            m = nxt - 24
            o.append(f'<path d="M{last[0] + box - 14} {y + hbox}V{m}H{left + box / 2}V{nxt - 2}" fill="none" stroke="#334155" stroke-width="1.5" marker-end="url(#a)"/>')
        y = nxt
    for k, b in enumerate(loops):
        (x1, y1, h1), (x2, y2, h2) = pos[b["id"]], pos[b["who"]]
        gx = left - 24 - 18 * k
        # 不在行首的方框，从底边出去、从顶边进来，不穿过别的方框
        out = f"M{x1} {y1 + h1 - 12}H{gx}" if x1 == left else f"M{x1 + 16} {y1 + h1}V{y1 + h1 + 6}H{gx}"
        into = f"V{y2 + h2 - 12 - 14 * k}H{x2 - 2}" if x2 == left else f"V{y2 - 6}H{x2 + 30}V{y2 - 1}"
        o.append(f'<path d="{out}{into}" fill="none" stroke="#0F766E" stroke-width="1.4" stroke-dasharray="5 4" marker-end="url(#b)"/>')
        for i, z in enumerate(wrap(b["do"], 11, left - 24 - 18 * len(loops) - 6)):
            o.append(f'<text x="14" y="{y1 + 54 + i * 14}" font-size="11" fill="#0F766E">{e(z)}</text>')
    h, font, lx, legend = y - 20, "-apple-system,'PingFang SC','Microsoft YaHei','Noto Sans CJK SC',sans-serif", 14, []
    for k, (fill, line) in who.items():
        legend.append(f'<rect x="{lx}" y="50" width="14" height="14" rx="3" fill="{fill}" stroke="{line}"/><text x="{lx + 20}" y="62" font-size="12" fill="#1F2933">{k}</text>')
        lx += 64
    legend.append(f'<text x="{lx + 6}" y="62" font-size="12" fill="#B91C1C">↳ 岔到别的场景</text><text x="{lx + 118}" y="62" font-size="12" fill="#0F766E">虚线：回到前面</text>')
    n = sum(map(len, rows.values()))
    return "\n".join([
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}" font-family="{font}" role="img" aria-labelledby="t d">',
        f'<title id="t">{CHARTS[chart]}</title><desc id="d">分 {len(rows)} 个阶段、{n} 个方框，从左到右、从上到下是先后：{"、".join(rows)}。</desc>',
        '<defs><marker id="a" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#334155"/></marker>'
        '<marker id="b" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#0F766E"/></marker></defs>',
        f'<rect width="{w}" height="{h}" fill="#fff"/><text x="14" y="32" font-size="18" font-weight="600" fill="#1F2933">{CHARTS[chart]}</text>',
        *legend, *back, *o, "</svg>"]) + "\n"


def splice(path, gen):
    old = path.read_text(encoding="utf-8")
    return old[:old.index(START)] + gen + old[old.index(END) + len(END):]


def main():
    root = Path(sys.argv[sys.argv.index("--root") + 1]) if "--root" in sys.argv else ROOT
    src, T = Code(root), {k: table(k) for k in HEAD}
    bad = problems(src, T)
    if bad:
        print(f"✗ {len(bad)} 处对不上：\n  " + "\n  ".join(bad))
    n = f"{len(T['场景'])} 个场景、{len(T['节点'])} 个节点、{len(T['步骤'])} 步"
    if root != ROOT:
        print(f"核对了 {n}，{len(bad)} 处有问题")
        return 1 if bad else 0
    want = {OVERVIEW: splice(OVERVIEW, overview(T, src)), CHAIN: splice(CHAIN, chain_doc(T))}
    want |= {p: svg(c, T) for c, p in SVGS.items()}
    stale = [p for p, t in want.items() if not p.exists() or p.read_text(encoding="utf-8") != t]
    if "--check" in sys.argv:
        if stale:
            print("✗ 要重新生成：" + "、".join(p.name for p in stale))
        elif not bad:
            print(f"✓ 餐饮流程文档是最新的（{n}）")
        return 1 if stale or bad else 0
    for p in stale:
        p.write_text(want[p], encoding="utf-8")
    print(f"✓ {n}；改了 {len(stale)} 个文件")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
