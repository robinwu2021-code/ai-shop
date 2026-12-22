#!/usr/bin/env python3
"""泛零售：把「还没做完的」按场景、按功能、按任务三个角度排成一份待处理清单。

读  场景清单、两域功能清单、两域领域对象（经 gen-general-retail-flows.py）
    docs/technical/零售-任务清单.md   T 任务各行的状态；§25 差距归到哪、新立任务 G01 起
写  docs/requirements/泛零售-待处理功能.md

只做归并，不下新结论：现状取自各文档，文档错了这里跟着错。

用法  python3 scripts/gen-general-retail-pending.py [--check]
"""
import importlib.util
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location("flows", ROOT / "scripts/gen-general-retail-flows.py")
flows = importlib.util.module_from_spec(spec)
spec.loader.exec_module(flows)
TASKS = ROOT / "docs/technical/零售-任务清单.md"
OUT = ROOT / "docs/requirements/泛零售-待处理功能.md"
ENDS = ["后端", "Pocket", "H5", "运营端"]
DONE = ("已合入", "完成", "已完成", "不做", "暂不做", "本机已修")


def cells(line):
    return [c.strip() for c in line.strip().strip("|").split(" | ")]


def main():
    scenes, nodes, feats, objs, trans = flows.load()
    scene_text = flows.SCENES.read_text(encoding="utf-8")
    task_text = TASKS.read_text(encoding="utf-8")
    sec25 = task_text[task_text.index("## 25 "):]
    sec25 = sec25[:sec25.index("\n## 26 ")] if "\n## 26 " in sec25 else sec25
    obj_text = "".join((flows.TECH / f"泛零售-领域对象-{d}.md").read_text(encoding="utf-8") for d, _ in flows.DOMAINS)

    d_scenes = {m.group(1): set(re.findall(r"GS-\d+", m.group(0))) for m in re.finditer(r"^\| (D\d\d) \|.*$", obj_text, re.M)}
    d_to, gap_rows, g_rows = {}, {}, {}
    for line in sec25.split("\n"):
        c = cells(line)
        if re.match(r"\| D\d\d ", line):
            d_to[c[0]] = c[2]
        elif re.match(r"\| \d+ \| GS-\d+", line):
            gap_rows[c[0]] = (re.match(r"GS-\d+", c[1]).group(0), c[3])
        elif re.match(r"\| G\d\d ", line):
            g_rows[c[0]] = c
    g_scenes = defaultdict(set)
    for g, c in g_rows.items():
        for d in re.findall(r"D\d\d", c[2]):
            g_scenes[g] |= d_scenes.get(d, set())
        m = re.search(r"缺 ([\d、]+)", c[2])
        for n in (m.group(1).split("、") if m else []):
            if n in gap_rows:
                g_scenes[g].add(gap_rows[n][0])
    t_rows = [cells(l) for l in task_text.split("\n") if re.match(r"\| T\d+\.\d+ \| \*\*", l)]
    t_open = [c for c in t_rows if not c[4].startswith(DONE)]

    def sym(f, end):
        return feats[f][end][:1] if feats[f][end][:1] in "●◐○未" else "—"

    md = ["# 泛零售待处理功能", "",
          "> 状态：脚本生成 · 归并自场景清单、功能清单、领域对象与零售任务清单，全部是读文档与读代码得来的，没有运行过",
          "> 本文由 `python3 scripts/gen-general-retail-pending.py` 生成，不要手改；要改结论去改来源文档再重跑。",
          "> 名字在不在的对照见[泛零售对齐](../technical/泛零售-对齐.md)，任务原文见[零售任务清单](../technical/零售-任务清单.md)。", "",
          "## 1 数字", ""]
    st = Counter(s["status"] for s in scenes.values())
    md += [f"- 场景 {len(scenes)} 个：能走通 {st['能走通']}、部分能 {st['部分能']}、不能 {st['不能']}。",
           f"- 功能 {len(feats)} 项，其中属于泛零售的 {sum(1 for f in feats.values() if f['通用性'] != '不属于')} 项；各端现状："]
    live = [f for f, r in feats.items() if r["通用性"] != "不属于"]
    md += ["", "| 端 | ● 有 | ◐ 一部分 | ○ 没有 | 未核 | — 不涉及 |", "|---|---:|---:|---:|---:|---:|"]
    for e in ENDS:
        c = Counter(sym(f, e) for f in live)
        md.append(f"| {e} | {c['●']} | {c['◐']} | {c['○']} | {c['未']} | {c['—']} |")
    md += ["", f"- 任务：零售任务清单里 T 任务 {len(t_rows)} 个，还开着的 {len(t_open)} 个；泛零售口径新立 G 任务 {len(g_rows)} 个，都还没开始。", "",
           "## 2 按场景：走不通或只能走一部分的", "",
           "「卡在哪」取自步骤表（写「缺」的步）与节点现状；「端上缺」是这个场景用到的功能里，哪一端标着没有或只有一部分；"
           "「任务」是差距归到的任务，加上场景现状里点名的任务。", "",
           "| 场景 | 标题 | 现状 | 卡在哪 | 端上缺 | 任务 |", "|---|---|---|---|---|---|"]
    sec = {m.group(1): m.group(0) for m in re.finditer(r"^### (GS-\d+) .*?(?=^### GS-|^## |\Z)", scene_text, re.M | re.S)}
    scene_tasks = {}
    for gs, sc in scenes.items():
        stuck, fs = [], []
        for stp in sc["steps"]:
            kind, ns = flows.step_kind(stp, nodes)
            if kind == "bad" and not ns:
                stuck.append(f"第 {stp['步']} 步没有节点：{stp['做什么'][:24]}")
            stuck += [f"{n} {nodes[n]['现状']}" for n in ns if nodes[n]["现状"] != "已实现"]
            fs += [f for f in re.findall(r"GR-[A-Z]\d+", stp["功能"]) if f in feats]
        fs = list(dict.fromkeys(fs))
        ends = [f"{e}：" + "、".join(f"{sym(f, e)}{f}" for f in fs if sym(f, e) in ("◐", "○")) for e in ENDS]
        ends = [e for e in ends if not e.endswith("：")]
        ts = sorted({g for g, s in g_scenes.items() if gs in s})
        ts += sorted({t for d, s in d_scenes.items() if gs in s for t in re.findall(r"T\d+\.\d+", d_to.get(d, ""))})
        now = re.search(r"\*\*现状\*\*：(.*)", sec.get(gs, ""))
        ts += [t for t in dict.fromkeys(re.findall(r"T\d+\.\d+", now.group(1) if now else "")) if t not in ts]
        scene_tasks[gs] = ts
        if sc["status"] != "能走通":
            md.append(f"| {gs} | {sc['title']} | {sc['status']} | {'；'.join(dict.fromkeys(stuck)) or '节点都已实现，见场景现状'} | {'<br>'.join(ends) or '—'} | {'、'.join(ts) or '—'} |")
    ok_but = [gs for gs, sc in scenes.items() if sc["status"] == "能走通" and scene_tasks[gs]]
    md += ["", f"标着「能走通」但仍挂着任务的场景 {len(ok_but)} 个：" + "；".join(f"{gs}（{'、'.join(scene_tasks[gs])}）" for gs in ok_but) + "。", "",
           "## 3 按功能", "", "### 3.1 后端没有或只有一部分的功能", "",
           "| 编号 | 功能 | 通用性 | 后端 | 用到的场景 | 缺口 |", "|---|---|---|---|---|---|"]
    back = [f for f in live if sym(f, "后端") in ("◐", "○", "未")]
    md += [f"| {f} | {feats[f]['功能']} | {feats[f]['通用性']} | {sym(f, '后端')} | {feats[f]['用到的场景']} | {feats[f]['缺口']} |" for f in back]
    front = [f for f in live if sym(f, "后端") == "●" and any(sym(f, e) in ("◐", "○") for e in ENDS[1:])]
    md += ["", "### 3.2 后端有、端上没接或只接了一部分的功能", "",
           "| 编号 | 功能 | Pocket | H5 | 运营端 | 用到的场景 |", "|---|---|---|---|---|---|"]
    md += [f"| {f} | {feats[f]['功能']} | {sym(f, 'Pocket')} | {sym(f, 'H5')} | {sym(f, '运营端')} | {feats[f]['用到的场景']} |" for f in front]
    md += ["", f"后端缺的 {len(back)} 项，后端有而端上缺的 {len(front)} 项。", "",
           "## 4 按任务", "", "### 4.1 泛零售口径新立的任务（G）", "",
           "先后：一＝钱、货或顾客拿不拿得到东西会出错；二＝场景走不通或规则有两套；三＝结构收口。", "",
           "| 编号 | 任务 | 归哪一端 | 先后 | 来自 | 涉及场景 |", "|---|---|---|---|---|---|"]
    for g, c in sorted(g_rows.items(), key=lambda kv: ("一二三".index(kv[1][4][:1]) if kv[1][4][:1] in "一二三" else 9, kv[0])):
        md.append(f"| {g} | {c[1]} | {c[3]} | {c[4]} | {c[2]} | {'、'.join(sorted(g_scenes[g])) or '—'} |")
    md += ["", "### 4.2 零售任务清单里还开着的任务（T）", "", "| 编号 | 任务 | 归哪一端 | 状态 |", "|---|---|---|---|"]
    md += [f"| {c[0]} | {c[1].strip('*')} | {c[3]} | {c[4]} |" for c in t_open]
    text = "\n".join(md) + "\n"
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            sys.exit("✗ 待处理功能清单过期（跑 python3 scripts/gen-general-retail-pending.py）")
        print("✓ 待处理功能清单是最新的")
        return
    OUT.write_text(text, encoding="utf-8")
    print(f"✓ 走不通或部分能的场景 {len(scenes) - st['能走通']}；后端缺 {len(back)}、端上缺 {len(front)}；G {len(g_rows)}、还开着的 T {len(t_open)}")


if __name__ == "__main__":
    main()
