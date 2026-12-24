#!/usr/bin/env python3
"""零售调用链生成器：Pocket 页面 → API → Controller 方法 → Service 方法 → Mapper 方法 → 表。

范围：Pocket（`../pocket/android`）里除美业（feature/beauty）、餐饮（feature/dine）以外的全部 Screen，
即零售与三业共用的收银、订单、商品、库存、会员、营销、开票、交班等页面（README §1 写口径）。

做法（只读源码，不连库）：
- 页面 → API：Kotlin 轻量类型追踪。从 Screen 函数体出发，认 `koinInject<T>()`、`remember { T(...) }`、
  参数与属性的声明类型，沿 `变量.方法(` 进到实现类（接口取非 Fake 的实现）的同名方法，
  再沿该方法里的字段调用往下，最多 10 层；到达的 `ApiRequest` 调用点即该页的接口。
  NavHost 里 `composable<XRoute> { … }` 块中、Screen 之外的调用也算进该页。
  `LaunchedEffect` / `produceState` / `init` 里可达的记为「首屏」，其余记为「操作」。
- API → 表：复用 `gen-api-db-map.py` 的索引，Controller 方法体 → 服务方法（逐层，记录经过的服务方法）→ Mapper 方法 → 表。
- 分层清单与关联键遵循 [整理策略](../../docs/technical/交易开发清单/00-整理策略.md) §3。

用法：python3 backend/scripts/gen-retail-chain.py [--check]
在工作树里跑：POCKET_DIR=/path/to/pocket python3 backend/scripts/gen-retail-chain.py
"""
import collections
import importlib.util
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs/technical/交易开发清单/70-零售调用链"
# 在工作树里跑时用 POCKET_DIR 指到 pocket 仓库（同 gen-api-catalog.py）
POCKET_REPO = Path(os.environ.get("POCKET_DIR") or ROOT / ".." / "pocket").resolve()
POCKET = POCKET_REPO / "android"
NAV = POCKET / "app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt"
MATRIX = POCKET_REPO / "docs" / "手持收银机v58页面与套餐功能矩阵-2026-11-25.csv"
CODES = OUT / "页面编号.tsv"          # 人工维护：模块/Screen → 原型编号、页面名（生成器只读）
EXCLUDED_MODULES = {"feature/beauty", "feature/dine"}
MODULE_GROUP = {
    "feature/sale": "收银", "feature/orders": "订单与退款", "feature/goods": "商品", "feature/inventory": "库存",
    "feature/members": "会员", "feature/promos": "营销", "feature/invoice": "开票", "feature/shift": "交班",
    "feature/mall": "套餐与商城", "feature/reports": "报表", "feature/store": "门店", "feature/staff": "员工",
    "feature/chain": "连锁", "feature/home": "首页", "app/src": "首页",
    "feature/auth": "公共·登录", "feature/activation": "公共·激活", "feature/onboarding": "公共·开通",
    "feature/device": "公共·设备", "feature/printer": "公共·打印", "feature/system": "公共·系统",
}
PREFIX = "ai.neargo.shop."


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, ROOT / "backend/scripts" / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


inv = load("trade_inv", "trade-dev-inventory.py")
inv.POCKET = str(POCKET)        # 两边读同一份 Pocket 源码
dbmap = load("api_db_map", "gen-api-db-map.py")


# ================================================================ Kotlin 索引
def braces(text, i):
    """从 i 起第一个 '{' 到配对 '}'（含），返回 (起, 止)；字符串里的括号忽略"""
    j = text.find("{", i)
    if j < 0:
        return i, i
    d, x, n = 0, j, len(text)
    in_str = False
    while x < n:
        c = text[x]
        if in_str:
            if c == "\\":
                x += 1
            elif c == '"':
                in_str = False
        elif c == '"':
            in_str = True
        elif c == "{":
            d += 1
        elif c == "}":
            d -= 1
            if d == 0:
                return j, x + 1
        x += 1
    return j, n


def expr_end(t, i):
    """表达式体的结尾：括号配平后遇到换行，且下一行不是以 . ?: 等续行开头。
    `fun f(): T =` 之后换行才写表达式的，先跳过开头的空白，否则函数体会被算成空的。"""
    depth, n = 0, len(t)
    while i < n and t[i] in " \t\r\n":
        i += 1
    while i < n:
        c = t[i]
        if c == '"':
            j = i + 1
            while j < n and t[j] != '"' and t[j] != "\n":
                j += 2 if t[j] == "\\" else 1
            i = j
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth < 0:
                return i
        elif c == "\n" and depth <= 0 and not re.match(r"\n\s*(?:\.|\?\.|\?:|&&|\|\||\+|-(?!>))", t[i:i + 40]):
            return i
        i += 1
    return n


def strip_kt_comments(t):
    t = re.sub(r"/\*[\s\S]*?\*/", lambda m: re.sub(r"[^\n]", " ", m.group(0)), t)
    return re.sub(r"(?m)//[^\n]*", lambda m: " " * len(m.group(0)), t)


TYPE_REF = r"(?:[a-z_]\w*\.)*[A-Z][\w.]*"      # 类型可以写全名：ai.neargo.….NotificationSource
TYPE_DECL = re.compile(r"\b(?:(?:data|sealed|abstract|open|private|internal|enum|inner|fun)\s+)*"
                       r"(class|interface|object)\s+(\w+)")
ANON_DECL = re.compile(r"(?<!companion )\bobject\s*:")       # 匿名对象：object : 接口 { … }
FUN_DECL = re.compile(r"\bfun\s+(?:<[^>]*>\s*)?(?:([\w.]+)\.)?(\w+)\s*\(")
DECL_TYPE = re.compile(r"\b(\w+)\s*:\s*(" + TYPE_REF + ")")
INJECT = re.compile(r"\b(?:val|var)\s+(\w+)(?:\s*:\s*[\w.<>?]+)?\s*(?:=|by)\s*(?:remember\s*(?:\([^)]*\))?\s*\{\s*)?"
                    r"(?:koinInject|inject|get|getKoin\(\)\.get)\s*<\s*([\w.]+)\s*>")
INJECT_PROP = re.compile(INJECT.pattern + r"\s*\(\s*\)\s*\.(\w+)\b(?!\s*\()")
CTOR = re.compile(r"\b(?:val|var)\s+(\w+)(?:\s*:\s*[\w.<>?]+)?\s*=\s*(?:remember\s*(?:\([^)]*\))?\s*\{\s*)?([A-Z]\w*)\s*\(")
GETALL = re.compile(r"getAll\s*<\s*([\w.]+)\s*>")
PROVIDER = re.compile(r"(?<![\w.])(?:single|factory|scoped|viewModel)\s*(?:<[^>{}()]*>)?\s*(?:\((?:[^(){}]|\([^(){}]*\))*\))?\s*\{")


def supers_of(head):
    """类型头（名字之后、类体之前）→ 父类型名。去掉类型参数与主构造器的括号，剩下 ": A, B(...)" 才是父类型"""
    h = re.sub(r"^\s*<[^>]*>", "", head)
    depth, flat = 0, []
    for ch in h:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0:
            flat.append(ch)
    out = set()
    sm = re.search(r":\s*([^{]+)$", "".join(flat).strip())
    if sm:
        for sup in sm.group(1).split(","):
            sup = sup.strip().split("<")[0].split(".")[-1].split()[0] if sup.strip() else ""
            if sup and sup[0].isupper():
                out.add(sup)
    return out


