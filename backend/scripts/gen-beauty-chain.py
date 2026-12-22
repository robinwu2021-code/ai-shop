#!/usr/bin/env python3
"""美业接口清单、库表清单生成器：Controller 方法 → 服务方法 → Mapper 方法 → 表，以及调用的宿主接口。

范围：美业插件（backend-plugins/shop-industry-beauty）的 B 端、C 端接口与后台任务。
只读源码与 SQL 文件，不连库、不编译。

产出（docs/technical/）：
- 美业-接口清单.tsv：每个接口走到哪些服务、零售接口、平台接口，读写哪些行业库表，Pocket 有没有在调，命名合不合规。
- 美业-库表清单.tsv：每张行业库表谁读谁写、属于哪些节点、设计 DDL 与迁移脚本里有没有。

读法：
- 「读」「写」是**走得到**的表，不分支。同一个方法按参数走不同分支时，两边的表都会列出。
  所以「没列出」可以当没有，「列出」要再看代码。
- 只跟到本插件为止。经零售或平台接口改的表不在这里，看零售与平台自己的清单。

用法：POCKET_DIR=/path/to/pocket python3 backend/scripts/gen-beauty-chain.py [--check]
--check 不写文件：清单与代码对不上、代码用的表在设计 DDL 或迁移里找不到，返回 1；没有代码写的表只提示。
"""
import collections
import csv
import io
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PLUGIN = ROOT / "backend-plugins/shop-industry-beauty"
DOCS = ROOT / "docs/technical"
API_OUT = DOCS / "美业-接口清单.tsv"
TABLE_OUT = DOCS / "美业-库表清单.tsv"
MAPPING = DOCS / "美业-节点映射.tsv"        # 整理第 4 步产出；没有时「节点」一列留空
DDL = DOCS / "design/schema/ddl/06-n_industry.sql"
MIGRATIONS = PLUGIN / "beauty-core/src/main/resources/db/industry/beauty"
NAMING = ROOT / "known-url-naming.txt"
POCKET = Path(os.environ.get("POCKET_DIR") or ROOT / ".." / "pocket").resolve() / "android"

JOBS = {
    "AppointmentRecoveryJob": "任务：预约恢复",
    "ReceptionRecoveryJob": "任务：接待恢复",
    "BeautyStoreSaleRecoveryJob": "任务：建单与收款恢复",
    "BeautyStoreOrderEventConsumer": "事件：零售订单付款、取消、退款",
}
RETAIL = {"trade", "pricing"}                # spi 下属于零售交易的包，其余算平台
BEAN = {"getObject", "getIfAvailable", "getIfUnique"}
RANK = {"R": 0, "W": 1}


# ================================================================ 源码工具
def skip_string(s, i):
    """i 指向引号，返回字符串之后的位置（认三引号）"""
    if s.startswith('"""', i):
        return s.find('"""', i + 3) + 3
    i += 1
    while s[i] != '"':
        i += 2 if s[i] == "\\" else 1
    return i + 1


def pair(s, i, left, right):
    """i 指向 left，返回配对 right 之后的位置；字符串与字符常量里的括号不算"""
    depth = 0
    while i < len(s):
        c = s[i]
        if c == '"':
            i = skip_string(s, i)
            continue
        if c == "'":
            i += 4 if s[i + 1] == "\\" else 3
            continue
        depth += (c == left) - (c == right)
        i += 1
        if depth == 0:
            return i
    return len(s)


def strip_comments(s):
    out, i = [], 0
    while i < len(s):
        if s[i] == '"':
            j = skip_string(s, i)
        elif s.startswith("/*", i):
            i = s.find("*/", i) + 2
            continue
        elif s.startswith("//", i):
            i = s.find("\n", i)
            if i < 0:
                break
            continue
        else:
            j = i + 1
        out.append(s[i:j])
        i = j
    return "".join(out)


def blank_strings(s):
    """字符串内容清空，免得里面的括号和点被当成调用"""
    out, i = [], 0
    while i < len(s):
        j = skip_string(s, i) if s[i] == '"' else i + 1
        out.append('""' if s[i] == '"' else s[i:j])
        i = j
    return "".join(out)


def arity(args):
    """括号内容里最外层有几个参数"""
    if not args.strip():
        return 0
    n, i, depth = 1, 0, 0
    while i < len(args):
        c = args[i]
        if c == '"':
            i = skip_string(args, i)
            continue
        if c in "([{":
            i = pair(args, i, c, {"(": ")", "[": "]", "{": "}"}[c])
            continue
        # 泛型里的逗号不算；比较用的 < 后面是空格，不会进来
        if c == "<" and re.match(r"<[A-Z?]", args[i:]):
            depth += 1
        elif c == ">" and depth and args[i - 1] != "-":
            depth -= 1
        elif c == "," and depth == 0:
            n += 1
        i += 1
    return n


