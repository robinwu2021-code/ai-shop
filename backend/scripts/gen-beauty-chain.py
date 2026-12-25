#!/usr/bin/env python3
"""美业接口清单、库表清单、对齐明细生成器：Controller 方法 → 服务方法 → Mapper 方法 → 表，以及调用的宿主接口。

范围：美业插件（backend-plugins/shop-industry-beauty）的 B 端、C 端接口与后台任务。
只读源码与 SQL 文件，不连库、不编译。

产出（docs/technical/）：
- 美业-接口清单.tsv：每个接口走到哪些服务、零售接口、平台接口，读写哪些行业库表，Pocket 有没有在调，命名合不合规。
- 美业-库表清单.tsv：每张行业库表谁读谁写、属于哪些节点、设计 DDL 与迁移脚本里有没有。
- 美业-对齐明细.tsv：把人写的 美业-节点映射.tsv（应有）与上面两份（实际）逐节点比，一行一项检查。

读法：
- 「读」「写」是**走得到**的表，不分支。同一个方法按参数走不同分支时，两边的表都会列出。
  所以「没列出」可以当没有，「列出」要再看代码。
- 只跟到本插件为止。经零售或平台接口改的表不在这里，看零售与平台自己的清单。

用法：POCKET_DIR=/path/to/pocket python3 backend/scripts/gen-beauty-chain.py [--check]
--check 不写文件，有任何一条「不符」就返回 1。除了清单与代码是否一致，还查：
C1 每个接口属于某个节点；C2 映射的接口都存在；C3 映射的表都存在；C4 每张表有节点写，或登记成问题；
C5 应写表与实际写表一致，差异都有问题号；C6 状态值能在代码里找到；C7 场景、流程、节点不断链；C8 每个问题有任务号或写明不做。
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
ALIGN_OUT = DOCS / "美业-对齐明细.tsv"
MAPPING = DOCS / "美业-节点映射.tsv"        # 人写的「应有」
SCENES, FLOWS = DOCS / "美业-场景清单.md", DOCS / "美业-节点清单与流程.md"
ISSUES, TASKS = DOCS / "美业-功能接口库表对齐.md", DOCS / "美业-任务清单.md"
HOST_APIS = (DOCS / "零售-接口改名对照.tsv", DOCS / "API清单/endpoints.tsv")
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
EVENTS = {                                   # 零售事件 → 美业处理它的方法
    "STORE_ORDER_PAID": "onPaid", "STORE_ORDER_CANCELLED": "onCancelled", "STORE_ORDER_REFUNDED": "onRefunded",
}
STATES = {                                   # 节点映射「状态」列的对象 → 状态常量在哪个类
    "预约": "BtyAppointment", "版本": "BtyAppointmentArrangement", "工单": "BtyWorkOrder", "任务": "BtyServiceTask",
    "步骤": "BtyServiceStep", "送审": "TradeState", "接待操作": "BtyReceptionOperation", "占用": "RsvBooking", "售后": "BtyServiceAftersale",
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
        self.outer = {}   # 内部类 → 外层类：内部类直接调外层的方法、用外层的字段
        for f, s in self.src.items():
            self.port_pkg.update((n, p) for p, n in re.findall(r"import ai\.neargo\.shop\.spi\.(\w+)\.(?:\w+\.)*(\w+Port)\b", s))
            m = re.search(r'@TableName\((?:value\s*=\s*)?"(\w+)"', s)
            if m:
                self.entity[f.stem] = m.group(1)
            for m in re.finditer(r"\b(class|interface|record)\s+(\w+)", s):
                at = s.find("{", m.start())
                self.cls.setdefault(m.group(2), (f, m.group(1), s[m.start():at], s[at:pair(s, at, "{", "}")]))
                if m.group(2) != f.stem:
                    self.outer.setdefault(m.group(2), f.stem)
        self.impl = {}
        for n, (_, kind, head, _) in self.cls.items():
            m = re.search(r"implements ([\w\s,.<>]+)", head)
            if m and kind == "class":
                for i in m.group(1).split(","):
                    self.impl.setdefault(i.strip().split("<")[0], n)
        self.fields = {n: self._fields(head + " " + body) for n, (_, _, head, body) in self.cls.items()}
        self.methods = {n: self._methods(blank_strings(body)) for n, (_, _, _, body) in self.cls.items()}
        # Controller 里给服务的小方法：at(门店).xxx()、service().xxx()
        self.returns = {(n, v): t for n, (_, _, _, body) in self.cls.items() for t, v in re.findall(r"\bprivate (\w+Service) (\w+)\(", body)}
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
                if not chain and call not in ix.methods.get(target, {}):
                    target = ix.outer.get(target, target)
                count = arity(body[m.end():pair(body, m.end() - 1, "(", ")") - 1])
                if target in ix.mappers:
                    merge(tables, self.mapper_tables(target, call, count))
                elif target in ix.port_pkg and target not in ix.impl:
                    ports.add(f"{target}.{call}")
                else:
                    impl = ix.impl.get(target, target)
                    if call in ix.methods.get(impl, {}):
                        self.follow(impl, call, count, stack + (key,), tables, ports, services, impl != cls)
            for via, call in re.findall(r"(?<![\w.])(\w+)\(\w+\)\.(\w+)\(", body):
                impl = ix.impl.get(ix.returns.get((cls, via)))
                if impl and call in ix.methods[impl]:
                    self.follow(impl, call, None, stack + (key,), tables, ports, services, True)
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
            at = self.ix.fields.get(at, {}).get(x) or self.ix.fields.get(self.ix.outer.get(at), {}).get(x) or self.ix.returns.get((at, x)) or (x if x in self.ix.cls else None)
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


def rows_of(path):
    return list(csv.DictReader(path.open(encoding="utf-8"), delimiter="\t")) if path.exists() else []


def pairs(text, sep):
    """「a=b；c=d」→ [(a, b…)]"""
    return [tuple(x.strip() for x in part.split(sep)) for part in text.split("；") if part.strip()]


def align(ix, tr, apis, known_tables):
    """节点映射（应有）对代码（实际）。返回 (明细行, 不符)"""
    api = {f"{r[0]} {r[1]}": r for r in apis}
    host = "\n".join(f.read_text("utf-8") for f in HOST_APIS)
    plugin = "\n".join(ix.src.values())
    out, failed, covered = [], [], set()
    for row in rows_of(MAPPING):
        node, done = row["节点"], row["状况"] == "已有"
        noted = {d[0]: d for d in pairs(row["差异"], "=")}
        used = set()

        def add(check, want, got, ok, verdict="", issue="", node=node, name=row["名称"]):
            if not ok and not issue:
                _, verdict, issue = noted.get(check, (check, verdict, ""))
                used.add(check)
                if not issue:
                    failed.append(f"{node} {check}：应有「{want}」，实际「{got}」，没有问题号")
            out.append([node, name, check, want, got, "一致" if ok else verdict, "" if ok else issue])

        writes, reads, ports, mine = set(), set(), set(), []
        for trigger in (x.strip() for x in row["接口或触发器"].split("；") if x.strip()):
            kind, _, name = trigger.partition(" ")
            if kind in ("零售", "平台"):
                verb, _, path = name.partition(" ")
                if not re.search(r"%s\t%s(?:\t|\n)" % (verb, re.escape(path)), host):
                    failed.append(f"C2 {node} 的 {name} 在零售与平台接口清单里没有")
                continue
            if trigger in api:
                mine.append(api[trigger])
                covered.add(trigger)
                r = api[trigger]
                reads |= set(r[6].split())
                writes |= set(r[7].split())
                ports |= set((r[4] + " " + r[5]).split())
                continue
            entry = {"事件": ("StoreSaleCheckout", EVENTS.get(name)), "任务": (name, "run")}.get(kind)
            if not entry or not entry[1] or entry[1] not in ix.methods.get(entry[0], {}):
                failed.append(f"C2 {node} 的「{trigger}」在代码里没有")
                continue
            t, p, _ = tr.trace(*entry)
            reads |= {k for k, v in t.items() if v == "R"}
            writes |= {k for k, v in t.items() if v == "W"}
            ports |= p
        add("接口", row["接口或触发器"] or "要有", "有" if row["接口或触发器"] else "没有", bool(row["接口或触发器"]), "缺")

        want = set(row["写表"].split())
        by_way = {t for d in pairs(row["顺带写表"], "=") for t in d[0].split()}
        for t in (want | by_way | set(row["读表"].split())) - known_tables:
            failed.append(f"C3 {node} 的表 {t} 在设计 DDL 与迁移里都没有")
        for t in sorted(by_way - writes):
            failed.append(f"C5 {node} 登记顺带写 {t}，代码走不到，该删")
        if want or writes:
            got = writes - by_way
            add("写表", " ".join(sorted(want)) or "不写", " ".join(sorted(got)) or "不写", want == got, "缺" if want - got else "多")
        if done and row["读表"]:
            need = set(row["读表"].split())
            add("读表", " ".join(sorted(need)), " ".join(sorted(need & (reads | writes))), need <= reads | writes, "缺")
        if row["零售接口"]:
            need = row["零售接口"].removeprefix("平台 ")
            add("零售或平台接口", need, need if need in ports else "没调", need in ports, "缺")
        if done:
            for obj, value in (x.split(":") for x in row["状态"].split()):
                body = ix.cls[STATES[obj]][3]
                constant = re.search(r'static final String \w+ = "%s"' % value, body)
                if not constant and not re.search(r"""["']%s["']""" % value, plugin):
                    failed.append(f"C6 {node} 的状态 {obj} {value} 在代码里没有")
                add("状态", f"{obj} {value}", "常量" if constant else "字面量", bool(constant), "不符", "Q19")
        for r in mine:
            path, mp = f"{r[0]} {r[1]}", r[1].startswith("/mp")
            if row["端"] != "—" and r[8] != "在调":
                add("H5" if mp else "端", path, "没有页面在调", False, "未接")
            if r[9] != "合规":
                add("命名", "合规", f"{path}：{r[9]}", False, "不符", "Q07")
        for d in noted.values():
            if d[0] in used:
                continue
            if d[0] in ("写表", "接口") and done and d[1] != "多" or d[0] in ("端", "H5") and d[1] == "未接" and mine:
                failed.append(f"{node} 登记了「{'='.join(d)}」，代码已经对上，该删")
            out.append([node, row["名称"], d[0], "见问题", "见问题", d[1], d[2]])
    failed += [f"C1 {k} 不属于任何节点" for k in api if k not in covered]
    return out, failed


def links(details, tables):
    """C4、C7、C8：文档之间不断链"""
    failed = []
    scene, flow, node = (SCENES.read_text("utf-8"), FLOWS.read_text("utf-8"), rows_of(MAPPING))
    defined = set(re.findall(r"(?m)^\| (N\d{3}) ", flow))
    for x in sorted(defined ^ {r["节点"] for r in node}):
        failed.append(f"C7 {x} 只在{'节点清单' if x in defined else '节点映射'}里有")
    parts = {m.group(1): m.group(2) for m in re.finditer(r"(?ms)^### (F\d\d) (.*?)(?=^##)", flow)}
    where = {f: set(re.findall(r"S\d\d", (re.search(r"(?m)^场景：(.*)$", t) or [""])[0])) for f, t in parts.items()}
    # 功能号也有 F 开头的，只取「流程」那一列
    scenes = {m.group(1): set(re.findall(r"F\d\d", m.group(0).split("|")[5])) for m in re.finditer(r"(?m)^\| (S\d\d) \|.*$", scene)}
    for s, fs in scenes.items():
        for f in fs:
            if f not in parts:
                failed.append(f"C7 {s} 的流程 {f} 没有写")
            elif s not in where[f]:
                failed.append(f"C7 {s} 归 {f}，{f} 的「场景」里没列")
    failed += [f"C7 {f} 列了 {s}，场景清单没归到它" for f, ss in where.items() for s in ss if f not in scenes.get(s, ())]
    inflow = set(re.findall(r"N\d{3}", "".join(parts.values())))
    failed += [f"C7 流程用了没定义的 {n}" for n in sorted(inflow - defined)]
    failed += [f"C7 {n} 不在任何流程里" for n in sorted(defined - inflow)]

    text = ISSUES.read_text("utf-8") if ISSUES.exists() else ""
    issues = {m.group(1): m.group(0) for m in re.finditer(r"(?m)^\| (Q\d\d) \|.*$", text)}
    tasks = set(re.findall(r"(?m)^\| (\d\.\d+)[ （]", TASKS.read_text("utf-8")))
    for q, line in issues.items():
        last = line.rstrip(" |").split("|")[-1]
        ids = re.findall(r"\b\d\.\d+\b", last)
        failed += [f"C8 {q} 的任务 {t} 在任务清单里没有" for t in ids if t not in tasks]
        if not ids and "不做" not in last:
            failed.append(f"C8 {q} 没有任务号，也没写不做的理由")
    failed += [f"C8 明细用了 {q}，对齐文档没列" for q in sorted({r[6] for r in details if r[6]} - set(issues))]
    planned = {t for r in node for t in f"{r['写表']}".split()}
    for t in (r[1] for r in tables if r[1].startswith(("bty_", "rsv_"))):
        if t not in planned and t not in "".join(issues.values()):
            failed.append(f"C4 {t} 没有节点写它，也没登记成问题")
    return failed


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
    for row in rows_of(MAPPING):
        for t in f"{row['读表']} {row['写表']}".split():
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
    head_d = ["节点", "名称", "检查", "应有", "实际", "判定", "问题"]
    details, failed = align(ix, tr, apis, set(design) | set(migrated))
    failed += links(details, tables) + [f"Pocket 在调 {p}，后端没有这个接口" for p in stray]
    return {API_OUT: tsv([head_a] + apis), TABLE_OUT: tsv([head_t] + tables), ALIGN_OUT: tsv([head_d] + details)}, apis, tables, details, failed


def main():
    check = "--check" in sys.argv
    outputs, apis, tables, details, failed = build()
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
    print(f"接口 {len(apis)} 个（Pocket 在调 {sum(r[8] == '在调' for r in apis)}，命名不合规 {sum(r[9] != '合规' for r in apis)}）；表 {len(tables)} 张")
    print("对齐 %d 项：" % len(details) + "，".join(f"{k} {n}" for k, n in collections.Counter(r[5] for r in details).most_common()))
    for r in tables:
        if not r[4]:
            print(f"提示：{r[1]} 没有代码写" + ("，也没有代码读" if not r[3] else ""))
    for x in failed:
        print("不符：" + x)
    return 1 if check and failed else 0


if __name__ == "__main__":
    sys.exit(main())