class Kt:
    def __init__(self):
        self.types = {}            # 名 → dict(file, module, supers, fields{名:类型}, funs{名:[函数]}, span, text, outer)
        self.top = collections.defaultdict(list)   # 顶层函数名 → [函数]
        self.funs = collections.defaultdict(list)  # 文件 → [函数]（类方法、匿名对象里的方法、顶层函数都在）
        self.fun_by_pos = {}       # (文件, 声明位置) → 函数
        self.files = {}
        self.spans = collections.defaultdict(list)     # 文件 → [(体起, 体止, 类型键)]
        self.bindings = collections.defaultdict(set)   # 接口 → Koin 绑定的实现
        self.providers = collections.defaultdict(list)  # 类型 → 构造它的 Koin 装配块 [(module, 文件, 起, 止)]
        self._ext = []
        self._impls, self._owners = {}, {}
        for base in ("core", "feature", "app"):
            for dp, dn, fn in os.walk(POCKET / base):
                dn[:] = [d for d in dn if d not in ("build", "test", "androidTest", ".gradle")]
                for f in fn:
                    if not f.endswith(".kt"):
                        continue
                    full = Path(dp) / f
                    rel = str(full.relative_to(POCKET))
                    if "/src/main/" not in rel:
                        continue
                    self._file(rel, strip_kt_comments(full.read_text(encoding="utf-8")))
        # 扩展函数挂到接收者类型上；接收者可能定义在后读到的文件里，所以等全部读完再挂
        for F in self._ext:
            k = self.key(F["recv"], F["module"])
            F["recv"] = k if k in self.types else None
            if F["recv"]:
                self.types[k]["funs"][F["name"]].append(F)
        # 匿名对象看得见所在函数的形参与局部变量；所在函数是扩展函数时，接收者也是它的隐式接收者
        for info in self.types.values():
            if info.get("anon"):
                F = self.fun_at(info["file"], info["span"][0])
                info["closure"] = F
                info["recv"] = F["recv"] if F else None

    def _file(self, rel, t):
        module = "/".join(rel.split("/")[:2])
        self.files[rel] = t
        spans = []

        def add(name, head, body, anon=False):
            fields = {}
            for fm in DECL_TYPE.finditer(head):
                fields.setdefault(fm.group(1), fm.group(2).split(".")[-1])
            info = {"file": rel, "module": module, "supers": supers_of(head), "fields": fields, "head": head,
                    "funs": collections.defaultdict(list), "span": body, "text": t, "anon": anon, "outer": None}
            if name in self.types and self.types[name]["module"] != module:
                first = self.types[name]
                self.types.setdefault(name + "@" + first["module"], first)
                name = name + "@" + module      # 同名类在不同模块（如 mall 与 orders 各有 OrdersController）
            self.types.setdefault(name, info)
            if self.types[name] is info:
                spans.append((body[0], body[1], name))

        for m in TYPE_DECL.finditer(t):
            head_end = t.find("{", m.end())
            # 无类体（data class X(...)）：头一直到行尾或下一个声明
            stop = re.search(r"\n(?=\S)", t[m.end():])
            plain_end = m.end() + (stop.start() if stop else len(t) - m.end())
            if head_end < 0 or head_end > plain_end and not t[m.end():head_end].count("("):
                head, body = t[m.end():plain_end], (plain_end, plain_end)
            else:
                # 主构造器括号可能跨行，类体是头之后的第一个 '{'
                depth, x = 0, m.end()
                while x < len(t):
                    c = t[x]
                    if c == "(":
                        depth += 1
                    elif c == ")":
                        depth -= 1
                    elif c == "{" and depth == 0:
                        break
                    elif c == "\n" and depth == 0 and re.match(r"\n\s*(?:@|fun |class |interface |object |val |private |internal )", t[x:x + 30]):
                        break
                    x += 1
                head = t[m.end():x]
                body = braces(t, x) if x < len(t) and t[x] == "{" else (x, x)
            add(m.group(2), head, body)
        # 匿名对象当成一个类型：父类型是它实现的接口，这样「接口变量.方法」能分派进来
        for m in ANON_DECL.finditer(t):
            depth, x = 0, m.end()
            while x < len(t) and x < m.end() + 400:
                c = t[x]
                if c == "(":
                    depth += 1
                elif c == ")":
                    depth -= 1
                elif c == "{" and depth == 0:
                    break
                x += 1
            if x >= len(t) or t[x] != "{":
                continue
            add(f"Anon_{Path(rel).stem}_{t[:m.start()].count(chr(10)) + 1}", ":" + t[m.end():x], braces(t, x), anon=True)
        for s0, s1, name in spans:
            outer = [(o1 - o0, oname) for o0, o1, oname in spans if o0 < s0 and s1 <= o1]
            self.types[name]["outer"] = min(outer)[1] if outer else None
        self.spans[rel] = spans
        # 类体里的属性
        for s0, s1, name in spans:
            info = self.types[name]
            seg = t[s0:s1]
            for fm in re.finditer(r"\b(?:val|var)\s+(\w+)\s*:\s*(" + TYPE_REF + ")", seg):
                info["fields"].setdefault(fm.group(1), fm.group(2).split(".")[-1])
            for fm in INJECT.finditer(seg):
                info["fields"].setdefault(fm.group(1), fm.group(2).split(".")[-1])
            for fm in CTOR.finditer(seg):
                info["fields"].setdefault(fm.group(1), fm.group(2))
        for m in FUN_DECL.finditer(t):
            name = m.group(2)
            # 参数表结束后：'{' 体或 '=' 表达式体
            depth, x = 1, m.end()
            while x < len(t) and depth:
                depth += {"(": 1, ")": -1}.get(t[x], 0)
                x += 1
            params = t[m.end():x - 1]
            rest = re.match(r"\s*(?::\s*[\w.<>?, ]+?)?\s*(\{|=)", t[x:x + 200])
            if not rest:
                body = (x, x)
            elif rest.group(1) == "{":
                body = braces(t, x)
            else:
                body = (x, expr_end(t, x + rest.end()))
            inside = [(s1 - s0, cname) for s0, s1, cname in spans if s0 < m.start() < s1]
            F = {"cls": min(inside)[1] if inside else None, "name": name, "b0": body[0], "b1": body[1], "params": params,
                 "st": m.start(), "rel": rel, "module": module, "recv": None,
                 "private": bool(re.search(r"\bprivate\s+(?:\w+\s+)*$", t[max(0, m.start() - 60):m.start()]))}
            self.funs[rel].append(F)
            self.fun_by_pos[(rel, F["st"])] = F
            if m.group(1):           # 扩展函数：挂在接收者类型上，同时按名字当顶层函数
                F["recv"] = m.group(1).split(".")[-1]
                self._ext.append(F)
                self.top[name].append(F)
            elif F["cls"]:
                self.types[F["cls"]]["funs"][name].append(F)
            else:
                self.top[name].append(F)
        for m in re.finditer(r"\b(?:single|factory|scoped)\s*<\s*([\w.]+)\s*>\s*\{\s*([A-Z]\w*)\s*\(", t):
            self.bindings[m.group(1).split(".")[-1]].add(m.group(2))
        for m in PROVIDER.finditer(t):
            b0, b1 = braces(t, m.end() - 1)
            for made in set(re.findall(r"(?<![\w.])([A-Z]\w*)\s*\(", t[b0:b1])):
                self.providers[made].append((module, rel, b0, b1))

    def key(self, name, module):
        """类型名 → 索引键：同名类按调用方所在模块取"""
        k = name + "@" + module
        return k if k in self.types else name

    def impls(self, t):
        """类型 → 运行时可能的实现（接口取非 Fake 实现与 Koin 绑定）"""
        if t not in self._impls:
            self._impls[t] = self._impls_of(t)
        return self._impls[t]

    def _impls_of(self, t):
        if t not in self.types:
            return []
        out = {t}
        if re.search(r"\binterface\s+" + t.split("@")[0] + r"\b", self.types[t]["text"]):
            out = set()
        bare = t.split("@")[0]
        for n, info in self.types.items():
            if bare in info["supers"]:
                out.add(n)
        out |= self.bindings.get(t, set())
        return sorted(n for n in out if n in self.types and "Fake" not in n and "/fake/" not in self.types[n]["file"].lower())

    def owners(self, cls, meth, seen=None):
        """方法所在的类：本类没有就沿父类型找（继承来的 load() 等）"""
        if seen is None:
            if (cls, meth) not in self._owners:
                self._owners[(cls, meth)] = self._owners_of(cls, meth, set())
            return self._owners[(cls, meth)]
        return self._owners_of(cls, meth, seen)

    def _owners_of(self, cls, meth, seen):
        info = self.types.get(cls)
        if not info:
            return []
        if meth in info["funs"]:
            return [cls]
        seen = seen | {cls}
        out = []
        for sup in sorted(info["supers"]):
            sup = self.key(sup, info["module"])
            if sup not in seen:
                out += self._owners_of(sup, meth, seen)
        return out

    def fun_at(self, rel, pos):
        """文件位置 → 包住它的最内层函数。按位置而不是按行：
        `override suspend fun list() = client.request(ApiRequest(…))` 这种声明与请求同在一行的，按行首会落到函数外面"""
        best = None
        for F in self.funs.get(rel, []):
            if F["st"] <= pos < F["b1"] and (best is None or F["st"] > best["st"]):
                best = F
        return best


EFFECT = re.compile(r"\b(?:LaunchedEffect|produceState|DisposableEffect|init)\b[^{]*\{")
# Pocket 端的公共上下文：零售库存、会员与营销的每个请求先经它取行业端会话头（EndContext.headers），
# 它自己会调 entitlements / end-sessions。展开的话这两个接口与它们的表会挂到几乎所有页面上；
# 链路在这里截断（同服务端的 CONTEXT_CLASSES）；它调的两个接口因此不出现在各页面名下，README 里还没有单列（待补）。
KT_CONTEXT_CLASSES = {"EndContext"}


