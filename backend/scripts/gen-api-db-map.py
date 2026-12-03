#!/usr/bin/env python3
"""API → 数据库 全量映射（方法级）。

对 backend 与 backend-plugins 全部控制器的每个端点，按方法追踪：
  端点 → Controller#方法 → 服务方法（含同类辅助方法，递归）→ Mapper 方法 → 表
并标注 Mapper 种类（生成 = shop-store-mybatis 的 store 包；旧 = 其余实体 Mapper；手写 SQL = 方法上有 @Select/@Update…）
与表归属（设计 = n_trade_full 的 69 张设计表；其余按 Mapper 句柄判库）。

输出 docs/technical/交易开发清单/60-API到数据库/：
  README.md        统计 + 渐进式披露入口
  endpoints.tsv    一端点一行：端、路径、Controller#方法、Mapper（种类）、表、未解析的端口
  tables.tsv       一表一行：归属、新 / 旧 / 手写 Mapper、触达端点数、使用的服务类
  legacy.tsv       旧商品实体 / 旧 ProductMappers 的使用清单（删除旧实体的工作单）
用法：python3 backend/scripts/gen-api-db-map.py [--check]
"""
import re
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BACK = ROOT / "backend"
OUT = ROOT / "docs/technical/交易开发清单/60-API到数据库"
DDL = ROOT / "docs/technical/design/schema/ddl/05-n_trade.sql"

MAPPING = re.compile(r'@(?:[\w.]+\.)?(Get|Post|Put|Delete|Patch)Mapping\b(\s*\(([^()]*)\))?')


def path_exprs(args):
    """注解参数 → 路径表达式列表（字面量、常量、拼接都原样留着，交给 const_value 求值）。"""
    args = args or ""
    named = re.search(r'\b(?:value|path)\s*=\s*(\{[^}]*\}|[^,]+)', args)
    part = named.group(1) if named else ("" if re.match(r'\s*\w+\s*=', args) else args)
    part = part.strip()
    if part.startswith("{"):
        return [p.strip() for p in part.strip("{}").split(",") if p.strip()] or [""]
    return [part] if part else [""]


def const_value(expr, src, ix, depth=0):
    """把 "a" + Foo.BAR + "/x" 这类常量表达式求成字符串；求不出返回 None。"""
    out = ""
    for term in re.split(r"\s*\+\s*", expr.strip()):
        if not term:
            continue
        lit = re.fullmatch(r'"([^"]*)"', term)
        if lit:
            out += lit.group(1)
            continue
        ref = re.fullmatch(r"(?:([\w.]+)\.)?([A-Z_][A-Z0-9_]*)", term)
        if not ref or depth > 5:
            return None
        owner = ref.group(1).split(".")[-1] if ref.group(1) else None
        where = ix.cls.get(owner, (None, ""))[1] if owner else src
        d = re.search(r"\b" + ref.group(2) + r"\s*=\s*([^;]+);", where or "")
        v = const_value(d.group(1), where, ix, depth + 1) if d else None
        if v is None:
            return None
        out += v
    return out


def mappings(src, ix):
    """方法级映射：(动词, 子路径, 注解结束位置)。不带路径（全在类上）记为空串；多路径各出一行；求不出的常量跳过。"""
    for m in MAPPING.finditer(src):
        for e in path_exprs(m.group(3)):
            p = const_value(e, src, ix) if e else ""
            if p is not None:
                yield m.group(1), p, m.end()
CLASS_MAPPING = re.compile(r'@(?:[\w.]+\.)?RequestMapping\(\s*(?:value\s*=\s*|path\s*=\s*)?"([^"]*)"')
FIELD = re.compile(r'(?:private|protected|public)?\s*(?:final\s+)?((?:[a-z]\w*\.)*[A-Z]\w*(?:\.[A-Z]\w*)*)(?:<[^>;=]*>)?\s+(\w+)\s*[;,)]')
SQL_ANN = re.compile(r'@(Select|Update|Insert|Delete)\(\s*(?:value\s*=\s*)?((?:"""[\s\S]*?"""|"(?:\\.|[^"\\])*"(?:\s*\+\s*"(?:\\.|[^"\\])*")*))')
TABLE_IN_SQL = re.compile(r'(?i)\b(?:from|join|into|update)\s+`?([a-z][a-z0-9_]*)`?')
TRADE_HANDLES = {"ProductTableMapper", "TradeTableMapper", "TradeSqlMapper"}
HANDLE_DB = {"ProductTableMapper": "门店交易库", "TradeTableMapper": "门店交易库", "TradeSqlMapper": "门店交易库",
             "PlatformTableMapper": "平台基础库", "PlatformSqlMapper": "平台基础库", "CommonTableMapper": "基础能力库",
             "MemberMarketingTableMapper": "会员营销库", "BaseMapper": "主库"}