def merge(into, more):
    for k, v in more.items():
        if RANK[v] >= RANK.get(into.get(k), -1):
            into[k] = v


# ================================================================ 索引
class Index:
    def __init__(self):
        files = [f for m in ("beauty-core", "beauty-web", "beauty-api") for f in sorted((PLUGIN / m / "src/main/java").rglob("*.java"))]
        self.src = {f: strip_comments(f.read_text("utf-8")) for f in files}
        self.port_pkg = {}
        self.entity = {}
        self.cls = {}
        for f, s in self.src.items():
            self.port_pkg.update((n, p) for p, n in re.findall(r"import ai\.neargo\.shop\.spi\.(\w+)\.(?:\w+\.)*(\w+Port)\b", s))
            m = re.search(r'@TableName\((?:value\s*=\s*)?"(\w+)"', s)
            if m:
                self.entity[f.stem] = m.group(1)
            for m in re.finditer(r"\b(class|interface|record)\s+(\w+)", s):
                at = s.find("{", m.start())
                self.cls.setdefault(m.group(2), (f, m.group(1), s[m.start():at], s[at:pair(s, at, "{", "}")]))
        self.impl = {}
        for n, (_, kind, head, _) in self.cls.items():
            m = re.search(r"implements ([\w\s,.<>]+)", head)
            if m and kind == "class":
                for i in m.group(1).split(","):
                    self.impl.setdefault(i.strip().split("<")[0], n)
        self.fields = {n: self._fields(head + " " + body) for n, (_, _, head, body) in self.cls.items()}
        self.methods = {n: self._methods(blank_strings(body)) for n, (_, _, _, body) in self.cls.items()}
        self.mappers = {}
        for n, (_, _, head, body) in self.cls.items():
            m = re.search(r"extends IndustryTableMapper<(\w+)>", head)
            if m:
                self.mappers[n] = (self.entity[m.group(1)], self._sql(body))

    @staticmethod
    def _fields(text):
        out = {}
        for t, v in re.findall(r"([A-Z][\w.]*(?:<[\w.<>, ?]+>)?)\s+(\w+)\s*[;=,)]", text):
            m = re.match(r"ObjectProvider<(.+)>$", t)
            out.setdefault(v, (m.group(1) if m else t).split("<")[0].split(".")[-1])
        for v, src in re.findall(r"\bvar (\w+)\s*=\s*(\w+)\s*\.\s*(?:%s)\(\)\s*;" % "|".join(BEAN), text):
            if src in out:
                out.setdefault(v, out[src])
        return out

    @staticmethod
    def _methods(body):
        """方法名 → [(参数个数, 方法体)]"""
        out = collections.defaultdict(list)
        for m in re.finditer(r"(?m)^\s+(?:(?:public|private|protected|static|final|default|synchronized|<[\w ,?]+>|@\w+(?:\([^)]*\))?)\s+)*([\w<>\[\],.? ]+?)\s+(\w+)\s*\(", body):
            if not m.group(1).split() or m.group(1).split()[0] in ("return", "new", "throw", "else", "yield", "case", "var"):
                continue
            end = pair(body, m.end() - 1, "(", ")")
            tail = re.match(r"\s*(?:throws [\w, .]+)?\{", body[end:])
            if tail:
                at = end + tail.end() - 1
                out[m.group(2)].append((arity(body[m.end():end - 1]), body[at:pair(body, at, "{", "}")]))
        return out

    @staticmethod
    def _sql(body):
        """注解 SQL：Mapper 方法名 → {表: R/W}"""
        consts = {}
        for m in re.finditer(r"\bString (\w+)\s*=", body):
            i = m.end()
            while body[i] != ";":
                i = skip_string(body, i) if body[i] == '"' else i + 1
            consts[m.group(1)] = body[m.end():i]
        out = {}
        for m in re.finditer(r"@(Select|Update|Insert|Delete)\(", body):
            end = pair(body, m.end() - 1, "(", ")")
            sql = body[m.end():end - 1]
            for k, v in consts.items():
                sql = re.sub(r"\b%s\b" % k, lambda _: v, sql)
            flat = re.sub(r'"\s*\+\s*"', "", sql)
            tables = [x.lower() for x in re.findall(r"(?i)\b(?:from|join|into|update)\s+`?((?:bty|rsv|ind)_\w+)", flat)]
            rest = body[end:]
            while re.match(r"\s*@\w+\(", rest):
                rest = rest[pair(rest, rest.find("("), "(", ")"):]
            name = re.search(r"\b(\w+)\s*\(", rest)
            rw = {t: "R" for t in tables}
            if m.group(1) != "Select" and tables:
                rw[tables[0]] = "W"
            merge(out.setdefault(name.group(1), {}), rw)
        return out


