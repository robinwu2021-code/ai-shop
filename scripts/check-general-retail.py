#!/usr/bin/env python3
"""泛零售：功能、场景、对象、节点四样东西互相对账（重整方案 §4）。

读    docs/requirements/泛零售-场景清单.md
      docs/requirements/泛零售-功能清单-<域>.md
      docs/technical/泛零售-领域对象-<域>.md        （对象、状态迁移、节点都在这份里）
      哪个域的文档还没写，就跳过哪个域。

查    引用是否落空（算错，退出码 1）
        · 功能「用到的场景」里的 GS 号、场景步骤里的 GR / GN 号、节点「对象」里的 GO 号、
          状态迁移「节点」里的 GN 号，都必须存在
      该有的是否都有（算提醒，加 --strict 时也算错）
        ① 每个功能至少被一个场景用到
        ② 每个场景的每一步都落在一个节点上（场景写出步骤表之后才查）
        ③ 每个节点要么挂在某个状态迁移上，要么是只读节点；只改属性、不改状态的节点会列出来供逐条看
        ④ 每个对象的每条状态迁移都有节点
        ⑤ 每个节点要么有接口或服务方法，要么现状标明「未实现」「未核」

场景步骤表的表头固定为  | 步 | 谁 | 做什么 | 节点 | 功能 |，放在各场景的三级标题 ### GS-xx 之下。
「节点」一栏：写 GN 号；别的域做的步骤写「外：域名」；两个域里该有而没有的写「缺」。

用法  python3 scripts/check-general-retail.py            # 打印对账结果
      python3 scripts/check-general-retail.py --strict   # 提醒也算不通过
      python3 scripts/check-general-retail.py --list     # 把每条提醒逐条列出
"""
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCENES = ROOT / "docs/requirements/泛零售-场景清单.md"
DOMAINS = {
    "商品域": ("P", ROOT / "docs/requirements/泛零售-功能清单-商品域.md", ROOT / "docs/technical/泛零售-领域对象-商品域.md"),
    "订单域": ("O", ROOT / "docs/requirements/泛零售-功能清单-订单域.md", ROOT / "docs/technical/泛零售-领域对象-订单域.md"),
}
FEATURE_HEAD = ["编号", "功能", "通用性", "适用种类", "后端", "Pocket", "H5", "运营端", "旧编号", "用到的场景", "缺口"]
NODE_HEAD = ["编号", "动作", "对象", "谁触发", "前置", "结果", "接口", "服务方法", "表", "权限码", "旧编号", "现状"]
TRANS_HEAD = ["从", "到", "节点", "谁能触发"]
STEP_HEAD = ["步", "谁", "做什么", "节点", "功能"]


def cells(line):
    return [c.strip() for c in line.strip().strip("|").split(" | ")]


def tables(text, head):
    """按表头找出所有表，逐行给出（所在的三级标题, 各列）。"""
    title, on = "", False
    for line in text.split("\n"):
        if line.startswith("### "):
            title = line[4:].strip()
        if not line.startswith("|"):
            on = False
            continue
        row = cells(line)
        if row == head:
            on = True
        elif on and not set(line) <= set("|-: "):
            if len(row) == len(head):
                yield title, dict(zip(head, row))


def ids(text, prefix):
    return re.findall(rf"{prefix}-[A-Z]?\d+", text)


