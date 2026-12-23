#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""泛零售盘点（底表）：从代码里抽出商品域、订单域的表、接口、状态字段、端口。

依据 docs/technical/泛零售-重整方案.md §6 第 1 步。只出事实，不写结论。

输入（只读）
  backend/、backend-plugins/ 的 Java 主源码（git ls-files，不含测试）
  docs/technical/design/schema/ddl/*.sql                    现行设计 DDL
  docs/technical/design/schema/ddl-target/*.sql             库表目标形态
  backend/shop-core/src/main/resources/db/n_trade/*.sql     门店交易库模块迁移
  docs/technical/交易开发清单/60-API到数据库/{endpoints,tables}.tsv   全量端点与触达表（gen-api-db-map.py 生成）
  docs/technical/API清单/endpoints.tsv                      端点的业务模块（gen-api-catalog.py 生成）
  backend/shop-gateway/src/main/resources/gateway/biz-p0-legacy.tsv   网关旧策略表（方法 + 路径 + 处理器 → 权限式）

输出 docs/technical/泛零售-盘点/
  表.tsv  接口.tsv  状态.tsv  端口.tsv  README.md

用法
  python3 backend/scripts/gen-general-retail-inventory.py            重出（README 的状态行沿用原来的）
  python3 backend/scripts/gen-general-retail-inventory.py --stamp    重出，并把状态行改成今天与当前提交
  python3 backend/scripts/gen-general-retail-inventory.py --check    只比对，产物与现状一致退出 0
"""
import csv
import datetime
import io
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs/technical/泛零售-盘点"
DDL_DIR = ROOT / "docs/technical/design/schema/ddl"
TARGET_DIR = ROOT / "docs/technical/design/schema/ddl-target"
MIGRATION_DIR = ROOT / "backend/shop-core/src/main/resources/db/n_trade"
API_DB = ROOT / "docs/technical/交易开发清单/60-API到数据库"
API_CATALOG = ROOT / "docs/technical/API清单/endpoints.tsv"
LEGACY_POLICY = ROOT / "backend/shop-gateway/src/main/resources/gateway/biz-p0-legacy.tsv"
SPI = "backend/shop-base/src/main/java/ai/neargo/shop/spi"

GOODS, ORDER, UNASSIGNED = "商品域", "订单域", "（未归）"
PREFIX_DOMAIN = {"prd": GOODS, "ord": ORDER}
# 控制器、实体所在包 → 域（ai.neargo.shop.<包>）
PACKAGE_DOMAIN = {"product": GOODS, "trade": ORDER}
# 实体在这些包里、表前缀又不是 prd_/ord_ 的，列进表清单并标存疑
RELATED_PACKAGES = ("product", "trade", "fulfillment")
# 两域都没定下来时，按 API 清单的业务模块归（最弱的依据）
MODULE_DOMAIN = {"商品": GOODS, "规格与类目": GOODS, "订单": ORDER, "售后退款": ORDER}
# spi 子包 → 域；store、fulfillment 不在「商品、订单」两个子包里，备注里说明
SPI_PACKAGES = {"product": GOODS, "trade": ORDER, "store": GOODS, "fulfillment": ORDER}
SPI_NOTE = {"store": "spi.store 子包：门店商品快照，按内容放在商品域",
            "fulfillment": "spi.fulfillment 子包：运费、取件、团购取货，按「交付」放在订单域"}

# 按表名判存疑：(正则, 原因)。原因只写事实与方案里的出处，不下结论
DOUBT_BY_NAME = [
    (r"^prd_(stock_|store_stock_)", "表名是库存；方案 §2 库存只画边界"),
    (r"^prd_topic", "专题表；方案 §2 的商品域起点清单没有列它"),
    (r"^ord_invoice_", "表名是开票；方案 §2 发票只到「提出申请、记下事实」"),
    (r"^ord_(pricing_|store_pricing_|manual_price_policy)",
     "计价与改价的配置；方案 §3.1 把定价列在商品域能力组，表前缀是 ord_"),
    (r"^ord_(visit|execution$|manual_service_admission$)", "到店单与执行；方案 §2 行业执行环节经端口接入，是否在内待定"),
    (r"^ord_business_day$", "营业日；零售日结与餐饮切日共用（CashShiftCodes 的注释）"),
    (r"^ord_(payment_redemption_item|card_sale_snapshot)$", "卡与权益的售卖、核销；方案 §7 第 2 问：卖出之后的核销留给权益"),
]
DOUBT_BY_PACKAGE = [
    (".legacy", "实体在 legacy 包"),
    ("trade.entitlement", "实体在 trade.entitlement 包（权益、券、卡的使用）；方案 §2 会员与营销只画边界"),
    ("product.review", "实体在 product.review 包（评价）"),
    ("product.topic", "实体在 product.topic 包（专题）"),
]

STATUS_NAME = re.compile(r"(^|_)(status|state|stage|phase)$")
STATUS_LABEL = re.compile(r"状态|阶段")
# 没有点名时，只拿枚举和名字像取值表的类去按取值对；服务类里零散的常量不算
VALUE_HOLDER = re.compile(r"(Status|Statuses|State|States|Stage|Stages|Phase|Codes|Values)$")
VALUE_TOKEN = re.compile(r"(?<![A-Za-z0-9_.])[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*(?![A-Za-z0-9_])")
NOT_A_VALUE = {"SKU", "SPU", "POS", "ID", "JSON", "UTC", "SHA", "API", "DDL", "SQL", "MQ", "URL", "NULL",
               "DEFAULT", "PIN", "OTP", "QR", "KDS", "TDD", "PRD", "ADR", "RTL", "APP", "CAS", "IN", "OR", "AND"}

ENTITY_FIELD = re.compile(r"^\s*private\s+(?!static\b)(?:final\s+)?([\w<>,.\[\]? ]+?)\s+(\w+)\s*(?:=[^;]*)?;")
TYPE_DECL = re.compile(r"\b(class|interface|enum|record)\s+(\w+)\b[^;{}]*\{")
STRING_CONST = re.compile(r'static\s+final\s+String\s+(\w+)\s*=\s*"([^"\\]*)"\s*;')
MAPPING = re.compile(r"@(?:[\w.]+\.)?(Get|Post|Put|Delete|Patch|Request)Mapping\b")
METHOD_HEAD = re.compile(r"\b(?:public|protected)\s+[\w<>\[\],.? ]+\s+(\w+)\s*\(")


# ───────────────────────── 读源码 ─────────────────────────

def read(path):
    return Path(path).read_text(encoding="utf-8", errors="replace")


def blank(match):
    return re.sub(r"[^\n]", " ", match.group(0))


def strip_comments(src):
    """注释换成等长空白，位置不变。"""
    return re.sub(r'/\*[\s\S]*?\*/|//[^\n]*|("(?:\\.|[^"\\\n])*")', lambda m: m.group(1) or blank(m), src)