METHOD_HEAD = re.compile(r"(?m)^[ \t]+(?:(?:public|private|protected|static|final|default|synchronized)[ \t]+)*"
                         r"([\w<>\[\],.?]+)(?:[ \t]*<[^>\n]*>)?[ \t]+(\w+)[ \t]*\(")
# 「类型」位置是这些关键字的是语句不是方法头：`return noScope(() -> {` 曾被当成 noScope 的又一个重载，
# 于是一个 Controller 所有端点的 lambda 体都并进了 noScope，每个端点都带上了全部端点的表
NOT_A_TYPE = {"return", "new", "throw", "else", "yield", "case", "assert", "await", "do", "try"}
SKIP_TYPES = {"String", "List", "Map", "Set", "Long", "Integer", "Boolean", "Object", "Optional", "Collection"}


def read(p):
    return Path(p).read_text(encoding="utf-8", errors="ignore")


def strip_comments(src):
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"(?m)//[^\n]*", "", src)


def body_at(src, start):
    i = src.find("{", start)
    if i < 0:
        return ""
    depth = 0
    for j in range(i, len(src)):
        c = src[j]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return src[i:j + 1]
    return src[i:]


def methods(src):
    """方法名 → [方法体]（含重载）"""
    out = defaultdict(list)
    for m in METHOD_HEAD.finditer(src):
        name = m.group(2)
        if m.group(1) in NOT_A_TYPE or name in ("if", "for", "while", "switch", "catch", "return", "new", "else"):
            continue
        close = src.find(")", m.end())
        semi, brace = src.find(";", close), src.find("{", close)
        if brace < 0 or (0 <= semi < brace):
            continue
        out[name].append(body_at(src, close))
    return out


def fields(src):
    """字段名 → 声明的类型文本（保留限定名，Mapper 解析要用）"""
    out = {}
    for m in FIELD.finditer(src):
        t, n = m.group(1), m.group(2)
        if n not in out and t.split(".")[-1] not in SKIP_TYPES:
            out[n] = t
    return out


