#!/usr/bin/env python3
"""目标形态 DDL：在现行设计 DDL 上套用 2026-12-22 用户定的库表决定（零售任务清单 T7.1–T7.5）。

    python3 scripts/gen-target-ddl.py            # 生成
    python3 scripts/gen-target-ddl.py --check    # 只核对产物是否最新
    python3 scripts/gen-target-ddl.py --gate [--check | --write-allowlist]
        # 用目标形态跑一遍比对闸门（scripts/check-ddl-vs-flyway.py 的逻辑，临时 MySQL）：先把每个目标库实建一遍，
        # 再与模块迁移比表名和主键/唯一键；白名单用 ddl-target/flyway-drift-allowlist.tsv，不动现行设计的那份

输入：n_base、n_report 的规划原稿取自 ddl-target/inputs/，其他库取自 docs/technical/design/schema/ddl/<库>.sql（现行结构，实体生成器与测试建库在读，本脚本不改它）
      docs/technical/design/schema/ddl-target/rules.json（规则：拆表、改名、键、注释，一处改）
产物：docs/technical/design/schema/ddl-target/<库>.sql      目标形态建表语句
      docs/technical/design/schema/ddl-target/changes.tsv   逐项改动（库、表、对象、任务、改动、原、新）
      docs/technical/design/数据库设计/字段/<库>.md          这几个库的字段文档：字段表与键按目标形态重出，其余文字原样
      docs/technical/库表目标形态-迁移与改名清单.md          其中「逐表改动」一段（两个生成标记之间），其余文字原样

为什么另放一处而不原地改：05-n_trade.sql 等现行设计 DDL 同时是实体生成器（pre-push 闸门）和十几条
MySQL 测试的建表来源，等于「现行结构」。目标形态先行于模块迁移，原地改会让它们全部对不上。
现行结构变了（新迁移 + ddl/ 同步）之后重跑本脚本，目标形态跟着变。

规则的顺序：去表（T7.5）→ 补表（T7.4）→ 拆表与去重复状态列（T7.1）→ 物理主键引用改业务编号、
编号非空、键补齐、状态注释（T7.4）→ 时间统一 datetime(3)（T7.2）→ 金额统一 _amount（T7.3）。
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / 'docs/technical/design/schema/ddl'
OUT = ROOT / 'docs/technical/design/schema/ddl-target'
FIELDS = ROOT / 'docs/technical/design/数据库设计/字段'
LIST_DOC = ROOT / 'docs/technical/库表目标形态-迁移与改名清单.md'
RULES = json.loads((OUT / 'rules.json').read_text(encoding='utf-8'))
LIBS = RULES['libs']  # 库名 -> {file, title}

COL = re.compile(r'^\s*`(\w+)`\s+(.*)$')
KEY = re.compile(r'^\s*(PRIMARY KEY|UNIQUE KEY|KEY)\s*(?:`(\w+)`\s*)?\((.*)\)\s*$')
CREATE = re.compile(r'^CREATE TABLE (?:IF NOT EXISTS )?`?(\w+)`? \($')
COMMENT = re.compile(r"COMMENT '((?:[^'\\]|\\.|'')*)'\s*$")
TYPE = re.compile(r'^(\w+(?:\([^)]*\))?(?: unsigned)?)')
NOW3 = 'CURRENT_TIMESTAMP(3)'


class Col:
    def __init__(self, name, body):
        self.name, self.body = name, body

    @property
    def type(self):
        return TYPE.match(self.body).group(1)

    @property
    def comment(self):
        m = COMMENT.search(self.body)
        return m.group(1) if m else ''

    def set_comment(self, text):
        self.body = COMMENT.sub(lambda _: f"COMMENT '{text}'", self.body)

    @property
    def not_null(self):
        return 'NOT NULL' in self.body

    def line(self):
        return f'  `{self.name}` {self.body}'


class Key:
    def __init__(self, kind, name, cols):
        self.kind, self.name, self.cols = kind, name, cols  # cols: 原样的列串（含前缀长度）

    def col_names(self):
        return [re.match(r'`(\w+)`', c.strip()).group(1) for c in self.cols]

    def line(self):
        name = f' `{self.name}`' if self.name else ''
        return f"  {self.kind}{name} ({', '.join(c.strip() for c in self.cols)})"


class Table:
    def __init__(self, name, pre, body, tail):
        self.name, self.pre, self.tail = name, pre, tail
        self.cols, self.keys, self.extra = [], [], []  # extra：CHECK 约束等，原样保留
        self.old_name, self.new_cols, self.split_from = {}, {}, None  # 给字段文档写「来源」用
        for raw in body:
            line = raw.rstrip().rstrip(',')
            if not line.strip():
                continue
            m = COL.match(line)
            if m:
                self.cols.append(Col(m.group(1), m.group(2)))
                continue
            k = KEY.match(line)
            if not k:
                if not re.match(r'\s*(CONSTRAINT|FULLTEXT KEY|SPATIAL KEY)\b', line):
                    raise SystemExit(f'{name}: 认不出的行 {raw!r}')
                self.extra.append(line)
                continue
            self.keys.append(Key(k.group(1), k.group(2), split_cols(k.group(3))))

    def col(self, name):
        for c in self.cols:
            if c.name == name:
                return c
        raise SystemExit(f'{self.name}: 没有列 {name}')

    def has(self, name):
        return any(c.name == name for c in self.cols)

    def key(self, name):
        for k in self.keys:
            if k.name == name:
                return k
        raise SystemExit(f'{self.name}: 没有键 {name}')

    @property
    def comment(self):
        m = re.search(r"COMMENT='([^']*)'", self.tail)
        return m.group(1) if m else ''

    def text(self):
        body = [c.line() for c in self.cols] + [k.line() for k in self.keys] + self.extra
        return '\n'.join(self.pre + [f'CREATE TABLE `{self.name}` ('] + [',\n'.join(body)] + [self.tail])


def split_cols(s):
    out, depth, cur = [], 0, ''
    for ch in s:
        if ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
        if ch == ',' and depth == 0:
            out.append(cur)
            cur = ''
        else:
            cur += ch
    return out + [cur]


def parse(text):
    lines = text.split('\n')
    tables, pending, i = [], [], 0
    while i < len(lines):
        m = CREATE.match(lines[i])
        if m:
            body = []
            i += 1
            while not lines[i].startswith(')'):
                body.append(lines[i])
                i += 1
            tables.append(Table(m.group(1), pending, body, lines[i]))
            pending = []
        else:
            pending.append(lines[i])
        i += 1
    return tables, pending


class Lib:
    def __init__(self, name):
        self.name = name
        self.file = LIBS[name]['file']
        # 规划稿依赖拆表前的品牌绑定及报表草案，不能用模块实建结构反推。
        self.input_dir = 'inputs' if name in ('n_base', 'n_report') else '../ddl'
        source = OUT / self.input_dir
        self.tables, self.trailer = parse((source / self.file).read_text(encoding='utf-8'))
        self.head = self.tables[0].pre
        self.tables[0].pre = []
        self.changes = []

    def table(self, name):
        for t in self.tables:
            if t.name == name:
                return t
        raise SystemExit(f'{self.name}: 没有表 {name}')

    def log(self, table, obj, task, kind, before='', after=''):
        self.changes.append((self.name, table, obj, task, kind, before, after))

    def insert_after(self, anchor, table):
        idx = self.tables.index(self.table(anchor))
        table.pre = ['']
        self.tables.insert(idx + 1, table)


def rule(section, lib, default=None):
    return RULES.get(section, {}).get(lib.name, {} if default is None else default)


# ---------- T7.5 去表 ----------
def drop_tables(lib):
    for name, why in rule('drop_tables', lib).items():
        t = lib.table(name)
        lib.tables.remove(t)
        lib.log(name, '（整表）', 'T7.5', '从业务库设计拿掉', t.comment, why)


# ---------- T7.4 补表（取自模块迁移的建表语句） ----------
def add_tables(lib):
    for spec in rule('add_tables', lib, []):
        tables, _ = parse((ROOT / spec['source']).read_text(encoding='utf-8'))
        t = next(x for x in tables if x.name == spec['table'])
        lib.insert_after(spec['after'], t)
        lib.log(t.name, '（整表）', 'T7.4', '补进设计', '', f"取自 {spec['source']}")


# ---------- T7.1 拆表、去重复状态列 ----------
EXT_HEAD = [
    ('id', "bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增'"),
    ('tenant_no', "varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号'"),
]
EXT_TAIL = [
    ('version', "bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1'"),
    ('created_at', f"datetime(3) NOT NULL DEFAULT {NOW3} COMMENT '创建时间'"),
    ('created_by', "varchar(64) DEFAULT NULL COMMENT '创建人'"),
    ('updated_at', f"datetime(3) NOT NULL DEFAULT {NOW3} ON UPDATE {NOW3} COMMENT '更新时间，每次修改自动更新'"),
    ('updated_by', "varchar(64) DEFAULT NULL COMMENT '更新人'"),
]


def split_tables(lib):
    for main_name, spec in rule('split', lib).items():
        main = lib.table(main_name)
        anchor = main_name
        ref = main.col(spec['ref'])
        for ext in spec['ext']:
            t = Table(ext['table'], [''], [], f") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='{ext['comment']}';")
            t.cols = [Col(n, b) for n, b in EXT_HEAD]
            t.cols.append(Col(ref.name, f"{ref.type} COLLATE utf8mb4_bin NOT NULL COMMENT '{spec['ref_comment']}'"))
            t.split_from = main_name
            t.new_cols = {c.name: '' for c in t.cols}
            for name in ext['columns']:
                c = main.col(name)
                main.cols.remove(c)
                t.cols.append(c)
                lib.log(main_name, name, 'T7.1', '列移到扩展表', main_name, ext['table'])
            t.cols += [Col(n, b) for n, b in EXT_TAIL]
            t.keys = [Key('PRIMARY KEY', None, ['`id`']),
                      Key('UNIQUE KEY', f"uk_{ext['table'].replace('ord_store_order', 'oso')}_order", ['`tenant_no`', f'`{ref.name}`'])]
            for k in ext.get('keys', []):
                t.keys.append(Key(k['kind'], k['name'], [f'`{c}`' for c in k['columns']]))
            lib.insert_after(anchor, t)
            anchor = ext['table']
            lib.log(ext['table'], '（整表）', 'T7.1', '新建扩展表', '', f"{ext['comment']}；{len(ext['columns'])} 列自 {main_name} 移来")
        for name, why in spec.get('drop_columns', {}).items():
            c = main.col(name)
            main.cols.remove(c)
            lib.log(main_name, name, 'T7.1', '去掉重复状态列', c.comment, why)
        for name in spec.get('drop_keys', []):
            k = main.key(name)
            main.keys.remove(k)
            lib.log(main_name, name, 'T7.1', '键随列移走或去掉', k.line().strip(), spec.get('drop_keys_note', {}).get(name, ''))
        for k in spec.get('add_keys', []):
            main.keys.append(Key(k['kind'], k['name'], [f'`{c}`' for c in k['columns']]))
            lib.log(main_name, k['name'], 'T7.1', '补键', '', f"{k['kind']} ({', '.join(k['columns'])})；{k.get('why', '')}")
        left = {c.name for c in main.cols}
        for k in main.keys:
            missing = [c for c in k.col_names() if c not in left]
            if missing:
                raise SystemExit(f'{main_name}: 键 {k.name} 还引用已移走的列 {missing}')


# ---------- T7.4 物理主键引用改业务编号 ----------
def id_refs(lib):
    for spec in rule('id_refs', lib, []):
        t = lib.table(spec['table'])
        c = t.col(spec['column'])
        before = f'{c.name} {c.type}：{c.comment}'
        new = [Col(n['name'], n['definition']) for n in spec['replace_with']]
        for n in new:
            if n.type == c.type:  # 类型没变：只是改名
                t.old_name[n.name] = t.old_name.pop(c.name, c.name)
            else:
                t.new_cols[n.name] = f'替代 `{c.name}`'
        idx = t.cols.index(c)
        t.cols[idx:idx + 1] = new
        for k in t.keys:
            if c.name in k.col_names():
                names = [f'`{n.name}`' for n in new]
                pos = k.col_names().index(c.name)
                k.cols[pos:pos + 1] = names
        lib.log(t.name, c.name, 'T7.4', '物理主键引用改业务编号', before, '；'.join(f"{n.name} {n.type}" for n in new) + '；' + spec['why'])


# ---------- T7.4 编号非空、键补齐、状态注释 ----------
SCOPE = ('tenant_no', 'entity_no', 'store_no')


def tighten(lib, t, name, kind):
    default = None
    if isinstance(name, list):  # [列名, 默认值]：非空且给默认值（如 ''），用于键里允许「没有」的列
        name, default = name
    c = t.col(name)
    if c.not_null:
        return
    before = c.body
    if name == 'tenant_no':
        default = "'MAIN'"
    c.body = re.sub(r'\s+DEFAULT NULL', f' NOT NULL DEFAULT {default}' if default else ' NOT NULL', c.body, count=1)
    if not c.not_null:
        raise SystemExit(f'{t.name}.{name}: 没有 DEFAULT NULL 可改')
    lib.log(t.name, name, 'T7.4', kind, short(before), short(c.body))


def not_null(lib):
    """在 keys() 之后跑：业务编号非空；带着它的唯一键里的租户、主体、门店列一并非空。"""
    for tname, cols in rule('own_no', lib).items():
        if tname.startswith('_'):
            continue
        t = lib.table(tname)
        for name in cols:
            tighten(lib, t, name, '业务编号改非空')
        covered = False
        for k in t.keys:
            names = k.col_names()
            if k.kind != 'UNIQUE KEY' or not set(names) & set(cols):
                continue
            if all(n in cols or n in SCOPE or t.col(n).not_null for n in names):
                covered = True
                for n in names:
                    if n in SCOPE:
                        tighten(lib, t, n, '唯一键里的范围列改非空')
        if not covered:
            raise SystemExit(f'{tname}: 业务编号 {cols} 没有能生效的唯一键（键里其余列须非空，或是租户、主体、门店），在 rules.json 的 keys 里补')
    for tname, cols in rule('not_null', lib).items():
        t = lib.table(tname)
        for name in cols:
            tighten(lib, t, name, '键列改非空')


def keys(lib):
    spec_all = rule('keys', lib)
    keep_plain = rule('uk_keep_plain', lib)
    for t in lib.tables:
        spec = spec_all.get(t.name, {})
        for name, why in spec.get('drop', {}).items():
            k = t.key(name)
            t.keys.remove(k)
            lib.log(t.name, name, 'T7.4', '去键', k.line().strip(), why)
        for k in t.keys:
            if k.kind == 'KEY' and k.name and k.name.startswith('uk_'):
                if f'{t.name}.{k.name}' in keep_plain:
                    continue
                k.kind = 'UNIQUE KEY'
                lib.log(t.name, k.name, 'T7.4', '名为 uk_ 的普通索引改成唯一键', 'KEY', f"UNIQUE KEY ({', '.join(k.col_names())})")
        for k in spec.get('add', []):
            for c in k['columns']:
                t.col(c)
            t.keys.append(Key(k['kind'], k['name'], [f'`{c}`' for c in k['columns']]))
            lib.log(t.name, k['name'], 'T7.4', '补唯一键' if k['kind'] == 'UNIQUE KEY' else '补索引', '',
                    f"{k['kind']} ({', '.join(k['columns'])})；{k.get('why', '')}")
    for tname in spec_all:
        lib.table(tname)
    for item in keep_plain:
        lib.table(item.split('.')[0]).key(item.split('.')[1])


def comments(lib):
    for item, text in rule('comments', lib).items():
        if '.' not in item:  # 只写表名：改表注释，值是 [原文片段, 换成, 任务, 改动说明]
            old, new, task, kind = text
            t = lib.table(item)
            if old not in t.tail:
                raise SystemExit(f'{item}: 表注释里找不到 {old!r}')
            before = t.comment
            t.tail = t.tail.replace(old, new)
            lib.log(item, '（表注释）', task, kind, before, t.comment)
            continue
        tname, cname = item.split('.')
        task, kind = 'T7.4', '状态列注释写明取值'
        if isinstance(text, list):  # [注释, 任务, 改动说明]：别的任务连带要改的注释
            text, task, kind = text
        c = lib.table(tname).col(cname)
        before = c.comment
        c.set_comment(text)
        lib.log(tname, cname, task, kind, before, text)


# ---------- T7.2 时间 ----------
MS_NAME = re.compile(r'(_at|_until|_deadline)(_ms)?$|^at$')
MS_NOTE = re.compile(r'（(?:epoch )?毫秒(?:时间戳)?）|（毫秒时间戳），?|，毫秒$|时间戳（毫秒）|（毫秒）')


def times(lib):
    spec = RULES['time']
    exclude, rename, include = set(spec['exclude']), spec['rename'], set(spec['include'])
    for t in lib.tables:
        for c in t.cols:
            item = f'{t.name}.{c.name}'
            if c.type == 'timestamp':
                before = c.body
                c.body = c.body.replace('timestamp', 'datetime(3)', 1).replace('DEFAULT CURRENT_TIMESTAMP ', f'DEFAULT {NOW3} ') \
                    .replace('ON UPDATE CURRENT_TIMESTAMP ', f'ON UPDATE {NOW3} ')
                lib.log(t.name, c.name, 'T7.2', 'timestamp 改 datetime(3)', 'timestamp', 'datetime(3)')
                continue
            if c.type != 'bigint' or item in exclude or not (MS_NAME.search(c.name) or item in include):
                continue
            body = c.body[len('bigint'):]
            zero = re.search(r"NOT NULL DEFAULT '?0'?", body)
            if zero:  # 0 表示没发生：目标形态用空
                body = body.replace(zero.group(0), 'DEFAULT NULL')
            c.body = 'datetime(3)' + body
            text = MS_NOTE.sub('', c.comment).replace('（毫秒时间戳，', '（').replace('时间戳', '时间').strip()
            c.set_comment(text)
            new = rename.get(item, c.name)
            note = '毫秒数 bigint 改 datetime(3)' + ('；0 改为空' if zero else '') + ('；列名去掉 _ms' if new != c.name else '')
            lib.log(t.name, c.name, 'T7.2', note, f'{c.name} bigint', f'{new} datetime(3)')
            rename_col(t, c, new)


# ---------- T7.3 金额 ----------
def money(lib):
    explicit = RULES['money']['rename']
    for t in lib.tables:
        for c in list(t.cols):
            item = f'{t.name}.{c.name}'
            if item in explicit:
                new, kind = explicit[item], '不带后缀的金额列加 _amount' if not c.name.endswith('_minor') else '_minor 改 _amount'
            elif c.name.endswith('amount_minor'):
                new, kind = c.name[:-len('_minor')], '_minor 改 _amount（已含 amount，去掉 _minor）'
            elif c.name.endswith('_minor'):
                new, kind = c.name[:-len('_minor')] + '_amount', '_minor 改 _amount'
            else:
                continue
            if t.has(new):
                raise SystemExit(f'{item}: 改名为 {new} 与现有列冲突，在 rules.json 的 money.rename 里指定')
            lib.log(t.name, c.name, 'T7.3', kind, c.name, new)
            rename_col(t, c, new)


def rename_col(table, col, new):
    if new == col.name:
        return
    old = col.name
    col.name = new
    table.old_name[new] = table.old_name.pop(old, old)
    for k in table.keys:
        k.cols = [re.sub(rf'`{old}`', f'`{new}`', c) for c in k.cols]
    for c in table.cols:  # 生成列表达式里的引用
        if 'GENERATED ALWAYS' in c.body:
            c.body = c.body.replace(f'`{old}`', f'`{new}`')


def short(body):
    return COMMENT.sub('', body).strip()


def build():
    outputs, changes = {}, []
    pre_names = set()
    libs = [Lib(name) for name in LIBS]
    for lib in libs:
        pre_names |= {f'{t.name}.{c.name}' for t in lib.tables for c in t.cols}
        drop_tables(lib)
        add_tables(lib)
        pre_names |= {f'{t.name}.{c.name}' for t in lib.tables for c in t.cols}
        split_tables(lib)
        id_refs(lib)
        keys(lib)
        not_null(lib)
        comments(lib)
        times(lib)
        money(lib)
        head = [
            f"-- {LIBS[lib.name]['title']} {lib.name}：目标形态（2026-12-22 用户决定，零售任务清单 T7.1–T7.5）。",
            f"-- 由 scripts/gen-target-ddl.py 从 {lib.input_dir}/{lib.file} 加 rules.json 的规则生成，不要手改；改规则后重跑。",
            f"-- 规划输入与目标形态的差异见 changes.tsv，现行迁移对照见 ../ddl/flyway-map.json，",
            "-- 落地要走各模块的迁移，清单见 docs/technical/库表目标形态-迁移与改名清单.md。",
            '',
        ]
        keep = [line for line in lib.head if not line.startswith('--')]
        while keep and not keep[0].strip():
            keep.pop(0)
        while keep and not keep[-1].strip():
            keep.pop()
        outputs[lib.file] = '\n'.join(head + keep + ['', '']) + '\n'.join(t.text() for t in lib.tables) \
            + '\n' + '\n'.join(lib.trailer)
        changes += lib.changes
    for section in ('exclude', 'include'):
        for item in RULES['time'][section]:
            if item not in pre_names:
                raise SystemExit(f'rules.json time.{section}: 找不到 {item}')
    for task in ('time', 'money'):
        for item, new in RULES[task]['rename'].items():
            if item in pre_names:
                continue
            # 旧列没了、新列在：改名已随迁移进了 ddl/，规则用不上了。两个都没有才是规则写错
            if f"{item.split('.')[0]}.{new}" not in pre_names:
                raise SystemExit(f'rules.json {task}.rename: 找不到 {item}')
            print(f'提示：{item} 改名为 {new} 已经落地，rules.json {task}.rename 里这条可以删掉', file=sys.stderr)
    rows = ['\t'.join(('库', '表', '对象', '任务', '改动', '原', '新'))] + ['\t'.join(c) for c in changes]
    outputs['changes.tsv'] = '\n'.join(rows) + '\n'
    for lib in libs:
        path = FIELDS / LIBS[lib.name]['fields_doc']
        outputs[path] = field_doc(lib, path.read_text(encoding='utf-8'))
    if LIST_DOC.exists():
        outputs[LIST_DOC] = list_doc(libs, LIST_DOC.read_text(encoding='utf-8'))
    return outputs


# ---------- 迁移与改名清单：逐表那一段按 changes 重出 ----------
GEN_START, GEN_END = '<!-- 生成开始：逐表改动（gen-target-ddl.py，勿手改） -->', '<!-- 生成结束 -->'


def list_doc(libs, text):
    a, b = text.index(GEN_START) + len(GEN_START), text.index(GEN_END)
    out = ['']
    total = {}
    for lib in libs:
        for c in lib.changes:
            total[c[3]] = total.get(c[3], 0) + 1
    tasks = ('T7.1', 'T7.2', 'T7.3', 'T7.4', 'T7.5')
    out += ['| 库 | 有改动的表 | 改动项 | T7.1 | T7.2 | T7.3 | T7.4 | T7.5 | 其它任务连带 |', '|---|---:|---:|---:|---:|---:|---:|---:|---:|']
    for lib in libs:
        by = {}
        for c in lib.changes:
            by[c[3]] = by.get(c[3], 0) + 1
        tables = {c[1] for c in lib.changes}
        out.append(f"| {LIBS[lib.name]['title']} `{lib.name}` | {len(tables)} | {len(lib.changes)} | "
                   + ' | '.join(str(by.get(t, 0)) for t in tasks) + f" | {sum(v for k, v in by.items() if k not in tasks)} |")
    out.append(f"| 合计 | {sum(len({c[1] for c in lib.changes}) for lib in libs)} | {sum(total.values())} | "
               + ' | '.join(str(total.get(t, 0)) for t in tasks) + f" | {sum(v for k, v in total.items() if k not in tasks)} |")
    for lib in libs:
        out += ['', f"### {LIBS[lib.name]['title']} `{lib.name}`", '',
                '| 表 | 列改名（迁移 RENAME COLUMN，代码改实体字段与 SQL） | 列改类型（迁移要换算回填） | 非空与键（迁移前先核存量） | 结构（拆表、增删列、整表） |',
                '|---|---|---|---|---|']
        order, rows = [], {}
        for c in lib.changes:
            if c[1] not in rows:
                order.append(c[1])
                rows[c[1]] = {'rename': [], 'type': [], 'ts': 0, 'key': [], 'shape': [], 'note': 0}
            cell(rows[c[1]], c)
        for name in order:
            r = rows[name]
            if r['ts']:
                r['type'].append(f"`updated_at` 等 {r['ts']} 列 timestamp → datetime(3)" if r['ts'] > 1 else '`updated_at` timestamp → datetime(3)')
            if r['note']:
                r['shape'].append(f"注释 {r['note']} 处（不用迁移）")
            out.append(f"| `{name}` | " + ' | '.join('；'.join(r[k]) or '—' for k in ('rename', 'type', 'key', 'shape')) + ' |')
    return text[:a] + '\n'.join(out) + '\n\n' + text[b:]


def cell(r, c):
    _, table, obj, task, kind, before, after = c
    if task == 'T7.3':
        r['rename'].append(f'`{before}` → `{after}`')
    elif task == 'T7.2' and kind.startswith('timestamp'):
        r['ts'] += 1
    elif task == 'T7.2':
        old, new = before.split(' ')[0], after.split(' ')[0]
        r['type'].append((f'`{old}` → `{new}`' if old != new else f'`{old}`') + ' 毫秒数 → datetime(3)')
    elif kind in ('业务编号改非空', '唯一键里的范围列改非空', '键列改非空'):
        r['key'].append(f'`{obj}` 非空')
    elif kind == '名为 uk_ 的普通索引改成唯一键':
        r['key'].append(f'`{obj}` 改唯一')
    elif kind in ('补唯一键', '补索引', '补键'):
        r['key'].append(('加唯一 ' if 'UNIQUE' in after else '加索引 ') + f"`{obj}`{after.split('；')[0].split('KEY ')[1]}")
    elif kind in ('去键', '键随列移走或去掉'):
        r['key'].append(f'去 `{obj}`')
    elif kind == '物理主键引用改业务编号':
        new = after.split('；')[0]
        r['shape'].append(f'`{obj}` → ' + (f"`{new.split(' ')[0]}`" if new.strip() and ' ' in new else '去掉') + '（引用改业务编号）')
    elif kind == '列移到扩展表':
        r['shape'].append(f'`{obj}` 移到 `{after}`')
    elif kind == '去掉重复状态列':
        r['shape'].append(f'去掉 `{obj}`')
    elif kind == '新建扩展表':
        r['shape'].append('新建（自门店订单拆出，要回填）')
    elif kind == '补进设计':
        r['shape'].append('补进设计（迁移已建，不用再建）')
    elif kind == '从业务库设计拿掉':
        r['shape'].append('整表拿掉（迁移本来就没建）')
    else:
        r['note'] += 1


# ---------- 字段文档：字段表与键按目标形态重出 ----------
PUBLIC = ('id', 'created_at', 'updated_at', 'created_by', 'updated_by', 'version', 'deleted')
DOC_MARK = '字段表与「目标形态的键」一行由 `scripts/gen-target-ddl.py` 按[目标形态](../../schema/ddl-target/README.md)重出'
KEY_LINE = '目标形态的键：'
ROW = re.compile(r'^\| `(\w+)` \|')


def field_doc(lib, text):
    cfg = LIBS[lib.name]
    alias = RULES.get('doc_alias', {}).get(lib.name, {})  # 文档小节名 -> 设计 DDL 表名
    lines = text.split('\n')
    heads = [i for i, line in enumerate(lines) if line.startswith('## ') or line.startswith('### ')]
    if DOC_MARK not in text:
        first = next(i for i, line in enumerate(lines) if line.startswith('状态：'))
        lines.insert(first + 1, f'2026-12-22：{DOC_MARK}，列名、类型、说明与目标形态 DDL 一致；手改会被覆盖，要改去改 `ddl-target/rules.json`。'
                     '键以「目标形态的键」为准，「唯一键与索引」一行是当初的设计意图。小节名与设计 DDL 表名不同的，节内注明了 DDL 表名。')
        heads = [i for i, line in enumerate(lines) if line.startswith('## ') or line.startswith('### ')]
    blocks, pos = [lines[:heads[0]]], heads + [len(lines)]
    for a, b in zip(pos, pos[1:]):
        blocks.append(lines[a:b])
    section = {}  # 设计 DDL 表名 -> 小节在 blocks 里的下标
    for n, block in enumerate(blocks[1:], 1):
        if block[0].startswith('### '):
            name = block[0][4:].strip()
            section[alias.get(name, name)] = n
    sources = {name: existing_sources(blocks[n]) for name, n in section.items()}
    done, extra = {}, {}  # extra：没有小节的表，插在前一张表的小节后面
    prev = None
    for t in lib.tables:
        main = sources.get(t.split_from, {}) if t.split_from else {}
        if t.name in section:
            n = section[t.name]
            done[n] = render(t, blocks[n], sources[t.name], main, cfg, blocks[n][0][4:].strip())
            prev = n
        else:
            block = [f'### {t.name}', '', t.comment, '']
            extra.setdefault(prev, []).append(render(t, block, {}, main, cfg, t.name))
    for name, why in rule('drop_tables', lib).items():
        if name in section:
            n = section[name]
            done[n] = [blocks[n][0], '', f'已从设计里拿掉（2026-12-22，零售任务 T7.5），不建表。去向：{why}', '']
    out = []
    for n, block in enumerate(blocks):
        out += done.get(n, block)
        for more in extra.get(n, []):
            out += more
    for more in extra.get(None, []):
        out += more
    return '\n'.join(out)


def existing_sources(block):
    out = {}
    for line in block:
        m = ROW.match(line)
        if m:
            cell = line.rstrip().rstrip('|').split('|')[-1].strip()
            out[m.group(1)] = re.split(r'；原名 `|；自 `', cell)[0]
    return out


def render(t, block, own, main, cfg, title):
    table_at = [i for i, line in enumerate(block) if line.startswith('|')]
    before = block[1:table_at[0]] if table_at else block[1:]
    after = [line for line in (block[table_at[-1] + 1:] if table_at else []) if not line.startswith(KEY_LINE)]
    note = f'设计 DDL 里的表名：`{t.name}`。'
    before = [line for line in before if line != note]
    while before and not before[-1].strip():
        before.pop()
    while before and not before[0].strip():
        before.pop(0)
    if title != t.name:
        before.append(note)
    rows = ['| 字段 | 类型 | 说明 | 来源 |', '|---|---|---|---|']
    for c in t.cols:
        if c.name in PUBLIC and not cfg.get('fields_doc_public'):
            continue
        old = t.old_name.get(c.name, c.name)
        if c.name in t.new_cols:
            src = '新增（2026-12-22）' + ('，' + t.new_cols[c.name] if t.new_cols[c.name] else '')
        else:
            src = own.get(old) or own.get(c.name) or main.get(old) or ('公共' if c.name in PUBLIC else '设计 DDL')
            if old != c.name:
                src += f'；原名 `{old}`'
            if t.split_from:
                src += f'；自 `{t.split_from}` 移来'
        text = c.comment.replace("''", "'").replace('|', '\\|')
        rows.append(f'| `{c.name}` | {c.type} | {text} | {src} |')
    uniq = [k for k in t.keys if k.kind == 'UNIQUE KEY']
    plain = [k for k in t.keys if k.kind == 'KEY']
    parts = []
    if uniq:
        parts.append('唯一 ' + '、'.join(f"`{k.name}`（{' + '.join(k.col_names())}）" for k in uniq))
    if plain:
        parts.append('索引 ' + '、'.join(f"`{k.name}`（{' + '.join(k.col_names())}）" for k in plain))
    key_line = KEY_LINE + ('；'.join(parts) if parts else '只有主键') + '。'
    while after and not after[0].strip():
        after.pop(0)
    while after and not after[-1].strip():
        after.pop()
    return [f'### {title}', ''] + before + [''] + rows + [''] + (after + [''] if after else []) + [key_line, '']


def gate(argv):
    """目标形态过比对闸门：借用 check-ddl-vs-flyway.py，只把设计目录和白名单换成目标形态的。"""
    import importlib.util
    spec = importlib.util.spec_from_file_location('ddlchk', ROOT / 'scripts/check-ddl-vs-flyway.py')
    chk = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(chk)
    chk.DDL_DIR = OUT
    chk.ALLOWLIST = OUT / 'flyway-drift-allowlist.tsv'
    server = chk.Server(None, None)
    failed = []
    try:  # 没有迁移序列的库闸门不建表，这里先全部实建一遍，保证目标形态的语句能执行
        for name, cfg in LIBS.items():
            db = f'zz_target_{name}'
            server.run(f'DROP DATABASE IF EXISTS `{db}`; CREATE DATABASE `{db}` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;')
            code, _, err = server.run(chk.design_sql(OUT / cfg['file']), db, check=False)
            _, out, _ = server.run(f"SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='{db}'")
            print(f"  实建 {name:<10} " + (f'失败：{chk.first_error(err)}' if code else f'{out.strip()} 张表'), file=sys.stderr)
            if code:
                failed.append(name)
    finally:
        server.close()
    if failed:
        sys.exit('目标形态建表失败：' + '、'.join(failed))
    sys.argv = [sys.argv[0]] + [a for a in argv if a != '--gate'] + [x for name in LIBS for x in ('--lib', name)]
    sys.exit(chk.main())


def main():
    if '--gate' in sys.argv:
        gate(sys.argv[1:])
    outputs = build()
    stale = []
    for name, text in outputs.items():
        path = OUT / name  # 字段文档的键本身就是绝对路径
        if '--check' in sys.argv:
            if not path.exists() or path.read_text(encoding='utf-8') != text:
                stale.append(path.name)
        else:
            path.write_text(text, encoding='utf-8')
    if stale:
        sys.exit('目标形态过期：' + '、'.join(stale) + '。重跑 python3 scripts/gen-target-ddl.py')
    rows = outputs['changes.tsv'].count('\n') - 1
    print(f"{'最新' if '--check' in sys.argv else '已生成'}：{len(LIBS)} 个库，{rows} 项改动，{len(LIBS)} 份字段文档")


if __name__ == '__main__':
    main()