def mask_strings(src):
    """字符串内容换成等长空白（留引号），大括号配对时用。"""
    return re.sub(r'"(?:\\.|[^"\\\n])*"', lambda m: '"' + " " * (len(m.group(0)) - 2) + '"', src)


def body_end(masked, open_at):
    depth = 0
    for i in range(open_at, len(masked)):
        c = masked[i]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i
    return len(masked)


class Source:
    """一个 Java 主源码文件，按需解析。"""

    def __init__(self, rel):
        self.rel = rel
        self.raw = read(ROOT / rel)
        self.code = strip_comments(self.raw)
        self._masked = None
        self._types = None
        m = re.search(r"^\s*package\s+([\w.]+)\s*;", self.code, re.M)
        self.package = m.group(1) if m else ""
        parts = rel.split("/")
        self.plugin = parts[1] if parts[0] == "backend-plugins" else ""
        self.module = parts[1]
        self.idents = set(re.findall(r"\b[A-Z]\w*\b", self.code))

    @property
    def masked(self):
        if self._masked is None:
            self._masked = mask_strings(self.code)
        return self._masked

    @property
    def shop_package(self):
        """ai.neargo.shop. 之后的包路径，如 trade.api.biz。"""
        return self.package.split("ai.neargo.shop.", 1)[1] if "ai.neargo.shop." in self.package else self.package

    @property
    def types(self):
        """[(名, 种类, 起, 止, 深度)]，含嵌套类型。"""
        if self._types is None:
            found = []
            for m in TYPE_DECL.finditer(self.masked):
                open_at = m.end() - 1
                found.append([m.group(2), m.group(1), m.start(), body_end(self.masked, open_at), open_at])
            self._types = found
        return self._types

    def innermost(self, pos):
        best = None
        for t in self.types:
            if t[2] <= pos <= t[3] and (best is None or t[2] > best[2]):
                best = t
        return best

    def value_sets(self):
        """{类型名: [取值…]}：枚举常量名（带字符串参数的另加参数值），以及 static final String 常量的值。"""
        out = defaultdict(list)
        for name, kind, start, end, open_at in self.types:
            if kind != "enum":
                continue
            body = self.masked[open_at + 1:end]
            raw_body = self.code[open_at + 1:end]
            depth, piece_start, stop = 0, 0, len(body)
            pieces = []
            for i, c in enumerate(body):
                if c in "({":
                    depth += 1
                elif c in ")}":
                    depth -= 1
                elif c == "," and depth == 0:
                    pieces.append((piece_start, i))
                    piece_start = i + 1
                elif c == ";" and depth == 0:
                    stop = i
                    break
            pieces.append((piece_start, stop))
            for a, b in pieces:
                m = re.match(r"\s*(?:@\w+(?:\([^)]*\))?\s*)*([A-Z][A-Z0-9_]*)\s*(\(|\{|$)", body[a:b])
                if not m:
                    continue
                out[name].append(m.group(1))
                lit = re.match(r'\s*(?:@\w+(?:\([^)]*\))?\s*)*[A-Z][A-Z0-9_]*\s*\(\s*"([^"\\]*)"', raw_body[a:b])
                if lit and lit.group(1) and lit.group(1) != m.group(1):
                    out[name].append(lit.group(1))
        for m in STRING_CONST.finditer(self.code):
            owner = self.innermost(m.start())
            if owner and m.group(2):
                out[owner[0]].append(m.group(2))
        return {k: list(dict.fromkeys(v)) for k, v in out.items() if v}


def load_sources():
    files = []
    for root in ("backend", "backend-plugins"):
        listed = subprocess.check_output(["git", "ls-files", "--", root + "/*.java"], cwd=ROOT).decode().split("\n")
        files += [f for f in listed if "/src/main/java/" in f and (ROOT / f).exists()]
    return [Source(f) for f in sorted(files)]


# ───────────────────────── DDL ─────────────────────────

CREATE = re.compile(r"CREATE TABLE (?:IF NOT EXISTS )?`?(\w+)`?\s*\(\n([\s\S]*?)\n\)([^;]*);")
COLUMN = re.compile(r"^\s*`(\w+)`\s+(\w+)(.*)$")
COMMENT = re.compile(r"COMMENT\s*=?\s*'((?:[^'\\]|\\.|'')*)'")


def parse_ddl(path):
    """{表: {"file", "comment", "columns": [(列, 类型, 注释)]}}"""
    tables = {}
    for m in CREATE.finditer(read(path)):
        cols = []
        for line in m.group(2).split("\n"):
            c = COLUMN.match(line)
            if c:
                cm = COMMENT.search(c.group(3))
                cols.append((c.group(1), c.group(2).lower(), cm.group(1) if cm else ""))
        tm = COMMENT.search(m.group(3))
        tables[m.group(1)] = {"file": Path(path).name, "comment": tm.group(1) if tm else "", "columns": cols}
    return tables


def parse_ddl_dir(directory):
    tables = {}
    for f in sorted(Path(directory).glob("*.sql")):
        for name, t in parse_ddl(f).items():
            tables.setdefault(name, t)
    return tables


def parse_migrations():
    """模块迁移里 V2 起新建的表（V1 是设计 DDL 的基线，不重复算）。"""
    tables = {}
    for f in sorted(MIGRATION_DIR.glob("V*.sql"), key=lambda p: int(re.match(r"V(\d+)", p.name).group(1))):
        if f.name.startswith("V1__"):
            continue
        tables.update(parse_ddl(f))
    return tables


# ───────────────────────── 实体 ─────────────────────────

def snake(name):
    return re.sub(r"(?<=[a-z0-9])([A-Z])", r"_\1", name).lower()