class Index:
    def __init__(self):
        # 主后端在前（同名类以主后端为准），行业插件在后；路径相对仓库根
        files = [f for root in ("backend", "backend-plugins")
                 for f in subprocess.check_output(["git", "ls-files", "--", root + "/*.java"], cwd=ROOT).decode().split()
                 if "/src/main/java/" in f]
        self._parsed = {}
        self.cls = {}      # 简名 → (相对路径, 去注释源码)；同名取第一个（够用：同名类罕见且多在不同端）
        self.raw = {}
        self.controllers = []   # (文件, 类名, 源码)：按文件列，插件里与主后端同名的控制器也不丢
        for f in files:
            raw = read(ROOT / f)
            src = strip_comments(raw)
            if "@RestController" in src or "@Controller" in src:
                self.controllers.append((f, Path(f).stem, src))
            for m in re.finditer(r"\b(?:class|interface|record|enum)\s+(\w+)", src):
                self.cls.setdefault(m.group(1), (f, src))
                self.raw.setdefault(m.group(1), raw)
        self.impl = {}
        for name, (f, src) in self.cls.items():
            m = re.search(r"class\s+" + name + r"\b[^{]*?\bimplements\s+([\w\s,.<>]+?)\{", src)
            if m:
                for itf in re.split(r"\s*,\s*", m.group(1).strip()):
                    self.impl.setdefault(itf.split("<")[0].split(".")[-1].strip(), name)
        self.entity_table = {}
        for name, (f, src) in self.cls.items():
            t = re.search(r'@TableName\(\s*(?:value\s*=\s*)?"([^"]+)"', src)
            if t:
                self.entity_table[name] = t.group(1)
        self.mappers = {}  # 「外层.接口」或「接口」 → dict(kind, handle, table, sql: {方法: [表]})
        self.imports = {}  # 文件 → {简名: 全限定名}
        for f in files:
            raw = read(ROOT / f)
            self.imports[f] = {i.split(".")[-1]: i for i in re.findall(r"(?m)^import\s+([\w.]+);", raw)}
        mapper_files = defaultdict(list)
        for f in files:
            if "Mapper" in f:
                mapper_files[f].append(f)
        for f in mapper_files:
            raw = read(ROOT / f)
            src = strip_comments(raw)
            pkg = (re.search(r"(?m)^package\s+([\w.]+);", raw) or [None, ""])[1]
            outer = Path(f).stem
            for m in re.finditer(r"interface\s+(\w+)\s+extends\s+([\w.]+)(?:<\s*([\w.]+)\s*>)?", src):
                self._index_mapper(f, raw, pkg, outer, m)

    def _index_mapper(self, f, raw, pkg, outer, m):
        name, handle = m.group(1), m.group(2).split(".")[-1]
        if not (handle in HANDLE_DB or handle.endswith("Mapper")):
            return
        ent = (m.group(3) or "").split(".")[-1]
        body = body_at(raw, raw.find("interface " + name))
        sql = {}
        for a in SQL_ANN.finditer(body):
            after = body[a.end():a.end() + 400]
            mm = re.search(r"\b(\w+)\s*\(", re.sub(r"@\w+(\([^)]*\))?", "", after))
            if mm:
                sql.setdefault(mm.group(1), sorted({t.lower() for t in TABLE_IN_SQL.findall(a.group(2))}))
        info = {"kind": "生成" if "/shop/store/mapper/" in f else "旧", "handle": handle,
                "table": self.entity_table.get(ent, ""), "sql": sql, "file": f}
        fqn = pkg + "." + (name if name == outer else outer + "." + name)
        self.mappers[fqn] = info

    def mapper_of(self, f, type_text):
        """字段声明的类型 → Mapper 信息；按全限定名、外层.接口、import、同包依次解析"""
        t = type_text
        if t in self.mappers:
            return self.mappers[t]
        parts = t.split(".")
        imps = self.imports.get(f, {})
        if len(parts) >= 2:
            head = imps.get(parts[0])
            cand = (head + "." + ".".join(parts[1:])) if head else None
            if cand in self.mappers:
                return self.mappers[cand]
            tail = ".".join(parts[-2:])
            hits = [v for k, v in self.mappers.items() if k.endswith("." + tail)]
            return hits[0] if len(hits) == 1 else None
        full = imps.get(t)
        if full in self.mappers:
            return self.mappers[full]
        pkg = ".".join(f.split("/src/main/java/")[-1].split("/")[:-1])
        same = [v for k, v in self.mappers.items() if k.endswith("." + t) and k.startswith(pkg)]
        if same:
            return same[0]
        hits = [v for k, v in self.mappers.items() if k.endswith("." + t)]
        return hits[0] if len(hits) == 1 else None

    def resolve(self, t):
        return self.impl.get(t, t)

    def parsed(self, cls, src=None):
        """(fields, methods) 按类缓存；传 src 时按那份源码解析（同名控制器）"""
        key = cls if src is None else (cls, id(src))
        if key not in self._parsed:
            src = self.cls[cls][1] if src is None else src
            self._parsed[key] = (fields(src), methods(src))
        return self._parsed[key]


class Tracer:
    def __init__(self, ix):
        self.ix = ix
        self.memo = {}

    def trace(self, cls, method, stack=()):
        """返回 (mapper 调用集合 {(mapper, 方法, 种类, 表)}, 端口集合)"""
        key = cls + "#" + method
        if key in self.memo:
            return self.memo[key]
        if key in stack or len(stack) > 8 or cls not in self.ix.cls:
            return set(), set()
        flds, meths = self.ix.parsed(cls)
        f = self.ix.cls[cls][0]
        calls, ports = set(), set()
        for body in meths.get(method, []):
            for m in re.finditer(r"\b(\w+)\.(\w+)\(", body):
                fld, call = m.group(1), m.group(2)
                tt = flds.get(fld)
                if not tt:
                    continue
                t = tt.split(".")[-1]
                mp = self.ix.mapper_of(f, tt) if t.endswith("Mapper") else None
                if mp:
                    tables = mp["sql"].get(call) or ([mp["table"]] if mp["table"] else [])
                    kind = "手写" if call in mp["sql"] else mp["kind"]
                    for tb in tables or ["?"]:
                        calls.add((t, call, kind, tb, mp["handle"]))
                    continue
                target = self.ix.resolve(t)
                if target in self.ix.cls and target != cls:
                    c2, p2 = self.trace(target, call, stack + (key,))
                    calls |= c2
                    ports |= p2
                elif t.endswith(("Port", "Facade", "Client")):
                    ports.add(t + "." + call)
            for m in re.finditer(r"(?<![.\w])(\w+)\(", body):
                h = m.group(1)
                if h in meths and h != method:
                    c2, p2 = self.trace(cls, h, stack + (key,))
                    calls |= c2
                    ports |= p2
        self.memo[key] = (calls, ports)
        return calls, ports


