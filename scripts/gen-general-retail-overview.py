#!/usr/bin/env python3
"""泛零售：由两份分域功能清单生成功能清单总览。

读  docs/requirements/泛零售-功能清单-商品域.md、-订单域.md（各能力组一节，表头固定）
写  docs/requirements/泛零售-功能清单.md

用法  python3 scripts/gen-general-retail-overview.py          # 重新生成
      python3 scripts/gen-general-retail-overview.py --check  # 只校验是否最新
"""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REQ = ROOT / "docs/requirements"
OUT = REQ / "泛零售-功能清单.md"
DOMAINS = [("商品域", "泛零售-功能清单-商品域.md"), ("订单域", "泛零售-功能清单-订单域.md")]
HEAD = ["编号", "功能", "通用性", "适用种类", "后端", "Pocket", "H5", "运营端", "旧编号", "用到的场景", "缺口"]
LEVELS = ["通用", "参数化", "扩展点", "不属于"]
ENDS = ["后端", "Pocket", "H5", "运营端"]
MARKS = ["●", "◐", "○"]


def parse(path):
    """返回 [(能力组, [行])]，行是按表头取出的字典。"""
    groups, title, on = [], "", False
    for line in path.read_text(encoding="utf-8").split("\n"):
        if line.startswith("## "):
            title = re.sub(r"^\d+\s*", "", line[3:].strip())
        if not line.startswith("|"):
            on = False
            continue
        cells = [c.strip() for c in line.strip().strip("|").split(" | ")]
        if cells == HEAD:
            on = True
            groups.append((title, []))
        elif on and len(cells) == len(HEAD) and re.match(r"GR-[A-Z]\d+$", cells[0]):
            groups[-1][1].append(dict(zip(HEAD, cells)))
    return [(t, rows) for t, rows in groups if rows]


def mark(cell):
    return next((m for m in MARKS if cell.startswith(m)), "其它")


def main():
    data = [(d, f, parse(REQ / f)) for d, f in DOMAINS if (REQ / f).exists()]
    head = subprocess.run(["git", "log", "-1", "--format=%h", "--"] + [f"docs/requirements/{f}" for _, f, _ in data],
                          cwd=ROOT, capture_output=True, text=True).stdout.strip()
    rows_all = [r for _, _, gs in data for _, rows in gs for r in rows]
    o = ["# 泛零售功能清单（总览）", "",
         f"> 状态：脚本生成，两份分域清单的汇总 · 分域清单最后改于 {head}",
         "> 依据：[泛零售功能重整方案](../technical/泛零售-重整方案.md) §3.1。本文由 `python3 scripts/gen-general-retail-overview.py` 生成，不要手改；"
         "逐项内容看 " + "、".join(f"[{d}](./{f})" for d, f, _ in data) + "。", "",
         "泛零售指不认行业的卖货能力：商品怎么描述、怎么卖，订单怎么成立、收钱、交付、撤回。"
         "场景见 [泛零售场景清单](./泛零售-场景清单.md)。", "",
         "## 1 两个域各管什么", "",
         "| 域 | 管什么 | 功能项 | 编号 |", "|---|---|---:|---|"]
    scope = {"商品域": "卖的是什么、能在哪卖、标多少钱", "订单域": "一笔买卖怎么成立、收钱、交付、撤回；这一单怎么算"}
    for d, _, gs in data:
        ids = [r["编号"] for _, rows in gs for r in rows]
        o.append(f"| {d} | {scope[d]} | {len(ids)} | {ids[0]} – {ids[-1]} |")
    o += ["", "别的域（支付、库存、会员营销、发票、打印、行业执行、权益、门店与员工）只在两份分域清单里写接口点，不在这里展开。", "",
          "## 2 通用性", "",
          "通用：所有业态一样。参数化：逻辑一样，差别在配置。扩展点：零售只留口子，业态自己实现。不属于：现在混在这个域里、应该移出去的。", "",
          "| 域 | 能力组 | 项数 | " + " | ".join(LEVELS) + " |", "|---|---|---:|" + "---:|" * len(LEVELS)]
    for d, _, gs in data:
        for t, rows in gs:
            c = Counter(r["通用性"] for r in rows)
            o.append(f"| {d} | {t} | {len(rows)} | " + " | ".join(str(c.get(k, 0)) for k in LEVELS) + " |")
    c = Counter(r["通用性"] for r in rows_all)
    o.append(f"| 合计 | | {len(rows_all)} | " + " | ".join(str(c.get(k, 0)) for k in LEVELS) + " |")
    other = sorted(set(c) - set(LEVELS))
    if other:
        o += ["", "通用性一栏里还有这四档以外的写法：" + "、".join(f"{k}（{c[k]}）" for k in other) + "。"]
    o += ["", "## 3 四端现状", "",
          "● 已有、◐ 部分、○ 没有；「其它」是不适用或未核。不计「不属于」的项。", "",
          "| 域 | 端 | ● | ◐ | ○ | 其它 |", "|---|---|---:|---:|---:|---:|"]
    for d, _, gs in data:
        rows = [r for _, rs in gs for r in rs if r["通用性"] != "不属于"]
        for e in ENDS:
            c = Counter(mark(r[e]) for r in rows)
            o.append(f"| {d} | {e} | " + " | ".join(str(c.get(k, 0)) for k in MARKS + ["其它"]) + " |")
    o += ["", "## 4 有缺口的功能", "",
          "「缺口」一栏不是「—」的项，按域列出；细节看分域清单。", "",
          "| 编号 | 功能 | 通用性 | 缺口 |", "|---|---|---|---|"]
    for r in rows_all:
        if r["缺口"] not in ("—", "-", "") and r["通用性"] != "不属于":
            o.append(f"| {r['编号']} | {r['功能']} | {r['通用性']} | {r['缺口']} |")
    text = "\n".join(o) + "\n"
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            sys.exit("✗ 过期：泛零售-功能清单.md（跑 python3 scripts/gen-general-retail-overview.py）")
        print("✓ 功能清单总览是最新的")
    else:
        OUT.write_text(text, encoding="utf-8")
        print(f"✓ {OUT.relative_to(ROOT)}：{len(rows_all)} 项功能")


if __name__ == "__main__":
    main()