def main():
    strict, listing = "--strict" in sys.argv, "--list" in sys.argv
    errors, notes = [], defaultdict(list)

    scene_text = SCENES.read_text(encoding="utf-8")
    scenes = dict(re.findall(r"^\| (GS-\d+) \| ([^|]+?) \|", scene_text, re.M))
    steps = list(tables(scene_text, STEP_HEAD))
    step_nodes, step_feats, scenes_with_steps = set(), defaultdict(set), set()
    for title, row in steps:
        gs = (ids(title, "GS") or ["?"])[0]
        scenes_with_steps.add(gs)
        ns, fs = ids(row["节点"], "GN"), ids(row["功能"], "GR")
        step_nodes.update(ns)
        for f in fs:
            step_feats[f].add(gs)
        if not ns and not row["节点"].startswith("外："):  # 「外：支付」这类是别的域做的步骤，不算漏
            notes["② 场景里有步骤没落在节点上（写「缺」的是该有而没有的节点）"].append(f"{gs} 第 {row['步']} 步：{row['做什么'][:30]}")

    feats, nodes, objs, trans = {}, {}, {}, []
    done = []
    for domain, (letter, f_path, o_path) in DOMAINS.items():
        if not (f_path.exists() and o_path.exists()):
            continue
        done.append(domain)
        for _, row in tables(f_path.read_text(encoding="utf-8"), FEATURE_HEAD):
            feats[row["编号"]] = row
        text = o_path.read_text(encoding="utf-8")
        for m in re.finditer(r"^### (GO-[A-Z]\d+) (.+)$", text, re.M):
            objs[m.group(1)] = m.group(2).strip()
        for _, row in tables(text, NODE_HEAD):
            nodes[row["编号"]] = row
        for title, row in tables(text, TRANS_HEAD):
            trans.append(((ids(title, "GO") or ["?"])[0], row))

    # 引用落空
    for fid, row in feats.items():
        for gs in ids(row["用到的场景"], "GS"):
            if gs not in scenes:
                errors.append(f"功能 {fid} 引用的场景 {gs} 不存在")
    for nid, row in nodes.items():
        for go in ids(row["对象"], "GO"):
            if go not in objs:
                errors.append(f"节点 {nid} 引用的对象 {go} 不存在")
    in_trans = set()
    for go, row in trans:
        ns = ids(row["节点"], "GN")
        in_trans.update(ns)
        for n in ns:
            if n not in nodes:
                errors.append(f"对象 {go} 的迁移「{row['从']} → {row['到']}」引用的节点 {n} 不存在")
        if not ns:
            notes["④ 状态迁移没有节点"].append(f"{go} {objs.get(go, '')}：{row['从']} → {row['到']}")
    domain_letters = {DOMAINS[d][0] for d in done}
    for n in sorted(step_nodes):
        if n not in nodes and n[3] in domain_letters:
            errors.append(f"场景步骤引用的节点 {n} 不存在")
    for f in sorted(step_feats):
        if f not in feats and f[3] in domain_letters:
            errors.append(f"场景步骤引用的功能 {f} 不存在")

    # 该有的是否都有
    for fid, row in feats.items():
        if not ids(row["用到的场景"], "GS") and fid not in step_feats:
            if row["通用性"] != "不属于":
                notes["① 功能没有场景用到"].append(f"{fid} {row['功能'][:30]}")
    for gs in scenes:
        if steps and gs not in scenes_with_steps:
            notes["② 场景还没有步骤表"].append(f"{gs} {scenes[gs]}")
    for nid, row in nodes.items():
        readonly = "只读" in row["前置"] + row["结果"] + row["动作"]
        if nid not in in_trans and not readonly:
            notes["③ 节点不在状态迁移上也不是只读（只改属性的节点属于这一类，逐条看有没有漏掉迁移）"].append(f"{nid} {row['动作'][:30]}")
        landed = row["接口"] not in ("无", "—", "") or row["服务方法"] not in ("无", "—", "")
        if not landed and row["现状"] not in ("未实现", "未核"):
            notes["⑤ 节点没有接口与服务方法，现状却不是未实现或未核"].append(f"{nid} {row['动作'][:30]}（{row['现状']}）")

    print(f"已写的域：{'、'.join(done) or '无'}　场景 {len(scenes)}（有步骤表的 {len(scenes_with_steps)}）　"
          f"功能 {len(feats)}　对象 {len(objs)}　状态迁移 {len(trans)}　节点 {len(nodes)}")
    if not steps:
        print("· 场景清单还没有步骤表，②（每一步落在节点上）这次没有查")
    for e in errors:
        print(f"✗ {e}")
    for k in sorted(notes):
        print(f"! {k}：{len(notes[k])} 条" + ("" if listing else f"，如 {notes[k][0]}"))
        if listing:
            for n in notes[k]:
                print(f"    {n}")
    if errors or (strict and notes):
        sys.exit(1)
    print("✓ 引用没有落空" + ("" if not notes else "；提醒见上（--list 逐条列出）"))


if __name__ == "__main__":
    main()