def end_of(path):
    seg = path.strip("/").split("/")[0] if path else ""
    return {"biz": "B端", "ops": "运营端", "mp": "C端", "internal": "内部", "callback": "回调"}.get(seg, seg or "?")


def endpoints(ix, tr):
    rows = []
    for f, name, src in sorted(ix.controllers, key=lambda c: (c[1], c[0])):
        if not re.search(r"\bclass\s+" + name + r"\b", src):
            continue
        head_src = src[:src.find("class " + name)] if ("class " + name) in src else src
        cm = re.search(r'@(?:[\w.]+\.)?RequestMapping\(([^()]*)\)', head_src)
        prefix = const_value(path_exprs(cm.group(1))[0], src, ix) if cm else ""
        if prefix is None:
            continue
        flds, meths = ix.parsed(name, src)
        for verb, sub, at in mappings(src, ix):
            head = src[at:at + 800]
            nm = re.search(r"\b(?:public|protected)\s+[\w<>\[\],.? ]+\s+(\w+)\s*\(", head)
            if not nm:
                continue
            path = (prefix.rstrip("/") + ("/" + sub.lstrip("/") if sub else "")) if prefix else sub
            if not path.startswith("/"):
                continue
            calls, ports = set(), set()
            body = body_at(src, at + nm.end())
            bodies = [body] + [b for h in re.findall(r"(?<![.\w])(\w+)\(", body) if h in meths for b in meths[h]]
            for b in bodies:
                for fld, call in re.findall(r"\b(\w+)\.(\w+)\(", b):
                    tt = flds.get(fld)
                    if not tt:
                        continue
                    t = tt.split(".")[-1]
                    mp = ix.mapper_of(f, tt) if t.endswith("Mapper") else None
                    if mp:
                        for tb in (mp["sql"].get(call) or [mp["table"] or "?"]):
                            calls.add((t, call, "手写" if call in mp["sql"] else mp["kind"], tb, mp["handle"]))
                        continue
                    target = ix.resolve(t)
                    if target in ix.cls:
                        c2, p2 = tr.trace(target, call)
                        calls |= c2
                        ports |= p2
                    elif t.endswith(("Port", "Facade")):
                        ports.add(t + "." + call)
            rows.append({"end": end_of(path), "verb": verb.upper(), "path": path, "ctl": name + "#" + nm.group(1),
                         "file": f, "calls": calls, "ports": ports})
    return rows


def design_tables():
    return set(re.findall(r"CREATE TABLE `(\w+)`", read(DDL))) if DDL.exists() else set()


def owner(table, handle, design):
    if table in design:
        return "设计（n_trade_full）"
    return HANDLE_DB.get(handle, handle) + "（旧表）" if handle in HANDLE_DB else "其他"