def entity_fields(src):
    """[(字段, 列名, 紧挨着的注释)]，不含 static 与 exist=false 的字段。"""
    fields, comment, annotations, in_block = [], [], [], False
    for line in src.raw.split("\n"):
        s = line.strip()
        if in_block:
            comment.append(s)
            in_block = "*/" not in s
            continue
        if s.startswith("/*"):
            comment = [s]
            in_block = "*/" not in s
            continue
        if s.startswith("//"):
            comment.append(s)
            continue
        if s.startswith("@"):
            annotations.append(s)
            continue
        m = ENTITY_FIELD.match(line)
        if m and not any("exist" in a and "false" in a for a in annotations):
            text = re.sub(r"\s+", " ", " ".join(
                re.sub(r"^/\*+\s*|\s*\*/$|^\*+/?\s?|^//+\s?", "", c) for c in comment)).strip()
            fields.append((m.group(2), snake(m.group(2)), text))
        if s:
            comment, annotations = [], []
    return fields


def load_entities(sources):
    """{表: [实体…]}，实体 = {"cls", "src", "fields"}。"""
    base = next((s for s in sources if s.rel.endswith("/ai/neargo/shop/common/BaseEntity.java")), None)
    base_fields = entity_fields(base) if base else []
    by_table = defaultdict(list)
    for src in sources:
        for m in re.finditer(r'@TableName\(\s*(?:value\s*=\s*)?"(\w+)"', src.code):
            cm = re.compile(r"\bclass\s+(\w+)([^{]*)\{").search(src.code, m.end())
            if not cm:
                continue
            own = entity_fields(src)
            inherited = base_fields if "BaseEntity" in cm.group(2) else []
            by_table[m.group(1)].append({"cls": cm.group(1), "src": src, "fields": own,
                                         "column_count": len(own) + len(inherited)})
    return by_table, len(base_fields)


# ───────────────────────── 表.tsv ─────────────────────────

def table_domain(table):
    return PREFIX_DOMAIN.get(table.split("_")[0], UNASSIGNED)


def build_tables(entities, current, target, migrations, touched):
    names = set()
    for source in (entities, current, target, migrations, touched):
        names |= {t for t in source if t.split("_")[0] in PREFIX_DOMAIN}
    trade_design = {t for t, d in current.items() if d["file"].startswith("05-n_trade")}
    trade_target = {t for t, d in target.items() if d["file"].startswith("05-n_trade")}
    names |= trade_design | trade_target
    for table, ents in entities.items():
        if any(e["src"].shop_package.split(".")[0] in RELATED_PACKAGES for e in ents):
            names.add(table)

    rows = []
    for table in names:
        ents = sorted(entities.get(table, []), key=lambda e: e["src"].rel)
        domain = table_domain(table)
        doubts = []
        if domain == UNASSIGNED:
            where = []
            if table in trade_design or table in trade_target:
                where.append("在门店交易库的设计里")
            if ents:
                where.append("实体在 " + "、".join(sorted({e["src"].shop_package for e in ents})) + " 包")
            doubts.append("表前缀是 " + table.split("_")[0] + "_，不是 prd_ / ord_；" + "，".join(where))
        for pattern, reason in DOUBT_BY_NAME:
            if re.search(pattern, table):
                doubts.append(reason)
        for needle, reason in DOUBT_BY_PACKAGE:
            if any(needle.strip(".") in e["src"].shop_package for e in ents) and reason not in doubts:
                doubts.append(reason)
        if table in current and not current[table]["file"].startswith("05-n_trade") and domain != UNASSIGNED:
            doubts.append("现行设计 DDL 把它放在 " + current[table]["file"] + "，不在门店交易库")
        if table in current:
            count, count_from = len(current[table]["columns"]), "现行设计 DDL"
        elif table in migrations:
            count, count_from = len(migrations[table]["columns"]), "模块迁移"
        elif ents:
            count, count_from = max(e["column_count"] for e in ents), "实体字段（含基类）"
        elif table in target:
            count, count_from = len(target[table]["columns"]), "目标形态"
        else:
            count, count_from = "", "只在接口触达表里出现，没有结构来源"
        comment = (current.get(table) or migrations.get(table) or target.get(table) or {}).get("comment", "")
        rows.append([
            domain, table,
            "；".join(e["cls"] for e in ents) or "—",
            "；".join(dict.fromkeys(e["src"].module for e in ents)) or "—",
            "；".join(dict.fromkeys(e["src"].shop_package for e in ents)) or "—",
            str(count), count_from,
            current[table]["file"] if table in current else "无",
            "有" if table in migrations else "无",
            "有" if table in target else "无",
            str(touched.get(table, 0)),
            comment.split("：")[0].split("。")[0][:40],
            "；".join(doubts),
        ])
    order = {GOODS: 0, ORDER: 1, UNASSIGNED: 2}
    rows.sort(key=lambda r: (order[r[0]], r[1]))
    header = ["域", "表名", "实体类", "所在模块", "实体所在包", "列数", "列数来源", "现行设计 DDL",
              "模块迁移（V2 起新建）", "目标形态", "触达端点数", "表注释（截短）", "存疑"]
    return header, rows


# ───────────────────────── 接口.tsv ─────────────────────────

def load_tsv(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE))


def perm_constants(sources):
    consts = {}
    for src in sources:
        if src.rel.endswith(("/auth/BizPerms.java", "/auth/Perms.java")):
            cls = Path(src.rel).stem
            for m in STRING_CONST.finditer(src.code):
                consts[cls + "." + m.group(1)] = m.group(2)
    return consts


def annotation_args(code, at):
    """@Xxx( … ) 的括号内文本；at 指向 @。"""
    head = re.match(r"@[\w.]+\s*\(", code[at:at + 200])
    if not head:
        return ""
    open_at = at + head.end() - 1
    masked = mask_strings(code[open_at:open_at + 1200])
    depth = 0
    for i, c in enumerate(masked):
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return code[open_at + 1:open_at + i]
    return ""


def perm_expression(args, consts):
    """把 "a" + BizPerms.X + "b" 拼成一条权限式。"""
    parts = re.findall(r'"((?:\\.|[^"\\])*)"|([A-Za-z_][\w.]*)', args)
    out = []
    for literal, ident in parts:
        if ident:
            if ident == "value":
                continue
            out.append(consts.get(ident.split(".")[-2] + "." + ident.split(".")[-1] if "." in ident else ident,
                                  "{" + ident + "}"))
        else:
            out.append(literal)
    return "".join(out)


