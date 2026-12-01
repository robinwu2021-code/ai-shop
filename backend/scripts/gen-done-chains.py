#!/usr/bin/env python3
"""已完成链路清单：S1 已迁到生成 Mapper 的端点，从 API 一路追到 n_trade_full 的表。

直接解析源码（不依赖其他清单）：
  端点（Controller 方法）→ 调到的新服务方法 → 服务内部辅助方法（递归）→ 组件 / 生成 Mapper 方法 → 表
另并入：Pocket 页面（10-关联/商品服务菜品-页面接口.tsv）、实测 SQL 条数（GoodsReadIndustryFlowTest 写出的 tsv）。

输出 docs/technical/交易开发清单/50-已完成链路/{README.md, chains.tsv, 实测SQL.tsv}
用法：python3 backend/scripts/gen-done-chains.py [--check]
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BACK = ROOT / "backend"
OUT = ROOT / "docs/technical/交易开发清单/50-已完成链路"
PAGES = ROOT / "docs/technical/交易开发清单/10-关联/商品服务菜品-页面接口.tsv"
MEASURED_SRC = BACK / "shop-app/target/goods-read-sql.tsv"
PRODUCT = BACK / "shop-core/src/main/java/ai/neargo/shop/product"
STORE = BACK / "shop-store-mybatis/src/main/java/ai/neargo/shop/store"

# S1 新建的服务（入口判定：Controller 方法体里调到这些类型的字段，就算已迁端点）
NEW_SERVICES = ["CategoryTreeService", "MerchantSpecDimService", "MerchantSpecValueService", "StandardGoodsService",
                "StandardGoodsAdminService", "MerchantGoodsQueryService", "MerchantGoodsListService",
                "MerchantGoodsSettingsService", "MerchantShelfQueryService", "MerchantSpecTemplateService",
                "MerchantGoodsStoreService", "MerchantGoodsToggleService",
                "MerchantGoodsEditService", "OpsGoodsQueryService", "OpsGoodsAuditService", "OpsGoodsGovernService"]
CONTROLLERS = [
    PRODUCT / "api/biz/BizGoodsQueryController.java",
    PRODUCT / "api/biz/BizGoodsEditController.java",
    PRODUCT / "api/biz/BizGoodsShelfController.java",
    PRODUCT / "api/biz/BizGoodsAssistController.java",
    PRODUCT / "api/biz/BizSpecTemplateController.java",
    PRODUCT / "api/biz/BizSpecDimController.java",
    PRODUCT / "api/biz/BizMySpecDimController.java",
    PRODUCT / "api/ops/OpsSpuStdController.java",
    PRODUCT / "api/ops/OpsCategoryPolicyController.java",
    BACK / "shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMerchantController.java",
    BACK / "shop-gateway/src/main/java/ai/neargo/shop/portal/mp/MpCatalogController.java",
    BACK / "shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizCrossStoreController.java",
    PRODUCT / "api/ops/OpsGoodsController.java",
]
MAPPING = re.compile(r'@(Get|Post|Put|Delete|Patch)Mapping\((?:value\s*=\s*|path\s*=\s*)?"([^"]*)"')
FIELD = re.compile(r'(?:private|protected)?\s*(?:final\s+)?([A-Z]\w*(?:\.[A-Z]\w*)*)(?:<[^>]*>)?\s+(\w+)\s*[;,)]')


def read(p):
    return p.read_text(encoding="utf-8")


def body_at(src, start):
    """从 start 之后第一个 { 起，返回配对的方法体"""
    i = src.index("{", start)
    depth = 0
    for j in range(i, len(src)):
        if src[j] == "{":
            depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0:
                return src[i:j + 1]
    return src[i:]


def strip_comments(src):
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def methods(src):
    """方法名 → [方法体]（重载合在一起）"""
    out = {}
    for m in re.finditer(r"\n\s+(?:public|private|protected|static|final|synchronized|\s)*[\w<>\[\],.? ]+\s+(\w+)\(", src):
        name = m.group(1)
        if name in ("if", "for", "while", "switch", "catch", "return", "new"):
            continue
        try:
            head_end = src.index(")", m.end())
        except ValueError:
            continue
        nxt = src[head_end:head_end + 200].lstrip()
        if not (nxt.startswith(")") and "{" in nxt.split(";")[0]):
            # 接口方法（以 ; 结尾）跳过
            pass
        semi, brace = src.find(";", head_end), src.find("{", head_end)
        if brace == -1 or (semi != -1 and semi < brace):
            continue
        out.setdefault(name, []).append(body_at(src, head_end))
    return out


def fields(src):
    """字段名 → 类型简名（取构造参数与字段声明）"""
    out = {}
    for m in FIELD.finditer(src):
        t, n = m.group(1).split(".")[-1], m.group(2)
        if n not in out and t not in ("String", "List", "Map", "Set", "Long", "Integer", "Boolean", "Object"):
            out[n] = t
    return out


class Index:
    def __init__(self):
        self.classes = {}  # 简名 → 源码
        for base in (PRODUCT, STORE):
            for p in base.rglob("*.java"):
                src = strip_comments(read(p))
                for m in re.finditer(r"\b(?:class|interface|record)\s+(\w+)", src):
                    self.classes.setdefault(m.group(1), (p, src))
        self.impl = {}
        for name, (p, src) in self.classes.items():
            m = re.search(r"class\s+" + name + r"\b[^{]*\bimplements\s+([\w\s,.<>]+)\{", src)
            if m:
                for itf in re.split(r"\s*,\s*", m.group(1).strip()):
                    self.impl.setdefault(itf.split("<")[0].split(".")[-1], name)
        self.mapper_table = {}
        for p in (STORE / "mapper").glob("*.java"):
            src = read(p)
            for m in re.finditer(r"interface\s+(\w+)\s+extends\s+\w+<(\w+)>", src):
                ent = STORE / "entity" / (m.group(2) + ".java")
                t = re.search(r'@TableName\("([^"]+)"\)', read(ent)) if ent.exists() else None
                self.mapper_table[m.group(1)] = t.group(1) if t else m.group(2)

    def resolve(self, t):
        return self.impl.get(t, t)


def trace(ix, cls, method, seen, depth=0):
    """返回 (步骤列表, 表集合, 端口集合)；步骤是 '类#方法' 或 'Mapper.方法→表'"""
    key = cls + "#" + method
    if key in seen or depth > 6:
        return [], set(), set()
    seen.add(key)
    if cls not in ix.classes:
        return [], set(), set()
    src = ix.classes[cls][1]
    flds, meths = fields(src), methods(src)
    steps, tables, ports = [], set(), set()
    for body in meths.get(method, []):
        for m in re.finditer(r"\b(\w+)\.(\w+)\(", body):
            f, call = m.group(1), m.group(2)
            t = flds.get(f)
            if t in ix.mapper_table:
                tb = ix.mapper_table[t]
                steps.append(f"{t}.{call} → {tb}")
                tables.add(tb)
            elif t and ix.resolve(t) in ix.classes and ix.resolve(t) != cls:
                target = ix.resolve(t)
                steps.append(f"{target}#{call}")
                s2, t2, p2 = trace(ix, target, call, seen, depth + 1)
                steps += s2
                tables |= t2
                ports |= p2
            elif t and t.endswith(("Port", "Service", "Provider")):
                ports.add(f"{t}.{call}")
        # 同类辅助方法
        for m in re.finditer(r"(?<![.\w])(\w+)\(", body):
            if m.group(1) in meths and m.group(1) != method:
                s2, t2, p2 = trace(ix, cls, m.group(1), seen, depth + 1)
                steps += s2
                tables |= t2
                ports |= p2
    return steps, tables, ports


def endpoints(ix):
    rows = []
    for p in CONTROLLERS:
        src = strip_comments(read(p))
        flds = fields(src)
        base = re.search(r'@RequestMapping\("([^"]*)"\)\s*(?:@\w+(?:\([^)]*\))?\s*)*public class', src)
        prefix = base.group(1) if base else ""
        for m in MAPPING.finditer(src):
            name = re.search(r"\s(\w+)\(", src[m.end():m.end() + 600][src[m.end():m.end() + 600].find("public"):])
            if not name:
                continue
            body = body_at(src, m.end())
            helpers = methods(src)
            for h in re.findall(r"(?<![.\w])(\w+)\(", body):  # 同类私有辅助方法（一层）
                if h in helpers and h != name.group(1):
                    body += "".join(helpers[h])
            calls = [(f, c) for f, c in re.findall(r"\b(\w+)\.(\w+)\(", body) if flds.get(f) in NEW_SERVICES]
            if not calls:
                continue
            path = prefix + m.group(2)
            steps, tables, ports = [], set(), set()
            for f, c in dict.fromkeys(calls):
                impl = ix.resolve(flds[f])
                steps.append(f"{impl}#{c}")
                s2, t2, p2 = trace(ix, impl, c, set())
                steps += s2
                tables |= t2
                ports |= p2
            rows.append({"verb": m.group(1).upper(), "path": path, "ctl": p.stem + "#" + name.group(1),
                         "steps": list(dict.fromkeys(steps)), "tables": sorted(tables), "ports": sorted(ports)})
    return sorted(rows, key=lambda r: (r["path"], r["verb"]))


def pocket():
    out = {}
    if not PAGES.exists():
        return out
    for line in read(PAGES).splitlines()[1:]:
        c = line.split("\t")
        if len(c) > 7 and c[7].startswith("/"):
            key = c[6] + " " + re.sub(r"\{[^}]*\}", "{}", c[7])
            out.setdefault(key, set()).add(f"{c[0]} {c[1]}")
    return out


def measured():
    keep = OUT / "实测SQL.tsv"
    if MEASURED_SRC.exists():
        lines = sorted(set(read(MEASURED_SRC).splitlines()))
        return ["行业\t端点\tSQL 条数\t各表条数"] + lines
    return read(keep).splitlines() if keep.exists() else ["行业\t端点\tSQL 条数\t各表条数"]


def render(rows, pages, meas):
    tsv = ["方法\t路径\tController#方法\tPocket 页面\t调用链（服务#方法 / Mapper.方法 → 表）\t交易库表\t其他模块端口\t实测 SQL（行业:条数）"]
    by_ep = {}
    for line in meas[1:]:
        c = line.split("\t")
        ep = re.sub(r"（.*?）", "", c[1])
        by_ep.setdefault(ep, []).append(f"{c[0]}:{c[2]}" + (re.search(r"（.*?）", c[1]).group(0) if "（" in c[1] else ""))
    for r in rows:
        key = r["verb"] + " " + re.sub(r"\{[^}]*\}", "{}", r["path"])
        r["pocket"] = sorted(pages.get(key, []))
        r["sql"] = by_ep.get(r["verb"] + " " + r["path"], [])
        tsv.append("\t".join([r["verb"], r["path"], r["ctl"], "；".join(r["pocket"]), " ▸ ".join(r["steps"]),
                              ", ".join(r["tables"]), ", ".join(r["ports"]), "；".join(r["sql"])]))
    tables = sorted({t for r in rows for t in r["tables"]})
    md = ["# 50 已完成链路 · S1 商品（API → 数据库）", "",
          "> 生成：`python3 backend/scripts/gen-done-chains.py`（直接解析源码；实测 SQL 来自 "
          "`GoodsReadIndustryFlowTest` 写出的 `shop-app/target/goods-read-sql.tsv`，跑过测试再生成会刷新）。",
          "> 明细：[chains.tsv](chains.tsv)（一端点一行，完整调用链）· [实测SQL.tsv](实测SQL.tsv)（三行业每次请求的 SQL 条数与各表条数）。",
          "> 上一层：[重构方案 §8](../40-重构方案.md) · 下一层：[理想表清单](../30-清理/理想表清单.md)。", "",
          "## 1 统计", "",
          f"- 已迁端点 **{len(rows)}** 个（商家端 {sum(r['path'].startswith('/biz') for r in rows)}、"
          f"运营端 {sum(r['path'].startswith('/ops') for r in rows)}、C 端 {sum(r['path'].startswith('/mp') for r in rows)}）；"
          f"Pocket 在用 {sum(bool(r['pocket']) for r in rows)} 个（全是零售页面）。",
          f"- 碰到的交易库表 **{len(tables)}** 张：{', '.join('`' + t + '`' for t in tables)}。",
          "- 每次请求的 SQL 含鉴权与门店上下文的固定开销（`mch_account`、`mch_entity`、`mch_store`、`cmt_pickup_point` 约 6 条），"
          "商品相关只占其余部分；列表一页 2 件与 5 件条数相同（测试断言）。",
          "- 条数随缓存冷热有 ±1 浮动（类目类型等进程内缓存是否已热），比较时看同一轮的数。", "",
          "## 2 端点一览", "",
          "| 端点 | Controller | Pocket 页面 | 交易库表 | 其他模块端口 | 实测 SQL |", "|---|---|---|---|---|---|"]
    for r in rows:
        md.append(f"| `{r['verb']} {r['path']}` | {r['ctl']} | {'；'.join(r['pocket']) or '—'} | "
                  f"{', '.join(r['tables']) or '—'} | {', '.join(r['ports']) or '—'} | {'；'.join(r['sql']) or '—'} |")
    md += ["", "## 3 调用链", ""]
    for r in rows:
        md.append(f"### `{r['verb']} {r['path']}`")
        md.append("")
        md.append(f"- {r['ctl']}")
        for s in r["steps"]:
            md.append(f"  - {s}")
        md.append("")
    return "\n".join(md) + "\n", "\n".join(tsv) + "\n", "\n".join(meas) + "\n"


def main():
    check = "--check" in sys.argv
    ix = Index()
    md, tsv, meas = render(endpoints(ix), pocket(), measured())
    files = {"README.md": md, "chains.tsv": tsv, "实测SQL.tsv": meas}
    stale = [n for n, c in files.items() if not (OUT / n).exists() or read(OUT / n) != c]
    if check:
        print("✗ 已完成链路清单过期：" + ", ".join(stale) if stale else "✓ 已完成链路清单是最新的")
        sys.exit(1 if stale else 0)
    OUT.mkdir(parents=True, exist_ok=True)
    for n, c in files.items():
        (OUT / n).write_text(c, encoding="utf-8")
    print(f"✓ 写出 {OUT.relative_to(ROOT)}（{len(tsv.splitlines()) - 1} 个端点）")


if __name__ == "__main__":
    main()