class PageTracer:
    """先建调用图（节点 = 类方法 / 顶层函数 / 一段函数体），再按页做广度遍历；缓存只存节点的直接边，不存可达结果。
    类方法节点带「进来时的实际类型」：父类或接口默认方法里不带接收者的调用，按这个类型找覆写的实现"""

    MAX_DEPTH = 10

    def __init__(self, kt, sites):
        self.kt = kt
        self.sites = sites      # (文件, 函数声明位置) → [调用点]
        self.edges = {}
        self.blocks = {}

    @staticmethod
    def decls(text, params, types, env):
        for fm in DECL_TYPE.finditer(params):
            env[fm.group(1)] = fm.group(2).split(".")[-1]
        for fm in INJECT.finditer(text):
            env[fm.group(1)] = fm.group(2).split(".")[-1]
        for fm in CTOR.finditer(text):
            if fm.group(2) in types:
                env[fm.group(1)] = fm.group(2)
        for fm in re.finditer(r"\b(?:val|var)\s+(\w+)\s*:\s*(" + TYPE_REF + ")", text):
            env.setdefault(fm.group(1), fm.group(2).split(".")[-1])
        for fm in re.finditer(r"\b(?:val|var)\s+(\w+)\s*=\s*remember\s*(?:\([^)]*\))?\s*\{[^}]*?\?:\s*(\w+)\s*\}", text):
            if fm.group(2) in env:
                env[fm.group(1)] = env[fm.group(2)]
        # `val wallet = koinInject<CardCheckout>().wallet`：变量是那个属性的类型，不是 CardCheckout
        for fm in INJECT_PROP.finditer(text):
            owner = types.get(fm.group(2).split(".")[-1])
            env.pop(fm.group(1), None)
            if owner and fm.group(3) in owner["fields"]:
                env[fm.group(1)] = owner["fields"][fm.group(3)]
        # 别名：`val w = wallet ?: return`
        for fm in re.finditer(r"\b(?:val|var)\s+(\w+)\s*=\s*(\w+)\s*(?:\?:|\n)", text):
            if fm.group(2) in env:
                env.setdefault(fm.group(1), env[fm.group(2)])

    def lexical(self, cls):
        """本类 → 外层类 → …（嵌套类、匿名对象看得见外层的属性与方法）"""
        out = []
        while cls in self.kt.types and cls not in out:
            out.append(cls)
            cls = self.kt.types[cls]["outer"]
        return out

    def local_types(self, text, params, cls):
        env = {}
        for c in reversed(self.lexical(cls)):
            info = self.kt.types[c]
            cl = info.get("closure")
            if cl:      # 匿名对象：所在函数的形参与局部变量
                self.decls(self.kt.files[cl["rel"]][cl["b0"]:cl["b1"]], cl["params"], self.kt.types, env)
            env.update(info["fields"])
        self.decls(text, params, self.kt.types, env)
        return env

    def dispatch(self, t, meth):
        return {("m", owner, meth, impl) for impl in (self.kt.impls(t) or [t]) for owner in self.kt.owners(impl, meth)}

    def body_edges(self, module, rel, b0, b1, params, cls, dyn=None, recv=None, env=None):
        text = self.kt.files[rel][b0:b1]
        env = env if env is not None else self.local_types(text, params, cls)
        # 隐式接收者：实际类型（或本类）→ 外层类 → 扩展函数的接收者
        chain = []
        for i, c in enumerate(self.lexical(cls)):
            chain.append(dyn if i == 0 and dyn else c)
            if self.kt.types[c].get("recv"):
                chain.append(self.kt.types[c]["recv"])
        if recv:
            chain.append(recv)
        out = set()
        for m in re.finditer(r"\b(\w+)(?:\?\.|\.|::)(\w+)\b", text):
            var, meth = m.group(1), m.group(2)
            t = env.get(var)
            if t is None and var[0].isupper() and var in self.kt.types:
                t = var             # object 单例或伴生
            if t is None and var == "this" and chain:
                t = chain[0]
            if not t:
                continue
            out |= self.dispatch(self.kt.key(t, module), meth)
        for t in GETALL.findall(text):
            for impl in self.kt.impls(self.kt.key(t.split(".")[-1], module)):
                for meth in set(re.findall(r"\.(\w+)\s*\(", text)):
                    if meth in self.kt.types[impl]["funs"]:
                        out.add(("m", impl, meth, impl))
        for m in re.finditer(r"(?<![\w.])(\w+)\s*[({]|(?<![\w.:)\]])::(\w+)", text):
            name = m.group(1) or m.group(2)
            hit = set()
            for r in chain:
                hit = self.dispatch(r, name)
                if hit:
                    break
            if hit:
                out |= hit
            elif name in self.kt.top:
                defs = self.kt.top[name]
                same = [F for F in defs if F["module"] == module] or (defs if len(defs) == 1 else [])
                for F in same:
                    out.add(("t", (F["rel"], F["st"]), name))
            elif m.group(1) and name in self.kt.types and self.kt.key(name, module) != cls:
                k = self.kt.key(name, module)
                out.add(("m", k, "<init>", k))   # 构造即运行 init 块
        return out

    def provided(self, cls):
        """Koin 装配块里交给这个类的顶层函数（`single { X(get(), remoteSummary(get())) }`、`{ a -> ownCash(koin, a) }`）：
        装配时传进去、由 X 的方法调用，算作 X 的每个方法都可达（偏多）"""
        bare = cls.split("@")[0]
        if bare not in self.blocks:
            out = set()
            for module, rel, b0, b1 in self.kt.providers.get(bare, []):
                out |= {e for e in self.body_edges(module, rel, b0, b1, "", None) if e[0] == "t"}
            self.blocks[bare] = out
        return self.blocks[bare]

    def succ(self, node):
        if node in self.edges:
            return self.edges[node]
        sites, nxt = set(), set()
        module = (self.kt.types.get(node[1]) or {}).get("module") if node[0] == "m" else self.kt.fun_by_pos[node[1]]["module"]
        if module in EXCLUDED_MODULES or (node[0] == "m" and node[1].split("@")[0] in KT_CONTEXT_CLASSES):
            # 行业模块（美业、餐饮）对共用接口的实现不进零售链；公共上下文不展开
            self.edges[node] = (sites, nxt)
            return self.edges[node]
        if node[0] == "m":
            _k, cls, meth, dyn = node
            info = self.kt.types.get(cls)
            if info:
                if meth == "<init>":
                    seg0, seg1 = info["span"]
                    for im in re.finditer(r"\binit\s*\{", info["text"][seg0:seg1]):
                        b0, b1 = braces(info["text"], seg0 + im.start())
                        nxt |= self.body_edges(info["module"], info["file"], b0, b1, "", cls, dyn)
                else:
                    for F in info["funs"].get(meth, []):
                        sites |= set(self.sites.get((F["rel"], F["st"]), []))
                        nxt |= self.body_edges(F["module"], F["rel"], F["b0"], F["b1"], F["params"], cls, dyn)
                    nxt |= self.provided(cls) | self.provided(dyn)
        elif node[0] == "t":
            F = self.kt.fun_by_pos[node[1]]
            sites |= set(self.sites.get(node[1], []))
            nxt |= self.body_edges(F["module"], F["rel"], F["b0"], F["b1"], F["params"], F["cls"], None, F["recv"])
        self.edges[node] = (sites, nxt)
        return self.edges[node]

    def reach(self, start, visited=None):
        found, seen, frontier = set(), set(start), list(start)
        for _ in range(self.MAX_DEPTH):
            nxt = []
            for n in frontier:
                s, e = self.succ(n)
                found |= s
                for x in e:
                    if x not in seen:
                        seen.add(x)
                        nxt.append(x)
            frontier = nxt
        if visited is not None:
            visited |= seen
        return found

    def page(self, module, rel, b0, b1, params):
        """返回 (首屏调用点, 全部调用点, 经过的节点)"""
        text = self.kt.files[rel]
        env = self.local_types(text[b0:b1], params, None)
        visited = set()
        allc = self.reach(self.body_edges(module, rel, b0, b1, params, None, env=env), visited)
        first = set()
        for m in EFFECT.finditer(text, b0, b1):
            e0, e1 = braces(text, m.end() - 1)
            first |= self.reach(self.body_edges(module, rel, e0, e1, params, None, env=env))
        return first, allc, visited


# ================================================================ 请求调用点
def split_top(s, angle=False):
    """按顶层逗号切；括号、字符串里的逗号不算。angle=True 时尖括号也算括号（形参表里的 Map<String, String>）"""
    out, depth, cur, i, n = [], 0, [], 0, len(s)
    while i < n:
        c = s[i]
        if c == '"':
            j = i + 1
            while j < n and s[j] != '"':
                j += 2 if s[j] == "\\" else 1
            cur.append(s[i:j + 1])
            i = j + 1
            continue
        if c in "([{" or (angle and c == "<"):
            depth += 1
        elif c in ")]}" or (angle and c == ">" and s[i - 1:i] != "-"):
            depth -= 1
        elif c == "," and depth == 0:
            out.append("".join(cur).strip())
            cur = []
            i += 1
            continue
        cur.append(c)
        i += 1
    if "".join(cur).strip():
        out.append("".join(cur).strip())
    return out


def call_args(t, i):
    """t[i] 是 '(' 之后的第一个字符 → (实参列表, 右括号之后的位置)"""
    depth, x, n = 1, i, len(t)
    while x < n and depth:
        c = t[x]
        if c == '"':
            x += 1
            while x < n and t[x] != '"':
                x += 2 if t[x] == "\\" else 1
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        x += 1
    return split_top(t[i:x - 1]), x


STR = re.compile(r'"((?:[^"\\]|\\.)*)"')
PLAIN = re.compile(r'"([^"$\\]*)"')
CONST = re.compile(r'\b(?:const\s+)?va[lr]\s+(\w+)\s*(?::\s*String)?\s*=\s*"((?:[^"\\]|\\.)*)"')
VERBS = r"GET|POST|PUT|DELETE|PATCH"