# ================================================================ 追踪
class Tracer:
    CALL = re.compile(r"(?<![\w.)])((?:\w+(?:\(\))?\.)*)(\w+)\s*\(")

    def __init__(self, ix):
        self.ix = ix
        self.memo = {}

    def mapper_tables(self, mapper, call, n):
        table, sql = self.ix.mappers[mapper]
        if call in sql:
            return sql[call]
        out = {}
        bodies = [b for a, b in self.ix.methods[mapper].get(call, []) if a == n]
        for body in bodies:
            for m in self.CALL.finditer(body):
                if not m.group(1) and m.group(2) != call:
                    merge(out, self.mapper_tables(mapper, m.group(2), arity(body[m.end():pair(body, m.end() - 1, "(", ")") - 1])))
        if bodies:
            return out
        if re.match(r"insert|update|delete", call):
            return {table: "W"}
        return {table: "R"} if re.match(r"select|exists", call) else {}

    def trace(self, cls, method, n=None, stack=()):
        """返回 (表, 宿主接口, 服务方法)；n 为空时不分重载（入口与方法引用）"""
        ix = self.ix
        cls = ix.impl.get(cls, cls)
        key = (cls, method, n)
        if key in self.memo:
            return self.memo[key]
        if key in stack or cls not in ix.methods:
            return {}, set(), set()
        tables, ports, services = {}, set(), set()
        bodies = ix.methods[cls].get(method, [])
        same = [b for b in bodies if n is None or b[0] == n]
        for _, body in same or bodies:
            body = re.sub(r"\s*\n\s*\.", ".", body)
            for m in self.CALL.finditer(body):
                chain = [x.strip("()") for x in m.group(1).split(".") if x]
                call, target = m.group(2), self.resolve(cls, chain)
                if target is None or call in BEAN:
                    continue
                count = arity(body[m.end():pair(body, m.end() - 1, "(", ")") - 1])
                if target in ix.mappers:
                    merge(tables, self.mapper_tables(target, call, count))
                elif target in ix.port_pkg and target not in ix.impl:
                    ports.add(f"{target}.{call}")
                else:
                    impl = ix.impl.get(target, target)
                    if call in ix.methods.get(impl, {}):
                        self.follow(impl, call, count, stack + (key,), tables, ports, services, impl != cls)
            for name in re.findall(r"\bthis::(\w+)", body):
                if name in ix.methods[cls]:
                    self.follow(cls, name, None, stack + (key,), tables, ports, services, False)
        if not stack:
            self.memo[key] = tables, ports, services
        return tables, ports, services

    def follow(self, cls, call, n, stack, tables, ports, services, outer):
        if outer:
            services.add(f"{cls}#{call}")
        t, p, s = self.trace(cls, call, n, stack)
        merge(tables, t)
        ports |= p
        services |= s

    def resolve(self, cls, chain):
        """接收者的类型；认不出（局部变量、别的库）返回 None"""
        at = cls
        for x in chain:
            if x == "this" or x in BEAN:
                continue
            at = self.ix.fields.get(at, {}).get(x) or (x if x in self.ix.cls else None)
            if at is None:
                return None
        return at


# ================================================================ 产出
def endpoints(ix):
    for name, (f, _, _, body) in sorted(ix.cls.items()):
        if not name.endswith("Controller"):
            continue
        base = re.search(r'@RequestMapping\("([^"]*)"', ix.src[f])
        for m in re.finditer(r'@(Get|Post|Put|Delete)Mapping(?:\("([^"]*)"\))?\s', body):
            method = re.search(r"\bpublic [\w<>., \[\]]+? (\w+)\(", body[m.end():])
            yield m.group(1).upper(), (base.group(1) if base else "") + (m.group(2) or ""), name, method.group(1)


def pocket_paths():
    """Pocket 功能模块里真正发出的美业路径；core 里的性能统计白名单不算"""
    if not POCKET.is_dir():
        sys.exit(f"找不到 Pocket 仓库：{POCKET}（用 POCKET_DIR 指定）")
    text = "\n".join(f.read_text("utf-8") for f in (POCKET / "feature").rglob("*.kt") if "/src/main/" in str(f))
    return set(re.findall(r'"((?:/biz|/mp)/x/beauty[^"?$]*)"', strip_comments(text)))


def naming():
    """清单里登记过的不合规接口：(方法, 路径)"""
    out = set()
    for line in NAMING.read_text("utf-8").splitlines():
        m = re.search(r"\b(GET|POST|PUT|DELETE)\s+(/\S+)", line)
        if m:
            out.add((m.group(1), m.group(2)))
    return out