def legacy_usage(ix):
    """旧商品实体与旧 ProductMappers 的使用者（生产代码）"""
    ent_dir = BACK / "shop-core/src/main/java/ai/neargo/shop/product/entity"
    ents = sorted(p.stem for p in ent_dir.glob("*.java")) if ent_dir.exists() else []
    pm = BACK / "shop-core/src/main/java/ai/neargo/shop/product/mapper/ProductMappers.java"
    mappers = re.findall(r"interface (\w+Mapper)", read(pm)) if pm.exists() else []
    users = defaultdict(set)
    for name, (f, src) in ix.cls.items():
        if "/product/entity/" in f or f.endswith("ProductMappers.java"):
            continue
        raw = ix.raw[name]
        star = "import ai.neargo.shop.product.entity.*;" in raw
        for e in ents:
            if re.search(r"product\.entity\." + e + r"\b", raw) or (star and re.search(r"\b" + e + r"\b", src)):
                users["实体 " + e].add(f)
        imp_pm = re.search(r"import ai\.neargo\.shop\.product\.mapper\.ProductMappers", raw)
        for mp in mappers:
            if re.search(r"ProductMappers\." + mp + r"\b", raw) or (imp_pm and re.search(r"\b" + mp + r"\b", src)):
                users["Mapper " + mp].add(f)
    # 退役表（不在门店交易库设计里）的旧类型挪到 product.legacy，随 C4 整包删除；照样列出使用者，不让搬家把它们藏起来
    leg_dir = BACK / "shop-core/src/main/java/ai/neargo/shop/product/legacy"
    leg_types = []
    for p in sorted(leg_dir.glob("*.java")) if leg_dir.exists() else []:
        if p.stem == "package-info":
            continue
        txt = read(p)
        inner = [m for m in re.findall(r"interface (\w+Mapper)", txt) if m != p.stem]
        leg_types += [("退役 Mapper " + m, p.stem + r"\." + m) for m in inner] if inner else [
            (("退役 Mapper " if p.stem.endswith("Mapper") else "退役实体 ") + p.stem, r"legacy\." + p.stem)]
    for name, (f, src) in ix.cls.items():
        if "/product/legacy/" in f:
            continue
        raw = ix.raw[name]
        for label, pat in leg_types:
            if re.search(pat + r"\b", raw):
                users[label].add(f)
    return users