def controller_perms(src, consts):
    """{方法名: [(映射里的路径字面量, 权限式)]}，以及类上的权限式。"""
    code = src.code
    by_method = defaultdict(list)
    for m in MAPPING.finditer(code):
        head = METHOD_HEAD.search(code, m.start(), m.start() + 1500)
        if not head or re.search(r"\b(?:class|interface|record)\s+\w+", src.masked[m.start():head.start()]):
            continue   # 类上的 @RequestMapping
        # 这个方法的注解块：往回找到上一个成员的结尾（在去掉字符串内容的文本上找，路径里的 {} 不算）
        masked = src.masked
        begin = max(masked.rfind(";", 0, m.start()), masked.rfind("}", 0, m.start()), masked.rfind("{", 0, m.start())) + 1
        block = code[begin:head.start()]
        pm = re.search(r"@PreAuthorize\b", block)
        expr = perm_expression(annotation_args(block, pm.start()), consts) if pm else ""
        literals = re.findall(r'"([^"]*)"', annotation_args(code, m.start()))
        by_method[head.group(1)].append((literals, expr))
    cls_at = re.search(r"\bclass\s+\w+", code)
    cls_block = code[:cls_at.start()] if cls_at else ""
    pm = re.search(r"@PreAuthorize\b", cls_block)
    return by_method, (perm_expression(annotation_args(cls_block, pm.start()), consts) if pm else "")


def perm_codes(expr):
    return list(dict.fromkeys(re.findall(r"'([^']+)'", expr)))


def end_of(path):
    seg = path.strip("/").split("/")[0]
    return {"biz": "/biz", "mp": "/mp", "ops": "/ops", "public": "/public", "internal": "内部"}.get(seg, "/" + seg)


def build_endpoints(sources):
    consts = perm_constants(sources)
    by_class = defaultdict(list)
    for src in sources:
        for name, kind, *_ in src.types:
            if kind == "class":
                by_class[name].append(src)
    modules = {}
    for r in load_tsv(API_CATALOG)[1:]:
        modules[(r[2], r[3], r[10])] = r[0]
    legacy = {}
    for r in load_tsv(LEGACY_POLICY):
        if len(r) >= 4:
            legacy[(r[0], r[1], r[2])] = r[3]

    parsed = {}
    rows, basis_count = [], Counter()
    for r in load_tsv(API_DB / "endpoints.tsv")[1:]:
        verb, path, handler, reach = r[1], r[2], r[3], r[4]
        cls, method = handler.split("#")
        tables = [t.strip() for t in reach.split(",") if t.strip()]
        in_domain = sorted(t for t in tables if t.split("_")[0] in PREFIX_DOMAIN)
        segments = [s for s in path.split("/") if s and not s.startswith("{")]
        candidates = by_class.get(cls, [])

        def score(src):
            return (len(re.findall(r"\b" + re.escape(method) + r"\s*\(", src.code)) > 0,
                    sum(1 for s in segments if s in src.code))
        src = max(candidates, key=score) if candidates else None
        package = src.shop_package if src else ""
        module = modules.get((verb, path, handler), "")

        by_package = PACKAGE_DOMAIN.get(package.split(".")[0]) if src and not src.plugin else None
        by_table = {PREFIX_DOMAIN[t.split("_")[0]] for t in in_domain}
        if by_package:
            domain, basis = by_package, "控制器在域的包里"
        elif len(by_table) == 1:
            domain, basis = next(iter(by_table)), "只凭触达的表"
        elif len(by_table) == 2:
            domain = MODULE_DOMAIN.get(module, ORDER if module not in ("商品", "规格与类目") else GOODS)
            basis = "只凭触达的表（两域的表都碰，按路径所属模块分）"
        elif module in MODULE_DOMAIN:
            domain, basis = MODULE_DOMAIN[module], "只凭路径所属模块"
        else:
            continue

        perm, perm_from = "", ""
        if src:
            if src.rel not in parsed:
                parsed[src.rel] = controller_perms(src, consts)
            by_method, cls_expr = parsed[src.rel]
            options = by_method.get(method, [])
            hit = [o for o in options if any(lit and path.endswith(lit.rstrip("/")) for lit in o[0])] or options
            exprs = list(dict.fromkeys(o[1] for o in hit if o[1])) or ([cls_expr] if cls_expr else [])
            expr = " ｜ ".join(exprs)
            if "apiActionGuard.check()" in expr:
                old = legacy.get((verb, path, src.package + "." + cls + "#" + method))
                if old:
                    perm, perm_from = "、".join(perm_codes(old)) or old, "网关旧策略表（库里的新规则没读）"
                else:
                    perm, perm_from = "", "网关按库里的规则判，文件里读不到"
                extra = perm_codes(expr)
                if extra:
                    perm = "、".join(dict.fromkeys(([perm] if perm else []) + extra))
            elif expr:
                codes = perm_codes(expr)
                perm = "、".join(codes)
                perm_from = "控制器注解" if codes else "控制器注解没有权限码：" + expr
            else:
                perm_from = "控制器上没有权限注解"
        else:
            perm_from = "没找到控制器源文件"
        basis_count[(domain, basis)] += 1
        rows.append([domain, basis, verb, path, handler, src.rel if src else "", package,
                     src.plugin or (src.module if src else ""), perm, perm_from, end_of(path), module,
                     "、".join(in_domain)])
    order = {GOODS: 0, ORDER: 1}
    rows.sort(key=lambda r: (order[r[0]], r[3], r[2], r[4]))
    header = ["域", "归域依据", "方法", "路径", "控制器类#方法", "控制器文件", "控制器所在包", "所在模块",
              "权限码", "权限码出处", "端", "API 清单的模块", "触达的 prd_/ord_ 表"]
    return header, rows, basis_count


# ───────────────────────── 状态.tsv ─────────────────────────

def comment_values(text):
    """从注释里取大写取值；有「：」时只看它后面的部分。"""
    body = re.split(r"[：:]", text, 1)[1] if re.search(r"[：:]", text) else text
    out = []
    for tok in VALUE_TOKEN.findall(body):
        if len(tok) < 2 or tok in NOT_A_VALUE or re.fullmatch(r"[A-Z]{1,2}\d+", tok):
            continue
        out.append(tok)
    return list(dict.fromkeys(out))


def is_status(column, comment):
    if STATUS_NAME.search(column):
        return True
    label = re.split(r"[：:]", comment, 1)[0] if re.search(r"[：:]", comment) else ""
    return bool(label and STATUS_LABEL.search(label) and len(comment_values(comment)) >= 2)