def ddl_tables(text):
    """表 → 注释第一句"""
    out = {}
    for m in re.finditer(r"(?is)create table (?:if not exists )?`?(\w+)`?\s*\((.*?)\n\)([^;]*);", text):
        c = re.search(r"(?i)comment\s*=?\s*'((?:[^']|'')*)'", m.group(3))
        out[m.group(1).lower()] = re.split(r"[；;。\n]", c.group(1))[0].strip() if c else ""
    return out


def tsv(rows):
    buf = io.StringIO()
    csv.writer(buf, delimiter="\t", lineterminator="\n").writerows(rows)
    return buf.getvalue()


def build():
    ix = Index()
    tr = Tracer(ix)
    used, bad = pocket_paths(), naming()
    apis, access = [], collections.defaultdict(lambda: {"R": [], "W": []})
    for verb, path, cls, method in endpoints(ix):
        tables, ports, services = tr.trace(cls, method)
        retail = sorted(p for p in ports if ix.port_pkg[p.split(".")[0]] in RETAIL)
        platform = sorted(ports - set(retail))
        issues = (["带路径参数"] if "{" in path else []) + (["命名登记为不合规"] if (verb, path) in bad else [])
        apis.append([verb, path, f"{cls}#{method}", " ".join(sorted(services)), " ".join(retail), " ".join(platform),
                     " ".join(sorted(t for t, r in tables.items() if r == "R")), " ".join(sorted(t for t, r in tables.items() if r == "W")),
                     "在调" if path in used else "没有", "；".join(issues) or "合规"])
        for t, r in tables.items():
            access[t][r].append(f"{verb} {path}")
    for cls, label in JOBS.items():
        for method in ix.methods[cls]:
            for t, r in tr.trace(cls, method)[0].items():
                if label not in access[t][r]:
                    access[t][r].append(label)
    apis.sort(key=lambda r: (r[1], r[0]))
    known = {r[1] for r in apis}
    stray = sorted(p for p in used if p not in known)

    nodes = collections.defaultdict(list)
    if MAPPING.exists():
        for row in csv.DictReader(MAPPING.open(encoding="utf-8"), delimiter="\t"):
            for t in re.findall(r"\b(?:bty|rsv|ind)_\w+", f"{row.get('读表', '')} {row.get('写表', '')}"):
                nodes[t].append(row["节点"])
    design = ddl_tables(DDL.read_text("utf-8"))
    migrated = ddl_tables("\n".join(f.read_text("utf-8") for f in sorted(MIGRATIONS.glob("V*.sql"))))
    own = {t for t in {*design, *migrated} if t.startswith(("bty_", "rsv_"))}
    tables = []
    for t in sorted(own | set(access)):
        a = access[t] if t in access else {"R": [], "W": []}
        tables.append(["n_industry", t, design.get(t) or migrated.get(t, ""), "；".join(sorted(a["R"])), "；".join(sorted(a["W"])),
                       " ".join(sorted(set(nodes[t]))) if t in nodes else "", "有" if t in design else "没有",
                       "共用表" if t.startswith("ind_") else "有" if t in migrated else "没有"])
    # ind_* 由餐饮与美业共用，建表不归美业迁移（V1 头部有说明）
    head_a = ["方法", "路径", "控制器方法", "服务方法", "零售接口", "平台接口", "读表", "写表", "Pocket", "命名"]
    head_t = ["库", "表", "用途", "谁读", "谁写", "节点", "设计DDL", "迁移脚本"]
    return {API_OUT: tsv([head_a] + apis), TABLE_OUT: tsv([head_t] + tables)}, apis, tables, stray


def main():
    check = "--check" in sys.argv
    outputs, apis, tables, stray = build()
    failed = []
    for path, text in outputs.items():
        if check:
            if not path.exists() or path.read_text("utf-8") != text:
                failed.append(f"{path.name} 与代码对不上，重跑本脚本")
        else:
            path.write_text(text, "utf-8")
    for r in tables:
        gone = [n for n, v in (("设计 DDL", r[6]), ("迁移脚本", r[7])) if v == "没有"]
        if (r[3] or r[4]) and gone:
            failed.append(f"代码用了 {r[1]}，{'、'.join(gone)}里没有")
    failed += [f"Pocket 在调 {p}，后端没有这个接口" for p in stray]
    print(f"接口 {len(apis)} 个（Pocket 在调 {sum(r[8] == '在调' for r in apis)}，命名不合规 {sum(r[9] != '合规' for r in apis)}）；表 {len(tables)} 张")
    for r in tables:
        if not r[4]:
            print(f"提示：{r[1]} 没有代码写" + ("，也没有代码读" if not r[3] else ""))
    for x in failed:
        print("不符：" + x)
    return 1 if check and failed else 0


if __name__ == "__main__":
    sys.exit(main())