class CallSites:
    """`ApiRequest(…)` 调用点 → (方法, 路径模板)。路径与方法按 Kotlin 的写法求值，认这几种：
    - 字面量与 `$常量` 插值；常量按作用域取（一个文件里每个类各有一个 `PATH` 时取本类的）
    - 路径或方法是所在函数的形参（封装的请求函数）：到每个调用处按位置 / 具名 / 默认值取实参，调用点记在调用处
    - 字面量里插了形参（`"/biz/order/$no/$action"`）：全部调用处都传纯字面量时按调用处展开，否则记 `{}`
    - `template = "…"` 有就以它为准
    - 局部变量（`val (path, body) = if (…) "/a" to … else "/b" to …`）、返回路径的小函数、`"…" + x` 拼接
    求不出来的记进 unresolved，不猜"""

    MAX_DEPTH = 3

    def __init__(self, kt):
        self.kt = kt
        self.consts = collections.defaultdict(list)     # 文件 → [(位置, 名, 字面量内容)]
        self.global_consts = collections.defaultdict(set)
        for rel, t in kt.files.items():
            for m in CONST.finditer(t):
                self.consts[rel].append((m.start(), m.group(1), m.group(2)))
                self.global_consts[m.group(1)].add((rel, m.start(), m.group(2)))
        self.unresolved = []
        self.calls = []
        self.seen = set()
        for rel in sorted(kt.files):
            self._file(rel)

    # ---- 形参
    def plist(self, F):
        if "plist" not in F:
            out = []
            for p in split_top(F["params"], angle=True):
                m = re.match(r"(?:@\w+(?:\([^)]*\))?\s*)*(?:(?:private|public|internal|protected|override|vararg|noinline|crossinline|val|var)\s+)*(\w+)\s*:", p)
                if not m:
                    continue
                depth, default = 0, None
                for i, c in enumerate(p):
                    if c in "([{<":
                        depth += 1
                    elif c in ")]}" or (c == ">" and p[i - 1:i] != "-"):
                        depth -= 1
                    elif c == "=" and depth == 0 and p[i + 1:i + 2] != "=":
                        default = p[i + 1:].strip()
                        break
                out.append((m.group(1), default))
            F["plist"] = out
        return F["plist"]

    def callers(self, F):
        """调用 F 的地方。成员函数只认本类范围里不带接收者的调用；顶层函数认本文件，非 private 且全工程只有一个同名的再认其他文件"""
        if "callers" in F:
            return F["callers"]
        pat = re.compile(r"(?<![\w.])(?:this\.)?" + re.escape(F["name"]) + r"\s*(?:<[^<>()]*>)?\s*\(")
        ranges = []
        if F["cls"]:
            ranges.append((F["rel"],) + tuple(self.kt.types[F["cls"]]["span"]))
        else:
            ranges.append((F["rel"], 0, len(self.kt.files[F["rel"]])))
            if not F["private"] and len(self.kt.top.get(F["name"], [])) == 1:
                ranges += [(r, 0, len(t)) for r, t in self.kt.files.items() if r != F["rel"] and F["name"] in t]
        out = []
        for rel, s0, s1 in ranges:
            t = self.kt.files[rel]
            for m in pat.finditer(t, s0, s1):
                if re.search(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?$", t[max(0, m.start() - 80):m.start()]):
                    continue        # 声明本身（含同名重载的声明）
                G = self.kt.fun_at(rel, m.start())
                if G is F:
                    continue
                args, _end = call_args(t, m.end())
                bound, i, plist = {}, 0, self.plist(F)
                for a in args:
                    nm = re.match(r"(\w+)\s*=(?!=)\s*(.*)$", a, re.S)
                    if nm and any(p[0] == nm.group(1) for p in plist):
                        bound[nm.group(1)] = nm.group(2)
                    elif i < len(plist):
                        bound[plist[i][0]] = a
                        i += 1
                out.append({"rel": rel, "pos": m.start(), "fn": G, "bound": bound})
        F["callers"] = out
        return out

    def argval(self, c, F, name):
        """调用处给形参 name 的值：实参表达式（字符串，到调用方那一层求值）或默认值（已在定义处求值的候选列表）"""
        if name in c["bound"]:
            return c["bound"][name]
        default = dict(self.plist(F)).get(name)
        return self.static(default, F["rel"], F["b0"]) if default else []

    # ---- 求值
    def const(self, name, rel, pos, seen=()):
        qual, _, bare = name.rpartition(".")
        F = self.kt.fun_at(rel, pos)
        if not qual and F and any(p[0] == bare for p in self.plist(F)):
            return None             # 形参遮住同名常量
        if qual:
            info = self.kt.types.get(self.kt.key(qual.split(".")[-1], "/".join(rel.split("/")[:2])))
            if info:
                s0, s1 = info["span"]
                hit = [(p, v) for p, n, v in self.consts.get(info["file"], []) if n == bare and s0 <= p < s1]
                if hit:
                    return self.interp(hit[0][1], info["file"], hit[0][0], seen)
        cands = []
        for p, n, v in self.consts.get(rel, []):
            if n != bare:
                continue
            G = self.kt.fun_at(rel, p)
            if G is None or G is F:     # 别的函数里的局部变量不算
                cands.append((p, v))
        if len(cands) > 1:
            # 同名常量（各类自己的 PATH）：取与使用处共处的最内层类里的那个
            for _size, s0, s1 in sorted((s1 - s0, s0, s1) for s0, s1, _n in self.kt.spans.get(rel, []) if s0 <= pos < s1):
                inner = [c for c in cands if s0 <= c[0] < s1]
                if inner:
                    cands = inner
                    break
            before = [c for c in cands if c[0] <= pos]
            cands = [before[-1] if before else cands[0]]
        if cands:
            return self.interp(cands[0][1], rel, cands[0][0], seen)
        glob = self.global_consts.get(bare, ())
        if (qual or bare.isupper()) and len({v for _r, _p, v in glob}) == 1:
            r, p, v = sorted(glob)[0]
            return self.interp(v, r, p, seen)
        return None

    def interp(self, s, rel, pos, seen=(), bind=None):
        """字面量内容 → 路径模板：`$常量` 代入，调用处绑定的形参代入，其余插值记 `{}`"""
        s = re.sub(r"\$\{[^}]*[^\w}][^}]*\}", "{}", s)

        def sub(m):
            n = m.group(1)
            if bind and n in bind:
                return bind[n]
            if (rel, n) in seen:
                return "{}"
            v = self.const(n, rel, pos, seen + ((rel, n),))
            return v if v is not None else "{}"
        return re.sub(r"\$\{?(\w+)\}?", sub, s)

    def static(self, e, rel, pos):
        """表达式在它所在位置能求出的路径候选（求不出给空列表）"""
        if e is None:
            return []
        if isinstance(e, list):
            return e
        e = e.strip()
        m = STR.fullmatch(e)
        if m:
            return [self.interp(m.group(1), rel, pos)]
        t = self.kt.files[rel]
        F = self.kt.fun_at(rel, pos)
        if re.fullmatch(r"[\w.]+", e):
            if F and "." not in e:
                # 局部变量：`val path = if (…) "/a" else "/b"`、`val (path, body) = if (…) "/a" to … else "/b" to …`
                decl = None
                for decl in re.finditer(r"\bva[lr]\s+(?:" + re.escape(e) + r"\b|(\(\s*" + re.escape(e) + r"\s*,[^)]*\)))\s*(?::[^=\n]+)?=(?!=)", t[F["b0"]:pos]):
                    pass
                if decl:
                    start = F["b0"] + decl.end()
                    init = t[start:expr_end(t, start)]
                    if decl.group(1):
                        return [self.interp(x, rel, pos) for x in re.findall(r'"(/(?:[^"\\]|\\.)*)"\s+to\b', init)]
                    return self.static(init, rel, start)
            v = self.const(e, rel, pos)
            return [v] if v is not None else []
        parts = split_plus(e)
        if len(parts) > 1:          # "…" + x + "…"：字面量照抄，其余记 {}
            out = [""]
            for p in parts:
                vals = self.static(p, rel, pos) if STR.fullmatch(p.strip()) or re.fullmatch(r"[\w.]+", p.strip()) else []
                out = [a + b for a in out for b in (vals or ["{}"])]
            return [re.sub(r"(?:\{\})+", "{}", x) for x in out if x.startswith("/")]
        m = re.match(r"(?:this\.)?(\w+)\s*\(", e)
        if m and m.group(1) not in ("if", "when", "listOf", "run", "with"):
            # 返回路径的小函数：把实参绑到它的形参上，取函数体里的路径
            H = self.helper(m.group(1), rel, pos)
            if not H:
                return []
            args, _end = call_args(e, m.end())
            bind, i, plist = {}, 0, self.plist(H)
            for a in args:
                nm = re.match(r"(\w+)\s*=(?!=)\s*(.*)$", a, re.S)
                if nm and any(p[0] == nm.group(1) for p in plist):
                    pn, val = nm.group(1), nm.group(2)
                elif i < len(plist):
                    pn, val = plist[i][0], a
                    i += 1
                else:
                    continue
                pm = PLAIN.fullmatch(val.strip())
                bind[pn] = pm.group(1) if pm else "{}"
            for pn, default in plist:
                pm = PLAIN.fullmatch(default.strip()) if default else None
                bind.setdefault(pn, pm.group(1) if pm else "{}")
            body = self.kt.files[H["rel"]][H["b0"]:H["b1"]]
            whole = self.static_concat(body, H, bind)
            return whole if whole else [self.interp(x, H["rel"], H["b0"], bind=bind) for x in re.findall(r'"(/(?:[^"\\]|\\.)*)"', body)]
        if re.match(r"(?:if|when)\b", e):
            return [self.interp(x, rel, pos) for x in re.findall(r'"(/(?:[^"\\]|\\.)*)"', e)]
        return []

    def static_concat(self, body, H, bind):
        """小函数体整个是 `"…" + x + …` 拼接时：字面量照抄（形参按绑定代入），`形参.属性` 在形参是枚举时取各枚举项的值，其余记 {}"""
        expr = re.sub(r"^\s*(?:=|\{\s*return\b)?", "", body.strip().rstrip("}")).strip()
        parts = split_plus(expr)
        if len(parts) < 2 or not STR.fullmatch(parts[0].strip()):
            return []
        out = [""]
        for p in parts:
            p = p.strip()
            m = STR.fullmatch(p)
            if m:
                vals = [self.interp(m.group(1), H["rel"], H["b0"], bind=bind)]
            elif re.fullmatch(r"\w+", p):
                vals = [bind.get(p, "{}")]
            else:
                em = re.fullmatch(r"(\w+)\.(\w+)", p)
                vals = (self.enum_values(H, em.group(1), em.group(2)) if em else []) or ["{}"]
            out = [a + b for a in out for b in vals]
        return [re.sub(r"(?:\{\})+", "{}", x) for x in out]

    def enum_values(self, H, param, prop):
        """形参 param 是枚举、prop 是它构造参数里的一个属性 → 各枚举项给这个属性的字面量"""
        tm = re.search(r"\b" + re.escape(param) + r"\s*:\s*(" + TYPE_REF + ")", H["params"])
        info = self.kt.types.get(self.kt.key(tm.group(1).split(".")[-1], H["module"])) if tm else None
        if not info or not re.search(r"\benum\s+class\s+" + re.escape(tm.group(1).split(".")[-1]) + r"\b", info["text"]):
            return []
        cm = re.match(r"\s*\(", info["head"])
        names = [re.sub(r"^(?:(?:private|val|var)\s+)*", "", a).split(":")[0].strip()
                 for a in (call_args(info["head"], cm.end())[0] if cm else [])]
        if prop not in names:
            return []
        body = info["text"][info["span"][0] + 1:info["span"][1]].split(";")[0]
        out = []
        for m in re.finditer(r"(?m)^\s*\w+\s*\(", body):
            args = call_args(body, m.end())[0]
            pm = PLAIN.fullmatch(args[names.index(prop)].strip()) if len(args) > names.index(prop) else None
            if pm:
                out.append(pm.group(1))
        return out

    def helper(self, name, rel, pos):
        F = self.kt.fun_at(rel, pos)
        cls = F["cls"] if F else None
        while cls in self.kt.types:
            hit = [H for H in self.kt.types[cls]["funs"].get(name, []) if H["rel"] == rel]
            if hit:
                return hit[0]
            cls = self.kt.types[cls]["outer"]
        hit = [H for H in self.kt.top.get(name, []) if H["rel"] == rel]
        return hit[0] if hit else None

    def expand(self, F, rel, pos, exprs, depth=0):
        """→ [(文件, 位置, {名: 候选列表})]。表达式用到所在函数的形参时，换到每个调用处那一层去求值"""
        plist = self.plist(F) if F else []
        pnames = {p[0] for p in plist}
        need, callers = set(), []
        if pnames and depth < self.MAX_DEPTH:
            direct = {e.strip() for e in exprs.values() if isinstance(e, str) and e.strip() in pnames}
            inlit = {n for e in exprs.values() if isinstance(e, str) and STR.fullmatch(e.strip())
                     for n in re.findall(r"\$\{?(\w+)\}?", re.sub(r"\$\{[^}]*[^\w}][^}]*\}", "", e)) if n in pnames}
            if direct or inlit:
                callers = self.callers(F)
                need = set(direct) if callers else set()
                for n in inlit:
                    if callers and all(self.plain(self.argval(c, F, n)) is not None for c in callers):
                        need.add(n)
        if not need:
            return [(rel, pos, {k: self.static(e, rel, pos) for k, e in exprs.items()})]
        out = []
        for c in callers:
            new = {}
            for k, e in exprs.items():
                if not isinstance(e, str):
                    new[k] = e
                elif e.strip() in need:
                    new[k] = self.argval(c, F, e.strip())
                elif STR.fullmatch(e.strip()):
                    bind = {n: self.plain(self.argval(c, F, n)) for n in need if self.plain(self.argval(c, F, n)) is not None}
                    new[k] = [self.interp(e.strip()[1:-1], rel, pos, bind=bind)]
                else:
                    new[k] = self.static(e, rel, pos)
            out += self.expand(c["fn"], c["rel"], c["pos"], new, depth + 1)
        return out

    @staticmethod
    def plain(v):
        """纯字面量（不带插值）的内容；不是就 None"""
        if isinstance(v, list):
            return v[0] if len(v) == 1 and "{" not in v[0] and "$" not in v[0] else None
        m = PLAIN.fullmatch(v.strip()) if isinstance(v, str) else None
        return m.group(1) if m else None

    def _file(self, rel):
        t = self.kt.files[rel]
        module = "/".join(rel.split("/")[:2])
        for m in re.finditer(r"\bApiRequest(?:<[^()]*?>)?\(", t):
            if re.search(r"\bclass\s+$", t[max(0, m.start() - 12):m.start()]):
                continue            # ApiRequest 类的定义
            args, _end = call_args(t, m.end())
            pos_args, named = [], {}
            for a in args:
                nm = re.match(r"(\w+)\s*=(?!=)\s*(.*)$", a, re.S)
                if nm:
                    named[nm.group(1)] = nm.group(2).strip()
                else:
                    pos_args.append(a)
            path = named.get("path") or (pos_args[0] if pos_args else None)
            verb = named.get("method") or (pos_args[2] if len(pos_args) > 2 else None)
            tmpl = named.get("template")
            if path is None:
                continue
            exprs = {"verb": verb if verb is not None else ["GET"]}
            exprs["tmpl" if tmpl is not None else "path"] = tmpl if tmpl is not None else path
            F = self.kt.fun_at(rel, m.start())
            found = False
            for srel, spos, vals in self.expand(F, rel, m.start(), exprs):
                paths = vals.get("tmpl") or vals.get("path") or []
                verbs = vals.get("verb") or []
                v = next((x for x in verbs if re.fullmatch(VERBS, x)), None)
                if v is None:
                    vm = re.search(r'"(' + VERBS + r')"', verb if isinstance(verb, str) else "")
                    v = vm.group(1) if vm else "GET"
                G = self.kt.fun_at(srel, spos)
                line = self.kt.files[srel][:spos].count("\n") + 1
                for p in paths:
                    found = True
                    key = inv.api_key(v, p) if not p.startswith("<") else f"{v} {p}"
                    if (srel, line, key) in self.seen:
                        continue
                    self.seen.add((srel, line, key))
                    self.calls.append({"module": "/".join(srel.split("/")[:2]), "file": f"{srel}:{line}",
                                       "func": G["name"] if G else "", "owner": (G["cls"] or "") if G else "",
                                       "fkey": (G["rel"], G["st"]) if G else None, "verb": v, "path": p,
                                       "key": key,
                                       "via": F["name"] if F and (srel, spos) != (rel, m.start()) else ""})
            if not found:
                self.unresolved.append({"module": module, "file": f"{rel}:{t[:m.start()].count(chr(10)) + 1}",
                                        "func": ((F["cls"] or "") + "#" + F["name"]) if F else "",
                                        "expr": re.sub(r"\s+", " ", str(tmpl if tmpl is not None else path))[:80]})


def split_plus(e):
    """按顶层 + 切（字符串、括号里的不算）"""
    out, depth, cur, i, n = [], 0, [], 0, len(e)
    while i < n:
        c = e[i]
        if c == '"':
            j = i + 1
            while j < n and e[j] != '"':
                j += 2 if e[j] == "\\" else 1
            cur.append(e[i:j + 1])
            i = j + 1
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "+" and depth == 0:
            out.append("".join(cur))
            cur = []
            i += 1
            continue
        cur.append(c)
        i += 1
    out.append("".join(cur))
    return [p for p in out if p.strip()]


# ================================================================ 页面
def nav_blocks(kt):
    """composable<XRoute> { … } 块里调用的 Screen → 块的范围（块里 Screen 之外的调用也算该页）"""
    out = collections.defaultdict(list)
    if not NAV.exists():
        return out
    rel = str(NAV.relative_to(POCKET))
    t = kt.files.get(rel, "")
    for m in re.finditer(r"composable\s*<\s*(\w+)\s*>\s*\{", t):
        b0, b1 = braces(t, m.end() - 1)
        for s in set(re.findall(r"\b(\w+Screen)\s*\(", t[b0:b1])):
            out[s].append((m.group(1), rel, b0, b1))
    return out


def load_codes():
    codes = {}
    if CODES.exists():
        for line in CODES.read_text(encoding="utf-8").splitlines()[1:]:
            p = line.split("\t")
            if len(p) >= 3 and p[0]:
                codes[p[0]] = (p[1], p[2])
    return codes


def load_matrix():
    import csv
    out = {}
    if MATRIX.exists():
        for r in csv.DictReader(MATRIX.open(encoding="utf-8-sig")):
            out[r["页面编号"]] = r
    return out


# ================================================================ 服务端
# 公共上下文入口：B 端每个请求解析身份与门店范围都经过它（BizContext）。它读 mch_account / mch_role /
# mch_store / cmt_pickup_point 等，展开的话这些表会挂到几乎所有页面上，掩盖真正的业务表。
# 链路在这里截断，记「公共上下文」；它读的表在 README §3 单列。
CONTEXT_CLASSES = {"BizIdentityResolverImpl"}
CONTEXT_MARK = "（公共上下文，不展开）"
CONTEXT_SEEN = set()


class SvcTracer(dbmap.Tracer):
    """在 gen-api-db-map 的追踪上多记一件事：经过了哪些服务方法、每条 Mapper 调用落在哪个服务方法里"""

    def trace(self, cls, method, stack=()):
        key = cls + "#" + method
        if key in self.memo:
            return self.memo[key]
        if key in stack or len(stack) > 8 or cls not in self.ix.cls:
            return set(), set()
        if cls in CONTEXT_CLASSES:
            # 公共上下文：每个请求都走，展开会把它读的表算到每个页面头上（README §1）
            CONTEXT_SEEN.add(key)
            return set(), {key + CONTEXT_MARK}
        flds, meths = self.ix.parsed(cls)
        f = self.ix.cls[cls][0]
        # 只记真有方法体的方法：实体 getter（Lombok）、record 访问器不算服务方法
        calls, svcs = set(), ({key} if meths.get(method) else set())
        for body in meths.get(method, []):
            for m in re.finditer(r"\b(\w+)\.(\w+)\(", body):
                fld, call = m.group(1), m.group(2)
                tt = flds.get(fld)
                if not tt:
                    continue
                t = tt.split(".")[-1]
                mp = self.ix.mapper_of(f, tt) if t.endswith("Mapper") else None
                if mp:
                    tables = mp["sql"].get(call) or ([mp["table"]] if mp["table"] else ["?"])
                    for tb in tables:
                        calls.add((key, mapper_fqn(mp), call, "手写" if call in mp["sql"] else mp["kind"], tb, mp["handle"]))
                    continue
                target = self.ix.resolve(t)
                if target in self.ix.cls and target != cls:
                    c2, s2 = self.trace(target, call, stack + (key,))
                    calls |= c2
                    svcs |= s2
                elif t.endswith(("Port", "Facade", "Client")):
                    svcs.add(t + "#" + call + "（端口未展开）")
            for m in re.finditer(r"(?<![.\w])(\w+)\(", body):
                h = m.group(1)
                if h in meths and h != method:
                    c2, s2 = self.trace(cls, h, stack + (key,))
                    calls |= c2
                    svcs |= s2
        self.memo[key] = (calls, svcs)
        return calls, svcs


_MAPPER_FQN = {}


def mapper_fqn(info):
    if not _MAPPER_FQN:
        for k, v in dbmap_ix.mappers.items():
            _MAPPER_FQN[id(v)] = k
    return short(_MAPPER_FQN.get(id(info), "?"))


def short(fqn):
    return fqn[len(PREFIX):] if fqn.startswith(PREFIX) else fqn


def class_fqn(ix, name):
    if name not in ix.cls:
        return name
    f = ix.cls[name][0]
    pkg = ".".join(f.split("/src/main/java/")[-1].split("/")[:-1])
    return short(pkg + "." + name)


def endpoints(ix, tr):
    """复用 gen-api-db-map 的端点解析，改用 SvcTracer：键 → [端点记录]"""
    by_key = collections.defaultdict(list)
    for f, name, src in sorted(ix.controllers, key=lambda c: (c[1], c[0])):
        if not re.search(r"\bclass\s+" + name + r"\b", src):
            continue
        head_src = src[:src.find("class " + name)] if ("class " + name) in src else src
        cm = re.search(r'@(?:[\w.]+\.)?RequestMapping\(([^()]*)\)', head_src)
        prefix = dbmap.const_value(dbmap.path_exprs(cm.group(1))[0], src, ix) if cm else ""
        if prefix is None:
            continue
        flds, meths = ix.parsed(name, src)
        pkg = ".".join(f.split("/src/main/java/")[-1].split("/")[:-1])
        for verb, sub, at in dbmap.mappings(src, ix):
            head = src[at:at + 800]
            nm = re.search(r"\b(?:public|protected)\s+[\w<>\[\],.? ]+\s+(\w+)\s*\(", head)
            if not nm:
                continue
            path = (prefix.rstrip("/") + ("/" + sub.lstrip("/") if sub else "")) if prefix else sub
            if not path.startswith("/"):
                continue
            body = dbmap.body_at(src, at + nm.end())
            bodies = [body] + [b for h in re.findall(r"(?<![.\w])(\w+)\(", body) if h in meths for b in meths[h]]
            calls, svcs, first = set(), set(), set()
            ctl = short(pkg + "." + name) + "#" + nm.group(1)
            for b in bodies:
                for fld, call in re.findall(r"\b(\w+)\.(\w+)\(", b):
                    tt = flds.get(fld)
                    if not tt:
                        continue
                    t = tt.split(".")[-1]
                    mp = ix.mapper_of(f, tt) if t.endswith("Mapper") else None
                    if mp:
                        for tb in (mp["sql"].get(call) or [mp["table"] or "?"]):
                            calls.add((ctl, mapper_fqn(mp), call, "手写" if call in mp["sql"] else mp["kind"], tb, mp["handle"]))
                        continue
                    target = ix.resolve(t)
                    if target in ix.cls:
                        c2, s2 = tr.trace(target, call)
                        calls |= c2
                        svcs |= s2
                        first.add(target + "#" + call)
                    elif t.endswith(("Port", "Facade")):
                        svcs.add(t + "#" + call + "（端口未展开）")
                        first.add(t + "#" + call + "（端口未展开）")
            key = inv.api_key(verb, path)
            by_key[key].append({"key": key, "path": path, "ctl": ctl, "file": f, "calls": calls,
                                "svcs": svcs, "first": first})
    return by_key


ALIASES = ROOT / "backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv"


def resolve_keys(eps, keys):
    """前端键 → (服务端键, 备注)：同 trade-dev-inventory 的口径，先精确，再网关别名（无编号新路径），再路径变量前缀的后缀唯一匹配"""
    aliases = {}
    if ALIASES.exists():
        for line in ALIASES.read_text(encoding="utf-8").splitlines():
            cols = line.split("\t")
            if len(cols) in (3, 4) and not line.startswith("#"):
                aliases[inv.api_key(cols[0], cols[1])] = inv.api_key(cols[3] if len(cols) == 4 else cols[0], cols[2])
    out = {}
    for k in keys:
        if k in eps:
            out[k] = (k, "")
        elif k in aliases and aliases[k] in eps:
            out[k] = (aliases[k], "网关别名 → " + aliases[k])
        elif " {}/" in k:
            verb, suffix = k.split(" ", 1)
            cand = [e for e in eps if e.startswith(verb + " ") and e.endswith(suffix[2:])]
            out[k] = (cand[0], "按后缀匹配 → " + cand[0]) if len(cand) == 1 else (None, "")
        else:
            out[k] = (None, "")
    return out


def svc_name(ix, s):
    """「类#方法」→「全名#方法」，端口保留原样"""
    if "（" in s:
        return s
    c, m = s.split("#", 1)
    return class_fqn(ix, c) + "#" + m


# ================================================================ 输出
def tsv(rows):
    return "\n".join("\t".join(str(c).replace("\t", " ").replace("\n", " ") for c in r) for r in rows) + "\n"


def main():
    check = "--check" in sys.argv
    if not POCKET.is_dir():
        sys.exit(f"找不到 Pocket 源码：{POCKET}")
    _calls, screens = inv.parse_pocket()     # 只取 Screen 清单；调用点由 CallSites 按 Kotlin 写法求值
    kt = Kt()
    parser = CallSites(kt)
    calls = parser.calls
    sites = collections.defaultdict(list)
    for c in calls:
        sites[c["fkey"]].append(c["file"] + "|" + c["key"])
    tracer = PageTracer(kt, sites)
    navs = nav_blocks(kt)
    codes = load_codes()
    matrix = load_matrix()
    by_site = {c["file"] + "|" + c["key"]: c for c in calls}

    pages = []
    for module, name, loc in screens:
        if module in EXCLUDED_MODULES:
            continue
        rel = loc.rsplit(":", 1)[0]
        defs = [F for F in kt.top.get(name, []) if F["rel"] == rel]
        if not defs:
            continue
        first, allc, visited = tracer.page(module, rel, defs[0]["b0"], defs[0]["b1"], defs[0]["params"])
        routes = []
        for route, nrel, n0, n1 in navs.get(name, []):
            routes.append(route)
            f2, a2, v2 = tracer.page("app/src", nrel, n0, n1, "")
            first |= f2
            allc |= a2
            visited |= v2
        classes = {n[1].split("@")[0] for n in visited if n[0] == "m"}
        why = ""
        if not allc:
            unavailable = sorted(c for c in classes if c.startswith("Unavailable"))
            local = sorted(c for c in classes if c.startswith(("Local", "Settings")) or c.endswith(("Store", "Ledger", "Kv")))
            why = ("后端未开放：" + "、".join(unavailable)) if unavailable else ("只用本机数据：" + "、".join(local[:4])) if local else "纯界面或经 Flow/回调触发"
        key = f"{module}/{name}"
        code, title = codes.get(key, ("", ""))
        domain = "；".join(matrix[c]["业务域"] for c in code.split("、") if c in matrix) if code else ""
        pages.append({"key": key, "module": module, "group": MODULE_GROUP.get(module, module), "screen": name,
                      "loc": loc, "routes": routes, "code": code, "title": title, "domain": domain,
                      "first": {by_site[s]["key"] for s in first if s in by_site},
                      "all": {by_site[s]["key"] for s in allc if s in by_site}, "why": why,
                      "sites": sorted(allc)})

    # 服务端
    global dbmap_ix
    dbmap_ix = dbmap.Index()
    tr = SvcTracer(dbmap_ix)
    eps = endpoints(dbmap_ix, tr)
    design = dbmap.design_tables()
    plan_tables = {}
    tpath = ROOT / "docs/technical/交易开发清单/06-数据库/tables.tsv"
    if tpath.exists():
        for line in tpath.read_text(encoding="utf-8").splitlines()[1:]:
            p = line.split("\t")
            plan_tables[p[0]] = p

    mapper_db = {}
    mpath = ROOT / "docs/technical/交易开发清单/05-Mapper/mappers.tsv"
    if mpath.exists():
        for line in mpath.read_text(encoding="utf-8").splitlines()[1:]:
            p = line.split("\t")
            if len(p) > 4 and p[4]:
                mapper_db[short(p[0])] = p[4]

    api_pages = collections.defaultdict(set)
    for p in pages:
        for k in p["all"]:
            api_pages[k].add(p["key"])
    resolved = resolve_keys(eps, api_pages)
    for k, (target, _note) in resolved.items():
        if target and target != k:
            eps[k] = eps[target]

    # ---- 各层行
    page_rows = [["分组", "原型编号", "页面名", "页面键（模块/Screen）", "位置", "NavHost 路由", "业务域（原型矩阵）",
                  "首屏接口数", "全部接口数", "服务端缺失", "首屏接口", "操作接口", "无接口原因"]]
    for p in sorted(pages, key=lambda p: (p["group"], p["code"] or "~", p["key"])):
        missing = sorted(k for k in p["all"] if k not in eps)
        page_rows.append([p["group"], p["code"], p["title"], p["key"], p["loc"], "、".join(p["routes"]), p["domain"],
                          len(p["first"]), len(p["all"]), len(missing), "；".join(sorted(p["first"])),
                          "；".join(sorted(p["all"] - p["first"])), p["why"]])

    api_rows = [["API 键", "页面数", "页面", "Controller#方法", "服务方法数", "Mapper 方法数", "触达表", "备注"]]
    ctl_use = collections.defaultdict(lambda: {"apis": set(), "pages": set(), "svcs": set(), "file": ""})
    svc_use = collections.defaultdict(lambda: {"apis": set(), "pages": set(), "maps": set()})
    map_use = collections.defaultdict(lambda: {"apis": set(), "pages": set(), "svcs": set(), "tables": set(), "kind": "", "handle": ""})
    tab_use = collections.defaultdict(lambda: {"apis": set(), "pages": set(), "maps": set(), "kinds": set(), "handles": set()})
    page_api = [["页面键", "原型编号", "时机", "API 键", "服务端键", "调用点"]]
    for p in sorted(pages, key=lambda p: p["key"]):
        for k in sorted(p["all"], key=lambda k: (k not in p["first"], k)):
            where = sorted({s.split("|")[0] for s in p["sites"] if s.endswith("|" + k)})
            page_api.append([p["key"], p["code"], "首屏" if k in p["first"] else "操作", k,
                             (resolved.get(k) or (None, ""))[0] or "（服务端无）", "；".join(where)])
    chain = [["API 键", "Controller#方法", "调用方（服务方法）", "Mapper#方法", "种类", "句柄", "表"]]
    for k in sorted(api_pages):
        hits = eps.get(k, [])
        pg = sorted(api_pages[k])
        if not hits:
            api_rows.append([k, len(pg), "；".join(pg), "", 0, 0, "", "服务端无此端点"])
            continue
        note = "；".join(x for x in (resolved[k][1], "多个 Controller 同键" if len(hits) > 1 else "") if x)
        for e in hits:
            svcs = sorted(svc_name(dbmap_ix, s) for s in e["svcs"])
            tables = sorted({c[4] for c in e["calls"]})
            api_rows.append([k, len(pg), "；".join(pg), e["ctl"], len(svcs), len({(c[1], c[2]) for c in e["calls"]}),
                             ",".join(tables), note])
            cu = ctl_use[e["ctl"]]
            cu["apis"].add(k)
            cu["pages"] |= set(pg)
            cu["svcs"] |= {svc_name(dbmap_ix, s) for s in e["first"]}
            cu["file"] = e["file"]
            for s in svcs:
                svc_use[s]["apis"].add(k)
                svc_use[s]["pages"] |= set(pg)
            for (owner, mp, meth, kind, tb, handle) in e["calls"]:
                owner_n = owner if owner == e["ctl"] else svc_name(dbmap_ix, owner)
                mk = mp + "#" + meth
                if owner != e["ctl"]:
                    svc_use[owner_n]["maps"].add(mk)
                mu = map_use[mk]
                mu["apis"].add(k)
                mu["pages"] |= set(pg)
                mu["svcs"].add(owner_n)
                mu["tables"].add(tb)
                mu["kind"], mu["handle"] = kind, handle
                tu = tab_use[tb]
                tu["apis"].add(k)
                tu["pages"] |= set(pg)
                tu["maps"].add(mk)
                tu["kinds"].add(kind)
                tu["handles"].add(handle)
            calls_sorted = sorted(e["calls"], key=lambda c: tuple(map(str, c)))
            if not calls_sorted:
                chain.append([k, e["ctl"], "；".join(svcs[:6]) + ("…" if len(svcs) > 6 else ""), "", "", "", ""])
            for (owner, mp, meth, kind, tb, handle) in calls_sorted:
                owner_n = "（Controller 直连）" if owner == e["ctl"] else svc_name(dbmap_ix, owner)
                chain.append([k, e["ctl"], owner_n, mp + "#" + meth, kind, handle, tb])

    ctl_rows = [["Controller#方法", "文件", "API 键", "页面数", "直接调用的服务方法"]]
    for c in sorted(ctl_use):
        u = ctl_use[c]
        ctl_rows.append([c, u["file"], "；".join(sorted(u["apis"])), len(u["pages"]), "；".join(sorted(u["svcs"]))])

    svc_rows = [["服务方法", "类", "API 数", "页面数", "直接调用的 Mapper 方法"]]
    for s in sorted(svc_use):
        u = svc_use[s]
        svc_rows.append([s, s.split("#")[0], len(u["apis"]), len(u["pages"]), "；".join(sorted(u["maps"]))])

    map_rows = [["Mapper#方法", "Mapper", "种类", "句柄", "表", "调用方（服务方法）数", "API 数", "页面数", "调用方"]]
    for mk in sorted(map_use):
        u = map_use[mk]
        map_rows.append([mk, mk.split("#")[0], u["kind"], u["handle"], ",".join(sorted(u["tables"])), len(u["svcs"]),
                         len(u["apis"]), len(u["pages"]), "；".join(sorted(u["svcs"]))])

    tab_rows = [["表", "归属", ".81 库（按 Mapper 句柄）", "设计库（06-数据库）", "目标表/并入", "句柄", "Mapper 方法数", "API 数", "页面数", "种类", "页面"]]
    for tb in sorted(tab_use):
        u = tab_use[tb]
        libs = sorted({mapper_db[m.split("#")[0]] for m in u["maps"] if m.split("#")[0] in mapper_db})
        own = "门店交易库设计表" if tb in design else "旧表" if tb != "?" else "（表未解析）"
        pt = plan_tables.get(tb, [])
        tab_rows.append([tb, own, ",".join(libs), pt[2] if len(pt) > 2 else "", pt[6] if len(pt) > 6 else "", ",".join(sorted(u["handles"])),
                         len(u["maps"]), len(u["apis"]), len(u["pages"]), ",".join(sorted(u["kinds"])), "；".join(sorted(u["pages"]))])

    global CONTEXT_TABLES
    plain = dbmap.Tracer(dbmap_ix)
    CONTEXT_TABLES = collections.defaultdict(set)
    for k in sorted(CONTEXT_SEEN):
        c, m = k.split("#", 1)
        for call in plain.trace(c, m)[0]:
            CONTEXT_TABLES[call[3]].add(call[0] + "#" + call[1])
    ctx_apis = sorted({k for k in api_pages for e in eps.get(k, []) if any(x.endswith(CONTEXT_MARK) for x in e["svcs"])})
    CONTEXT_TABLES["__apis__"] = set(ctx_apis)

    outputs = {
        "01-页面.tsv": tsv(page_rows), "02-API.tsv": tsv(api_rows), "03-Controller.tsv": tsv(ctl_rows),
        "04-Service.tsv": tsv(svc_rows), "05-Mapper.tsv": tsv(map_rows), "06-数据库.tsv": tsv(tab_rows),
        "10-页面-API.tsv": tsv(page_api), "11-API-表.tsv": tsv(chain),
    }
    outputs["README.md"] = render_readme(pages, page_rows, api_rows, ctl_rows, svc_rows, map_rows, tab_rows, eps, design, (len(page_api) - 1, len(chain) - 1))
    outputs["10-关联.md"] = render_chains(pages, eps, tab_use, design)
    stale = []
    OUT.mkdir(parents=True, exist_ok=True)
    for name, text in outputs.items():
        path = OUT / name
        old = path.read_text(encoding="utf-8") if path.exists() else None
        if old != text:
            stale.append(name)
            if not check:
                path.write_text(text, encoding="utf-8")
    if check and stale:
        sys.exit("零售调用链已过期，重跑 gen-retail-chain.py：" + "、".join(stale))
    print(f"页面 {len(pages)}，API {len(api_rows) - 1} 行，Controller {len(ctl_rows) - 1}，服务方法 {len(svc_rows) - 1}，"
          f"Mapper 方法 {len(map_rows) - 1}，表 {len(tab_rows) - 1}，关联 {len(page_api) - 1} + {len(chain) - 1} 行" + ("（已过期）" if stale else ""))


def render_readme(pages, page_rows, api_rows, ctl_rows, svc_rows, map_rows, tab_rows, eps, design, n_chain):
    n_api = len({r[0] for r in api_rows[1:]})
    missing = sorted({r[0] for r in api_rows[1:] if r[7] == "服务端无此端点"})
    multi = sorted({r[0] for r in api_rows[1:] if "多个 Controller 同键" in r[7]})
    alias = sorted({r[0] for r in api_rows[1:] if "网关别名" in r[7] or "按后缀匹配" in r[7]})
    groups = collections.Counter(p["group"] for p in pages)
    no_api = [p for p in pages if not p["all"]]
    kinds = collections.Counter(r[2] for r in map_rows[1:])
    owners = collections.Counter(r[1] for r in tab_rows[1:])
    heavy = sorted(pages, key=lambda p: -len(p["first"]))[:10]
    wide = sorted(tab_rows[1:], key=lambda r: -int(r[8]))[:10]
    libs = collections.Counter(l for r in tab_rows[1:] for l in (r[2].split(",") if r[2] else ["（未登记）"]))
    svc_classes = {r[1] for r in svc_rows[1:] if "（" not in r[0]}
    ports = [r[0] for r in svc_rows[1:] if "（端口未展开）" in r[0]]
    md = ["# 零售调用链：Pocket 页面 → API → Controller → Service → Mapper → 表",
          "",
          "> 生成：`python3 backend/scripts/gen-retail-chain.py`（`--check` 只比对；需要同级目录 `../pocket` 的源码）。除本目录的 `页面编号.tsv`（人工维护，原型编号对照）外都是生成的，不手改。",
          "> 口径见 [整理策略](../00-整理策略.md)：分层清单 + 关联键；页面只看 Pocket（Android 手持收银），零售 = 除美业 `feature/beauty`、餐饮 `feature/dine` 以外的全部页面（含三业共用的收银、订单、开票、交班，以及公共的登录与设备页，分组列里标「公共·」）。",
          "",
          "## 1 怎么来的、能信到什么程度",
          "",
          "| 段 | 做法 | 局限 |",
          "|---|---|---|",
          "| 页面 → API | 从 Screen 函数体出发做 Kotlin 类型追踪：`koinInject<T>()`、`remember { T(...) }`、参数/属性类型 → 实现类（接口取非 Fake 实现与 Koin `single<T>` 绑定）→ 同名方法（含父类型继承来的）→ 字段调用，最多 10 层；同名类按所在模块区分；NavHost `composable<XRoute>` 块里的调用并入该页 | 按方法名进实现类，同名重载会一并算入（偏多）；经 Flow 订阅、回调注册间接触发的请求追不到（偏少）。「首屏」= `LaunchedEffect` / `produceState` / `init` 里可达，其余记「操作」 |",
          "| API → Controller | 方法 + 路径模板归一（`{}`）后与服务端注解对齐；对不上的再查网关别名表 `biz-noid-aliases.tsv`（Pocket 不带编号的新路径），最后按路径后缀唯一匹配（口径同 `trade-dev-inventory.py`） | 同键多个 Controller 时都列出；路径整体由变量拼接的调用点对不上，记「服务端缺失」 |",
          "| Controller → Service → Mapper | 复用 `gen-api-db-map.py` 的方法级追踪，另记经过的每个服务方法与 Mapper 调用所在的服务方法 | 经端口（`*Port` / `*Facade`）跨模块的调用标「端口未展开」，不再往下追 |",
          "| Mapper → 表 | 实体 `@TableName`；手写 SQL 取 FROM/JOIN/INTO/UPDATE | 动态 SQL 拼表名的追不到 |",
          "",
          "## 2 统计",
          "",
          "| 层 | 数量 | 明细 |",
          "|---|---:|---|",
          f"| 页面 | {len(pages)}（调接口的 {len(pages) - len(no_api)}） | [01-页面.tsv](01-页面.tsv) |",
          f"| API | {n_api}（经网关别名或后缀对上 {len(alias)}，服务端缺失 {len(missing)}，同键多 Controller {len(multi)}） | [02-API.tsv](02-API.tsv) |",
          f"| Controller 方法 | {len(ctl_rows) - 1} | [03-Controller.tsv](03-Controller.tsv) |",
          f"| 服务方法 | {len(svc_rows) - 1 - len(ports)}（{len(svc_classes)} 个类；另有未展开端口调用 {len(ports)}） | [04-Service.tsv](04-Service.tsv) |",
          f"| Mapper 方法 | {len(map_rows) - 1}（" + "、".join(f"{k} {v}" for k, v in sorted(kinds.items())) + "） | [05-Mapper.tsv](05-Mapper.tsv) |",
          f"| 表 | {len(tab_rows) - 1}（" + "、".join(f"{k} {v}" for k, v in sorted(owners.items())) + "；按 .81 库：" + "、".join(f"{k} {v}" for k, v in sorted(libs.items())) + "） | [06-数据库.tsv](06-数据库.tsv) |",
          f"| 关联 | 页面→API {n_chain[0]} 行；API→Controller→服务→Mapper→表 {n_chain[1]} 行 | [10-页面-API.tsv](10-页面-API.tsv)、[11-API-表.tsv](11-API-表.tsv)（两表以 API 键相接）；按页面阅读 [10-关联.md](10-关联.md) |",
          "",
          "**页面分组**：" + "、".join(f"{g} {n}" for g, n in sorted(groups.items())),
          "",
          "## 3 先看这几处",
          "",
          "**首屏接口最多的 10 个页面**（性能：一个页面首屏调太多接口）",
          "",
          "| 页面 | 原型编号 | 首屏 | 全部 |",
          "|---|---|---:|---:|"]
    for p in heavy:
        md.append(f"| `{p['key']}` | {p['code']} | {len(p['first'])} | {len(p['all'])} |")
    md += ["", "**被最多页面触达的 10 张表**", "", "| 表 | 归属 | .81 库 | 页面数 | API 数 |", "|---|---|---|---:|---:|"]
    for r in wide:
        md.append(f"| `{r[0]}` | {r[1]} | {r[2]} | {r[8]} | {r[7]} |")
    why = collections.defaultdict(list)
    for p in no_api:
        why[p["why"].split("：")[0]].append(p)
    md += ["", f"**前端调了、服务端没有的 API（{len(missing)}）**：" + ("；".join(f"`{k}`" for k in missing) or "无"),
           "", f"**不调接口的页面（{len(no_api)}）**：按追到的实现类归因，明细见 [01-页面.tsv](01-页面.tsv) 末列。", "",
           "| 原因 | 页面数 | 页面 |", "|---|---:|---|"]
    for w in sorted(why, key=lambda w: -len(why[w])):
        md.append(f"| {w} | {len(why[w])} | " + "、".join(f"`{p['key']}`" for p in sorted(why[w], key=lambda p: p["key"])) + " |")
    md += [
           "", f"**公共上下文（链路在此截断）**：`{'`、`'.join(sorted(CONTEXT_CLASSES))}` 是 B 端请求解析身份、门店范围与权限的入口，"
           f"本清单 {len(CONTEXT_TABLES['__apis__'])} 个 API 经过它。它读的表不计入各页面，单列如下："
           + "、".join(f"`{t}`" for t in sorted(t for t in CONTEXT_TABLES if t != "__apis__")) + "。",
           "", "## 4 关联键", "",
           "页面 `模块/Screen`；API `方法 路径模板`（参数写 `{}`）；Controller / 服务 `类全名#方法`（省略 `ai.neargo.shop.`）；Mapper `类全名#方法`；表名小写。"
           "原型编号来自 [页面编号.tsv](页面编号.tsv)（依据优先级：Pocket 代码里 Screen 上方 KDoc 的首个编号 → 页面标题与 `pocket/docs/手持收银机v58页面与套餐功能矩阵` 功能入口同名 → 人工对照原型稿 `pocket/prototype/v58-handheld`；确实没有原型的写「无原型」与原因，「依据」列逐行写明），业务域取自该矩阵（矩阵没有的新编号，如 Z05–Z13、Q04、Q05，业务域留空）。", ""]
    return "\n".join(md)


def render_chains(pages, eps, tab_use, design):
    md = ["# 零售调用链 · 按页面", "",
          "> 生成：`python3 backend/scripts/gen-retail-chain.py`。每页：接口（首屏 / 操作）→ Controller 方法 → 直接调用的服务方法 → 落到的表。"
          "方法级明细（含 Mapper 方法、句柄）见 [11-API-表.tsv](11-API-表.tsv)，页面与接口的调用点见 [10-页面-API.tsv](10-页面-API.tsv)。表名后标 ⓓ 为门店交易库设计表（`n_trade_full`）。", ""]
    by_group = collections.defaultdict(list)
    for p in pages:
        by_group[p["group"]].append(p)
    for g in sorted(by_group):
        md += [f"## {g}", ""]
        for p in sorted(by_group[g], key=lambda p: (p["code"] or "~", p["key"])):
            title = f"{p['code']} {p['title']}".strip()
            md += [f"### {title + ' · ' if title else ''}`{p['key']}`", "",
                   f"位置 `{p['loc']}`" + (f"；路由 {'、'.join(p['routes'])}" if p["routes"] else "") +
                   (f"；业务域 {p['domain']}" if p["domain"] else ""), ""]
            if not p["all"]:
                md += ["未追到接口。", ""]
                continue
            md += ["| 时机 | API | Controller#方法 | 服务方法（直接） | 表 |", "|---|---|---|---|---|"]
            for k in sorted(p["all"], key=lambda k: (k not in p["first"], k)):
                when = "首屏" if k in p["first"] else "操作"
                hits = eps.get(k, [])
                if not hits:
                    md.append(f"| {when} | `{k}` | **服务端无** |  |  |")
                    continue
                for e in hits:
                    svcs = sorted(svc_name(dbmap_ix, s) for s in e["first"])
                    tabs = sorted({c[4] if c[4] != "?" else "（表未解析）" for c in e["calls"]})
                    md.append(f"| {when} | `{k}` | `{e['ctl']}` | " + "<br>".join(f"`{s}`" for s in svcs) + " | " +
                              ", ".join(t + (" ⓓ" if t in design else "") for t in tabs) + " |")
            md.append("")
    return "\n".join(md)


if __name__ == "__main__":
    main()