def build_statuses(sources, entities, current, target, migrations):
    # 一张表的状态字段
    fields = {}   # (表, 列) → {"entities": [...], "comment", "from"}
    table_names = {t for t in set(entities) | set(current) | set(target) | set(migrations)
                   if t.split("_")[0] in PREFIX_DOMAIN}
    for table in table_names:
        for origin, source in (("现行设计 DDL", current), ("模块迁移", migrations), ("目标形态", target)):
            if table not in source:
                continue
            for col, typ, comment in source[table]["columns"]:
                if typ in ("varchar", "char", "tinyint", "smallint", "int") and is_status(col, comment):
                    slot = fields.setdefault((table, col), {"entities": [], "comment": "", "from": ""})
                    if not slot["comment"] and comment_values(comment):
                        slot["comment"], slot["from"] = comment, origin + "的列注释"
        for ent in entities.get(table, []):
            for name, col, comment in ent["fields"]:
                if is_status(col, comment):
                    fields.setdefault((table, col), {"entities": [], "comment": "", "from": ""})
    for (table, col), slot in fields.items():
        for ent in sorted(entities.get(table, []), key=lambda e: e["src"].rel):
            for name, ecol, comment in ent["fields"]:
                if ecol == col:
                    slot["entities"].append((ent, comment))
                    if not slot["comment"] and comment_values(comment):
                        slot["comment"], slot["from"] = comment, "实体 " + ent["cls"] + " 的字段注释"

    # 全部带取值的类型
    catalog = []   # (src, 类型名, [取值], 能不能只凭取值去对)
    by_name = defaultdict(list)
    for src in sources:
        if "static final String" not in src.code and not re.search(r"\benum\s+\w+", src.code):
            continue
        kinds = {t[0]: t[1] for t in src.types}
        is_entity = "@TableName" in src.code
        for name, values in src.value_sets().items():
            holder = not is_entity and (kinds.get(name) == "enum" or bool(VALUE_HOLDER.search(name)))
            catalog.append((src, name, values, holder))
            by_name[name].append((src, values))

    # 源码里点名「表.列」的地方
    mentions = defaultdict(list)
    wanted = {t + "." + c for t, c in fields}
    for src in sources:
        if "ord_" not in src.raw and "prd_" not in src.raw:
            continue
        sets = None
        for m in re.finditer(r"\b((?:prd|ord)_\w+)\.(\w+)\b", src.raw):
            if m.group(0) not in wanted:
                continue
            sets = src.value_sets() if sets is None else sets
            if not sets:
                break
            after = [t for t in src.types if 0 <= t[2] - m.start() < 600 and t[0] in sets]
            owner = min(after, key=lambda t: t[2]) if after else src.innermost(m.start())
            while owner and owner[0] not in sets:
                outer = [t for t in src.types if t[2] < owner[2] and t[3] >= owner[3]]
                owner = max(outer, key=lambda t: t[2]) if outer else None
            if owner:
                mentions[(m.group(1), m.group(2))].append((src, owner[0], sets[owner[0]]))

    def scope_ok(src, table):
        if src.plugin:
            return False
        p = "/" + src.rel
        if table.startswith("prd_"):
            return any(x in p for x in ("/shop/product/", "/spi/product/", "/shop/store/"))
        return any(x in p for x in ("/shop/trade/", "/spi/trade/", "/shop/fulfillment/", "/shop/common/", "/shop/store/"))

    rows, how_count = [], Counter()
    for (table, col), slot in sorted(fields.items()):
        values = comment_values(slot["comment"])
        vset = set(values)
        found = []   # (文件, 类型, 对上的方式)

        def add(src, name, how):
            if not any(f[0] == src.rel and f[1] == name for f in found):
                found.append((src.rel, name, how))

        for src, name, consts in mentions.get((table, col), []):
            if not vset or vset & set(consts):
                add(src, name, "类里点名了 " + table + "." + col)
        for ent, comment in slot["entities"]:
            for ref in re.findall(r"\{@(?:code|link)\s+([A-Z]\w+)", comment):
                for src, consts in by_name.get(ref, []):
                    add(src, ref, "实体字段注释点名了这个类")
            own = ent["src"].value_sets().get(ent["cls"], [])
            if own:
                overlap = len(vset & set(own))
                if vset and overlap >= 2:
                    add(ent["src"], ent["cls"], f"实体自带常量，取值对上 {overlap}/{len(vset)}")
                elif not vset:
                    add(ent["src"], ent["cls"], "实体自带常量，没法分到具体字段")
        if vset and len(vset) >= 2 and not any("点名了" in f[2] for f in found):
            scored = []
            for src, name, consts, holder in catalog:
                if not holder or not scope_ok(src, table) or any(f[0] == src.rel and f[1] == name for f in found):
                    continue
                overlap = len(vset & set(consts))
                coverage, precision = overlap / len(vset), overlap / len(set(consts))
                if overlap >= 2 and coverage >= 0.6 and precision >= 0.4 and (overlap >= 3 or (coverage == 1 and precision == 1)):
                    scored.append((-coverage, -precision, src.rel, name, overlap))
            for _, _, rel, name, overlap in sorted(scored)[:2]:
                found.append((rel, name, f"没有点名，按取值对上 {overlap}/{len(vset)}"))
        if not values and found:
            pointed = [f for f in found if "点名" in f[2]]
            if pointed:
                src_values = next((v for s, n, v, _ in catalog if s.rel == pointed[0][0] and n == pointed[0][1]), [])
                values, slot["from"] = src_values, "取自 " + pointed[0][1]
        how = ("点名" if any("点名了" in f[2] for f in found) else
               "实体自带常量" if any("实体自带" in f[2] for f in found) else
               "按取值对上" if found else "没找到")
        how_count[(table_domain(table), how)] += 1
        ents = "；".join(dict.fromkeys(e["cls"] for e, _ in slot["entities"])) or "—"
        loose = []
        if not values:
            for ent, _ in slot["entities"]:
                loose += ent["src"].value_sets().get(ent["cls"], [])
        rows.append([table_domain(table), table, ents, col,
                     "、".join(values) or "（没读到）", slot["from"] or "（注释里没有取值）",
                     "；".join(f[1] + "（" + f[0] + "）" for f in found) or "（没找到）",
                     "；".join(dict.fromkeys(f[2] for f in found)) or "—",
                     "、".join(dict.fromkeys(loose))])
    order = {GOODS: 0, ORDER: 1}
    rows.sort(key=lambda r: (order[r[0]], r[1], r[3]))
    header = ["域", "对象（表）", "实体类", "状态字段（列）", "取值", "取值出处", "枚举或常量类（文件）", "怎么对上的",
              "实体自带的全部常量（取值没读到时列出，没分到字段）"]
    return header, rows, how_count