def render(rows, ix, design, users):
    by_table = defaultdict(lambda: {"kinds": set(), "eps": set(), "services": set(), "handle": ""})
    ep_tsv = ["端\t方法\t路径\tController#方法\t触达表\t新 Mapper\t旧 Mapper（门店交易库）\t旧 Mapper（别库）\t手写 SQL\t端口（未展开）"]
    stat = defaultdict(int)
    for r in sorted(rows, key=lambda r: (r["end"], r["path"], r["verb"])):
        tables = sorted({c[3] for c in r["calls"] if c[3] != "?"})
        new = sorted({f"{c[0]}.{c[1]}" for c in r["calls"] if c[2] == "生成"})
        old = sorted({f"{c[0]}.{c[1]}" for c in r["calls"] if c[2] == "旧" and c[4] in TRADE_HANDLES})
        other = sorted({f"{c[0]}.{c[1]}" for c in r["calls"] if c[2] == "旧" and c[4] not in TRADE_HANDLES})
        trade = any(c[4] in TRADE_HANDLES for c in r["calls"])
        hand = sorted({f"{c[0]}.{c[1]}" for c in r["calls"] if c[2] == "手写"})
        for c in sorted(r["calls"], key=lambda c: tuple(map(str, c))):  # 集合无序：同一张表挂两个句柄时取哪个要固定
            if c[3] == "?":
                continue
            t = by_table[c[3]]
            t["kinds"].add(c[2])
            t["eps"].add(r["verb"] + " " + r["path"])
            t["services"].add(c[0])
            t["handle"] = t["handle"] or c[4]
        stat["端点"] += 1
        stat["触达库表的端点"] += bool(tables)
        stat["触达门店交易库"] += trade
        stat["交易库全走新 Mapper"] += trade and not old
        stat["交易库仍有旧 Mapper"] += bool(old)
        ep_tsv.append("\t".join([r["end"], r["verb"], r["path"], r["ctl"], ", ".join(tables), ", ".join(new),
                                 ", ".join(old), ", ".join(other), ", ".join(hand), ", ".join(sorted(r["ports"]))]))
    tb_tsv = ["表\t归属\t新 Mapper\t旧 Mapper\t手写 SQL\t触达端点数\tMapper"]
    for tb in sorted(by_table):
        t = by_table[tb]
        tb_tsv.append("\t".join([tb, owner(tb, t["handle"], design), "是" if "生成" in t["kinds"] else "",
                                 "是" if "旧" in t["kinds"] else "", "是" if "手写" in t["kinds"] else "",
                                 str(len(t["eps"])), ", ".join(sorted(t["services"]))]))
    lg_tsv = ["旧类型\t生产使用类数\t使用类"]
    for k in sorted(users, key=lambda k: (-len(users[k]), k)):
        lg_tsv.append("\t".join([k, str(len(users[k])), ", ".join(sorted(Path(f).stem for f in users[k]))]))
    design_hit = sorted(t for t in by_table if t in design)
    md = ["# 60 API → 数据库（全量，方法级）", "",
          "> 生成：`python3 backend/scripts/gen-api-db-map.py`（直接解析源码，不依赖其他清单）。",
          "> 明细：[endpoints.tsv](endpoints.tsv)（一端点一行）· [tables.tsv](tables.tsv)（一表一行）· "
          "[legacy.tsv](legacy.tsv)（旧商品实体 / 旧 Mapper 的使用者，删除旧实体的工作单）。",
          "> 已迁入口的逐方法调用链与实测 SQL 见 [50-已完成链路](../50-已完成链路/README.md)；理想终态见 [理想表清单](../30-清理/理想表清单.md)。", "",
          "## 1 统计", "",
          f"- 端点 **{stat['端点']}** 个，触达库表 **{stat['触达库表的端点']}** 个；触达门店交易库 **{stat['触达门店交易库']}** 个，"
          f"其中交易库表全走生成 Mapper **{stat['交易库全走新 Mapper']}** 个、仍有旧 Mapper **{stat['交易库仍有旧 Mapper']}** 个。"
          "（读别库——商户、评价、账号等——经端口走各库自己的 Mapper，不算「旧」。）",
          f"- 被触达的表 **{len(by_table)}** 张；其中设计表（n_trade_full）**{len(design_hit)}** / {len(design)} 张。",
          f"- 旧商品实体 / 旧 `ProductMappers` 仍有生产使用者的类型 **{len(users)}** 个（[legacy.tsv](legacy.tsv)）。",
          "- 判定口径：Mapper 定义在 `shop-store-mybatis` 的 `store` 包 = 生成；方法上带 `@Select/@Update/...` = 手写 SQL；其余实体 Mapper = 旧。"
          "调用经端口（Port/Facade）跨模块的只记端口名，不再展开。", "",
          "## 2 按端统计", "", "| 端 | 端点 | 触达门店交易库 | 交易库全走新 Mapper | 交易库仍有旧 Mapper |", "|---|---:|---:|---:|---:|"]
    per = defaultdict(lambda: [0, 0, 0, 0])
    for r in rows:
        p = per[r["end"]]
        p[0] += 1
        tr = any(c[4] in TRADE_HANDLES for c in r["calls"])
        od = any(c[2] == "旧" and c[4] in TRADE_HANDLES for c in r["calls"])
        p[1] += tr
        p[2] += tr and not od
        p[3] += od
    for e in sorted(per, key=lambda e: -per[e][0]):
        md.append(f"| {e} | {per[e][0]} | {per[e][1]} | {per[e][2]} | {per[e][3]} |")
    md += ["", "## 3 设计表的接入情况", "", "| 设计表 | 新 Mapper | 旧 Mapper | 触达端点 |", "|---|---|---|---:|"]
    for tb in sorted(design):
        t = by_table.get(tb)
        md.append(f"| `{tb}` | {'✓' if t and '生成' in t['kinds'] else ''} | {'✓' if t and '旧' in t['kinds'] else ''} | "
                  f"{len(t['eps']) if t else 0} |")
    md += ["", "## 4 旧商品实体 / Mapper 的使用者（前 20）", "", "| 旧类型 | 生产使用类数 |", "|---|---:|"]
    for k in sorted(users, key=lambda k: (-len(users[k]), k))[:20]:
        md.append(f"| {k} | {len(users[k])} |")
    return "\n".join(md) + "\n", "\n".join(ep_tsv) + "\n", "\n".join(tb_tsv) + "\n", "\n".join(lg_tsv) + "\n"


def main():
    ix = Index()
    rows = endpoints(ix, Tracer(ix))
    md, ep, tb, lg = render(rows, ix, design_tables(), legacy_usage(ix))
    files = {"README.md": md, "endpoints.tsv": ep, "tables.tsv": tb, "legacy.tsv": lg}
    if "--check" in sys.argv:
        stale = [n for n, c in files.items() if not (OUT / n).exists() or (OUT / n).read_text(encoding="utf-8") != c]
        print("✗ 过期：" + ", ".join(stale) if stale else "✓ 最新")
        sys.exit(1 if stale else 0)
    OUT.mkdir(parents=True, exist_ok=True)
    for n, c in files.items():
        (OUT / n).write_text(c, encoding="utf-8")
    print(f"✓ 写出 {OUT.relative_to(ROOT)}：端点 {len(ep.splitlines()) - 1}，表 {len(tb.splitlines()) - 1}，旧类型 {len(lg.splitlines()) - 1}")


if __name__ == "__main__":
    main()