# ───────────────────────── 端口.tsv ─────────────────────────

def interface_members(src, name):
    """顶层接口的方法数与嵌套类型数。"""
    decl = next((t for t in src.types if t[0] == name and t[1] == "interface"), None)
    if not decl:
        return None
    _, _, start, end, open_at = decl
    body = src.masked[open_at + 1:end]
    members, depth, paren, begin = [], 0, 0, 0
    for i, c in enumerate(body):
        if c == "(":
            paren += 1
        elif c == ")":
            paren -= 1
        elif paren:
            continue
        elif c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                members.append(body[begin:i + 1])
                begin = i + 1
        elif c == ";" and depth == 0:
            members.append(body[begin:i + 1])
            begin = i + 1
    methods = nested = 0
    for mem in members:
        head = re.sub(r"@\w+(?:\((?:[^()]|\([^()]*\))*\))?", " ", mem.split("{")[0]).strip()
        if re.match(r"(?:(?:public|private|static|sealed|non-sealed|abstract|final)\s+)*(?:class|interface|enum|record|@interface)\b", head):
            nested += 1
        elif "(" in head and "=" not in head.split("(")[0]:
            methods += 1
    return methods, nested


def references(src, package, name):
    if name not in src.idents:
        return False
    return (src.package == package or ("import " + package + "." + name + ";") in src.code
            or ("import " + package + ".*;") in src.code or (package + "." + name) in src.code)


def build_ports(sources):
    ports = []
    for src in sources:
        if not src.rel.startswith(SPI + "/"):
            continue
        sub = src.rel[len(SPI) + 1:].split("/")[0]
        if sub not in SPI_PACKAGES:
            continue
        name = Path(src.rel).stem
        counted = interface_members(src, name)
        if counted is None:
            continue
        ports.append((sub, name, src, counted))

    implements = defaultdict(list)   # 简名 → [(src, 类名, 关系)]
    for src in sources:
        for m in re.finditer(r"\b(class|record|enum|interface)\s+(\w+)\b([^{;]*)\{", src.masked):
            tail = re.sub(r"<[^<>]*(?:<[^<>]*>[^<>]*)*>", "", m.group(3))
            if m.group(1) == "interface":
                em = re.search(r"\bextends\s+(.+)$", tail, re.S)
                kinds = [("子接口", em.group(1))] if em else []
            else:
                im = re.search(r"\bimplements\s+(.+)$", tail, re.S)
                kinds = [("实现", re.split(r"\bpermits\b", im.group(1))[0])] if im else []
            for relation, names in kinds:
                for n in names.split(","):
                    implements[n.strip().split(".")[-1]].append((src, m.group(2), relation))

    rows, skipped = [], 0
    for sub, name, src, (methods, nested) in ports:
        package = src.package
        impls = [(s, cls, rel) for s, cls, rel in implements.get(name, []) if references(s, package, name)]
        impl_files = {s.rel for s, _, _ in impls}
        host, plugin = defaultdict(list), defaultdict(list)
        for other in sources:
            if other.rel == src.rel or other.rel in impl_files or not references(other, package, name):
                continue
            (plugin[other.plugin] if other.plugin else host[other.module]).append(Path(other.rel).stem)
        kind = next((k for k in ("InternalApi", "Port") if name.endswith(k)), "其他接口")
        rows.append([
            SPI_PACKAGES[sub], "spi." + sub, name, kind, src.rel, str(methods), str(nested),
            "；".join(sorted(f"{cls}（{s.plugin or s.module}{'，子接口' if rel == '子接口' else ''}）"
                            for s, cls, rel in impls)) or "（没找到）",
            str(sum(len(v) for v in host.values())),
            "；".join(f"{m}×{len(v)}" for m, v in sorted(host.items())) or "—",
            str(sum(len(v) for v in plugin.values())),
            "；".join(f"{p}：" + "、".join(sorted(v)) for p, v in sorted(plugin.items())) or "—",
            SPI_NOTE.get(sub, ""),
        ])
    for src in sources:
        if src.rel.startswith(SPI + "/") and src.rel[len(SPI) + 1:].split("/")[0] in SPI_PACKAGES:
            if interface_members(src, Path(src.rel).stem) is None:
                skipped += 1
    order = {GOODS: 0, ORDER: 1}
    rows.sort(key=lambda r: (order[r[0]], r[1], r[2]))
    header = ["域", "spi 子包", "接口", "种类", "文件", "方法数", "嵌套类型数", "实现类（所在模块）",
              "宿主内调用方数", "宿主内调用方（模块×类数）", "插件调用方数", "插件调用方（插件：类）", "备注"]
    return header, rows, skipped


# ───────────────────────── 输出 ─────────────────────────

def tsv(header, rows):
    buf = io.StringIO()
    for row in [header] + rows:
        buf.write("\t".join(str(c).replace("\t", " ").replace("\n", " ") for c in row) + "\n")
    return buf.getvalue()


def status_line(stamp):
    readme = OUT / "README.md"
    if not stamp and readme.exists():
        for line in readme.read_text(encoding="utf-8").split("\n")[:6]:
            if line.startswith("> 状态："):
                return line
    head = subprocess.check_output(["git", "rev-parse", "--short=9", "HEAD"], cwd=ROOT).decode().strip()
    branch = subprocess.check_output(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=ROOT).decode().strip()
    return f"> 状态：底表，脚本生成，只有事实 · {datetime.date.today().isoformat()} · 基线 {branch}@{head}"


def count_by(rows, column=0):
    c = Counter(r[column] for r in rows)
    return c


def render_readme(line, tables, endpoints, basis_count, statuses, how_count, ports, skipped, base_field_count):
    t, e, s, p = tables[1], endpoints[1], statuses[1], ports[1]
    tc, ec, sc, pc = count_by(t), count_by(e), count_by(s), count_by(p)
    doubt = Counter(r[0] for r in t if r[12])
    no_entity = Counter(r[0] for r in t if r[2] == "—")
    in_target = Counter(r[0] for r in t if r[9] == "有")
    two_entities = sum(1 for r in t if "；" in r[2])
    ends = Counter((r[0], r[10]) for r in e)
    end_names = sorted({r[10] for r in e}, key=lambda x: (x not in ("/biz", "/mp", "/ops", "/public", "内部"), x))
    perm_from = Counter(r[9].split("：")[0] for r in e)
    no_values = sum(1 for r in s if r[4] == "（没读到）")
    no_impl = sum(1 for r in p if r[7] == "（没找到）")
    plugin_called = sum(1 for r in p if r[10] != "0")
    out = []
    w = out.append
    w("# 泛零售盘点（底表）")
    w("")
    w(line)
    w("> 依据：[泛零售功能重整方案](../泛零售-重整方案.md) §6 第 1 步「盘点：脚本抽出两域的接口、表、实体、状态枚举、端口」。"
      "本目录全部由 `backend/scripts/gen-general-retail-inventory.py` 生成，不手改；只放事实，不写结论。")
    w("")
    w("## 1 四张底表")
    w("")
    w("| 底表 | 一行是什么 | 行数 | 商品域 | 订单域 | 未归 |")
    w("|---|---|---:|---:|---:|---:|")
    w(f"| [表.tsv](表.tsv) | 一张表 | {len(t)} | {tc[GOODS]} | {tc[ORDER]} | {tc[UNASSIGNED]} |")
    w(f"| [接口.tsv](接口.tsv) | 一个端点 | {len(e)} | {ec[GOODS]} | {ec[ORDER]} | — |")
    w(f"| [状态.tsv](状态.tsv) | 一张表上的一个状态字段 | {len(s)} | {sc[GOODS]} | {sc[ORDER]} | — |")
    w(f"| [端口.tsv](端口.tsv) | `spi` 下的一个接口 | {len(p)} | {pc[GOODS]} | {pc[ORDER]} | — |")
    w("")
    w("## 2 表")
    w("")
    w("收进来的表：表名以 `prd_`、`ord_` 开头的（来自实体的 `@TableName`、现行设计 DDL、模块迁移、目标形态、接口触达表中的任何一处）；"
      "门店交易库设计里其余前缀的表；以及实体放在 `product`、`trade`、`fulfillment` 包里但前缀不是这两个的表。"
      "后两类的「域」写「（未归）」，原因写在「存疑」一栏。")
    w("")
    w("| | 商品域 | 订单域 | 未归 |")
    w("|---|---:|---:|---:|")
    w(f"| 表 | {tc[GOODS]} | {tc[ORDER]} | {tc[UNASSIGNED]} |")
    w(f"| 其中「存疑」一栏有内容 | {doubt[GOODS]} | {doubt[ORDER]} | {doubt[UNASSIGNED]} |")
    w(f"| 其中没有实体类 | {no_entity[GOODS]} | {no_entity[ORDER]} | {no_entity[UNASSIGNED]} |")
    w(f"| 其中目标形态里有 | {in_target[GOODS]} | {in_target[ORDER]} | {in_target[UNASSIGNED]} |")
    w("")
    w(f"- 同一张表有两个实体类的 {two_entities} 张（`shop-store-mybatis` 里由设计 DDL 生成的一个，`shop-core` 里手写的一个），「实体类」一栏用分号分开。")
    w(f"- 列数优先取现行设计 DDL；设计里没有的取模块迁移；再没有的取实体字段数（含基类 `BaseEntity` 的 {base_field_count} 个）。取自哪里写在「列数来源」。")
    w("- 「触达端点数」取自 [60-API到数据库](../交易开发清单/60-API到数据库/README.md) 的 `tables.tsv`；0 表示调用链没有追到这张表，不等于没有代码用它（经定时任务、事件消费者或没展开的调用写的表追不到）。")
    w("- 「存疑」的判法写在脚本开头的 `DOUBT_BY_NAME`、`DOUBT_BY_PACKAGE` 两张表里，按表名或实体所在的包命中，原因只引方案里的出处；没命中不代表归属没有疑问。")
    w("")
    w("## 3 接口")
    w("")
    w("数据取自 [60-API到数据库](../交易开发清单/60-API到数据库/README.md) 的 `endpoints.tsv`（端点、控制器、触达表）和 "
      "[API清单](../API清单/README.md) 的 `endpoints.tsv`（业务模块），没有另写解析器；权限码是本脚本从控制器注解补读的。")
    w("")
    w("一个端点归哪个域，依次看三样，用的是哪一样写在「归域依据」：")
    w("")
    w("| 归域依据 | 商品域 | 订单域 | 说明 |")
    w("|---|---:|---:|---|")
    explain = {
        "控制器在域的包里": "控制器在宿主的 `shop.product` 或 `shop.trade` 包里",
        "只凭触达的表": "控制器在别处（门户、行业插件等），调用链追到了 `prd_` 或 `ord_` 表",
        "只凭触达的表（两域的表都碰，按路径所属模块分）": "同上，两域的表都碰到，按 API 清单的模块分到一边",
        "只凭路径所属模块": "没追到表，API 清单把它归在商品、规格与类目、订单、售后退款四个模块里",
    }
    for basis in explain:
        w(f"| {basis} | {basis_count[(GOODS, basis)]} | {basis_count[(ORDER, basis)]} | {explain[basis]} |")
    w("")
    w("后三种依据弱：行业插件里读商品表的端点、只是顺带查了订单的开票或报表端点都在里面，用的时候按「归域依据」「所在模块」筛。")
    w("")
    w("控制器所在的模块（宿主的模块名，或插件名）：")
    w("")
    w("| 所在模块 | 商品域 | 订单域 |")
    w("|---|---:|---:|")
    mods = Counter((r[0], r[7]) for r in e)
    for name in sorted({r[7] for r in e}, key=lambda x: (-(mods[(GOODS, x)] + mods[(ORDER, x)]), x)):
        w(f"| {name or '（没找到源文件）'} | {mods[(GOODS, name)]} | {mods[(ORDER, name)]} |")
    w("")
    w("| 端 | 商品域 | 订单域 |")
    w("|---|---:|---:|")
    for name in end_names:
        w(f"| {name} | {ends[(GOODS, name)]} | {ends[(ORDER, name)]} |")
    w("")
    w("权限码的出处：")
    w("")
    w("| 出处 | 端点数 |")
    w("|---|---:|")
    for k, v in sorted(perm_from.items(), key=lambda kv: (-kv[1], kv[0])):
        w(f"| {k} | {v} |")
    w("")
    w("## 4 状态字段")
    w("")
    w("只收 `prd_`、`ord_` 表。列名以 `status`、`state`、`stage`、`phase` 结尾的算状态字段；另外，列注释冒号前的说明里带「状态」「阶段」且列了两个以上取值的也算（如 `progress`）。"
      "取值从列注释里读（现行设计 DDL、模块迁移、目标形态、实体字段注释，按这个顺序取第一个有的）。")
    w("")
    w("「枚举或常量类」是这样对上的，写在「怎么对上的」一栏：")
    w("")
    w("| 怎么对上的 | 商品域 | 订单域 |")
    w("|---|---:|---:|")
    labels = [("点名", "类的注释里点名了「表.列」，或实体字段注释点名了类"), ("实体自带常量", "手写实体类里自己定义的常量"),
              ("按取值对上", "没有点名，只是取值集合对得上（可能对错）"), ("没找到", "没找到枚举或常量类")]
    for key, text in labels:
        w(f"| {text} | {how_count[(GOODS, key)]} | {how_count[(ORDER, key)]} |")
    w("")
    w(f"取值没读到的 {no_values} 个（注释里没列取值，也没有点名的类）。其中实体类自己带常量的，把全部常量列在最后一栏，没有分到具体字段。")
    w("")
    w("## 5 端口")
    w("")
    w("收 `shop-base` 的 `spi.product`、`spi.trade`、`spi.store`、`spi.fulfillment` 四个子包里的接口（算价的 `Pricing*` 端口在 `spi.trade` 里，没有单独的 pricing 子包）。"
      f"这四个子包里不是接口的类型（记录、事件、常量、编解码）有 {skipped} 个，没有收。")
    w("")
    w("| | 商品域 | 订单域 |")
    w("|---|---:|---:|")
    w(f"| 接口 | {pc[GOODS]} | {pc[ORDER]} |")
    for kind in ("Port", "InternalApi", "其他接口"):
        k = Counter(r[0] for r in p if r[3] == kind)
        w(f"| 其中名字以 {kind} 结尾 | {k[GOODS]} | {k[ORDER]} |" if kind != "其他接口" else f"| 其中其他名字 | {k[GOODS]} | {k[ORDER]} |")
    pk = Counter(r[0] for r in p if r[10] != "0")
    w(f"| 其中有行业插件在调 | {pk[GOODS]} | {pk[ORDER]} |")
    ni = Counter(r[0] for r in p if r[7] == "（没找到）")
    w(f"| 其中没找到实现类 | {ni[GOODS]} | {ni[ORDER]} |")
    w("")
    w("- 「实现类」= 源码里 `implements` 这个接口的类，或 `extends` 它的子接口（标了「子接口」）；子接口自己的实现类没有再往下找。用匿名类、lambda 或 `@Bean` 方法提供的实现找不到。")
    w("- 「调用方」= 引用了这个接口类型的类（`import` 它，或同包直接用），不含它自己和实现类；没有区分是注入后调用，还是只当参数或返回类型用。")
    w("- 「宿主内」指 `backend/` 下的模块，「插件」指 `backend-plugins/` 下的行业与渠道插件。")
    w("")
    w("## 6 怎么重跑")
    w("")
    w("```bash")
    w("python3 backend/scripts/gen-general-retail-inventory.py            # 重出；状态行沿用原来的")
    w("python3 backend/scripts/gen-general-retail-inventory.py --stamp    # 重出，并把状态行改成今天与当前提交")
    w("python3 backend/scripts/gen-general-retail-inventory.py --check    # 只比对，产物与现状一致退出 0")
    w("```")
    w("")
    w("接口这张表读的是另两份生成物。代码里端点变了，先重出它们再跑本脚本：`python3 backend/scripts/gen-api-db-map.py`，然后 `python3 backend/scripts/gen-api-catalog.py`。")
    w("只读源码与文档，不连库、不起服务、不跑构建。")
    w("")
    w("## 7 没抽到的")
    w("")
    w("- **库里的网关权限规则**：`@apiActionGuard.check()` 的端点按库里的规则判权限，本脚本只读了网关旧策略表这个文件；控制器上没有权限注解的端点（多数 `/ops`、`/mp`、内部接口）权限在别处判，没有读。")
    w("- **不叫「状态」的取值字段**：种类、方式、渠道这类列（如商品的 `type`、订单的 `fulfillment`、`order_channel`）没有收。")
    w("- **状态怎么变**：只有取值，没有「从哪个值到哪个值、谁触发」；状态机类（`trade.order.machine` 等）没有解析。")
    w("- **取值的准确性**：取值是从注释里按大写词抽的，注释写漏或夹了别的大写词会跟着错；与代码常量逐个核对留给领域对象那一步。")
    w("- **旧迁移**：`shop-app` 下的旧迁移脚本没有读，所以设计 DDL 里没有的表只有实体字段数，没有列类型与注释。")
    w("- **表的读写方向**：只知道端点触达了哪张表，不分读还是写。")
    w("- **端口的方法清单**：只数了个数，没有列方法名与出入参。")
    w("- **进销存、支付两个仓库**：不在本仓库，没有读。")
    w("")
    return "\n".join(out)


def main():
    check, stamp = "--check" in sys.argv, "--stamp" in sys.argv
    sources = load_sources()
    entities, base_field_count = load_entities(sources)
    current, target, migrations = parse_ddl_dir(DDL_DIR), parse_ddl_dir(TARGET_DIR), parse_migrations()
    touched = {r[0]: int(r[5]) for r in load_tsv(API_DB / "tables.tsv")[1:] if r[5].isdigit()}

    tables = build_tables(entities, current, target, migrations, touched)
    eh, er, basis_count = build_endpoints(sources)
    sh, sr, how_count = build_statuses(sources, entities, current, target, migrations)
    ph, pr, skipped = build_ports(sources)
    files = {
        "表.tsv": tsv(*tables),
        "接口.tsv": tsv(eh, er),
        "状态.tsv": tsv(sh, sr),
        "端口.tsv": tsv(ph, pr),
    }
    files["README.md"] = render_readme(status_line(stamp), tables, (eh, er), basis_count, (sh, sr), how_count,
                                       (ph, pr), skipped, base_field_count)
    if check:
        stale = [n for n, c in files.items() if not (OUT / n).exists() or (OUT / n).read_text(encoding="utf-8") != c]
        print("✗ 过期：" + "、".join(stale) if stale else "✓ 泛零售盘点是最新的")
        sys.exit(1 if stale else 0)
    OUT.mkdir(parents=True, exist_ok=True)
    for n, c in files.items():
        (OUT / n).write_text(c, encoding="utf-8")
    print(f"✓ 写出 {OUT.relative_to(ROOT)}：表 {len(tables[1])}，接口 {len(er)}，状态字段 {len(sr)}，端口 {len(pr)}")


if __name__ == "__main__":
    main()
