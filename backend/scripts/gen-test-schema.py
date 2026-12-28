#!/usr/bin/env python3
"""由 Flyway 迁移生成 H2 测试用 schema。

生产走 `db/migration/V*.sql`（MySQL 方言），单测走 H2（快、无外部依赖）。
两份 DDL 手工维护必然漂移，所以这里**按顺序重放迁移**再输出一份合并后的建表脚本：

  CREATE TABLE      → 收进表定义
  ALTER ... RENAME  → 改列名
  ALTER ... ADD     → 加列
  CREATE INDEX      → 丢弃（H2 建表内联不需要；唯一索引除外，转成 CONSTRAINT）

之前这个脚本只认 CREATE TABLE，V6 引入 ALTER 之后就会静默漏掉改名与新列 ——
测试库和生产库结构不一致，而 SchemaDriftTest 又只比对列集合，可能刚好放过。
所以重放是必须的，不是优化。

用法：python3 backend/scripts/gen-test-schema.py [输出文件] [迁移源目录]

**第二个参数**是给进销存独立库用的：它有自己的一条 Flyway 历史（db/inventory），
表也不在 ai_shop 里，所以要单独生成一份 H2 schema，而不是并进平台那一份 ——
并进去的话平台的 SchemaDriftTest 会把 17 张 inv_ 表当成平台表来比对。
"""
import importlib.util
import pathlib
import re
import sys
import hashlib
import json
from typing import NamedTuple

ROOT = pathlib.Path(__file__).resolve().parents[2]
MIGRATION_DIR = ROOT / "backend/shop-app/src/main/resources/db/migration"
# 支付服务 v4 的独立迁移目录（开发计划 P2）。生产上由 PayDataSourceConfig#payFlyway 在平台迁移**之后**执行，
# 这里也接在平台迁移后面重放：它会 ALTER 平台已有的 stl_* 表，顺序反了就是 ALTER 一张还不存在的表。
PAY_MIGRATION_DIR = ROOT / "backend/pay/pay-domain/src/main/resources/db/pay"
# 平台级密钥模块的独立迁移目录（W5，历史表 sec_flyway_history）。sec_* 不碰别人的表，接在 db/pay 后面重放即可
SECRET_MIGRATION_DIR = ROOT / "backend/secret/secret-store/src/main/resources/db/secret"
# 发票域的独立迁移目录（ADR-063，历史表 ivc_flyway_history）。在平台之后执行，V2 追加 mch_role 权限
INVOICE_MIGRATION_DIR = ROOT / "backend/invoice/invoice-domain/src/main/resources/db/invoice"
OUT = ROOT / "backend/shop-app/src/test/resources/schema-test.sql"

HEADER = """-- 【自动生成，勿手改】由 backend/scripts/gen-test-schema.py 重放 {source} 得到。
-- Legacy/shared H2 projection; exact native omissions are descriptor/hash-bound below.
-- Native installation/conformance is verified only on the actual supported server.
-- 与源文件的漂移由 SchemaDriftTest 拦截。
--
-- ⚠️ **种子一律是 `INSERT IGNORE`，这份产物因此可以被重放。**
--
-- 为什么必须这样：H2 是 `jdbc:h2:mem:shop;DB_CLOSE_DELAY=-1`，库在 Spring context
-- 关掉之后还活着。同一次 mvn 里起第二个 context 时，sql-init 会把这些 INSERT
-- **再跑一遍** —— 普通 INSERT 会撞主键（最常见的是 sys_industry(id)=1），
-- 而症状是**别的测试类**报「Failed to load ApplicationContext」，与那个类本身
-- 毫无关系，且**单独跑永远复现不了**（只有一个 context 时不会重放）。
--
-- 这个坑在 2026-09-29 一天内复发两次，第一次被当成「某个类多声明了 profile」
-- 修掉了症状（改 profile 只是让它排到第一个 context，排序一变就轮到别人）。
-- 幂等才是根治：谁加什么 annotation 都不再影响它。
--
-- H2 2.4.240 + MODE=MySQL 认 `INSERT IGNORE`（实测：重复插入 update count=0，
-- **保留原值不覆盖**，所以测试中途改过的数据不会被后一个 context 的重放冲掉）。
--
-- 仍然值得注意：**多一个 context 就多一次全量重放**，几百条 INSERT 的代价是实打实的。
-- 什么会多起一个 context：@ActiveProfiles 的组合不同、@TestPropertySource、
-- @MockitoBean、自定义 @DynamicPropertySource —— 它们都进 context key。
-- 写测试时只声明真正需要的那些。

"""



# Constant-set IN expressions in H2 2.4 retain the first evaluating session as
# their comparator. A pooled session closing then breaks valid CHECK writes.
# CASE compares through the current session and keeps SQL's nullable result.
_H2_LITERAL = r"(?:'(?:''|\\.|[^'\\])*'|[+-]?\d+(?:\.\d+)?)"
_H2_IN_LIST = re.compile(
    rf"(?P<column>[A-Za-z_]\w*)\s+(?P<not>NOT\s+)?IN\s*"
    rf"\(\s*(?P<values>{_H2_LITERAL}(?:\s*,\s*{_H2_LITERAL})*)\s*\)", re.I)


def _h2_session_safe_in(expression: str) -> str:
    """Rewrite full simple-column operands only; preserve quoted and complex SQL."""
    result = []
    i = 0
    previous = None
    operand_boundaries = {None, '(', 'AND', 'OR', 'NOT', 'WHEN', 'THEN', 'ELSE'}
    keywords = {'NOT', 'IN', 'NULL', 'TRUE', 'FALSE', 'AND', 'OR', 'WHEN',
                'THEN', 'ELSE', 'CASE', 'END', 'CHECK', 'AS'}
    while i < len(expression):
        char = expression[i]
        if char in "'\"`":
            # Consume the entire string/quoted identifier, including MySQL backslash
            # and doubled-quote escapes. Never inspect quoted bytes as SQL code.
            end = i + 1
            while end < len(expression):
                if expression[end] == "\\" and end + 1 < len(expression):
                    end += 2
                    continue
                if expression[end] == char:
                    if end + 1 < len(expression) and expression[end + 1] == char:
                        end += 2
                        continue
                    end += 1
                    break
                end += 1
            result.append(expression[i:end])
            previous = '<quoted>'
            i = end
            continue
        word = re.match(r"[A-Za-z_]\w*", expression[i:])
        if word:
            token = word.group()
            match = _H2_IN_LIST.match(expression, i)
            if match and previous in operand_boundaries and token.upper() not in keywords:
                column = match.group('column')
                values = re.findall(_H2_LITERAL, match.group('values'))
                cases = ''.join(f" WHEN {value} THEN TRUE" for value in values)
                converted = (f"(CASE {column}{cases} ELSE CASE WHEN {column} IS NULL "
                             "THEN NULL ELSE FALSE END END)")
                result.append("NOT " + converted if match.group('not') else converted)
                previous = ')'
                i = match.end()
            else:
                result.append(token)
                previous = token.upper()
                i += len(token)
        else:
            result.append(char)
            if not char.isspace():
                previous = char
            i += 1
    return ''.join(result)


def _h2_generated_column(col: str) -> str:
    # H2 calculates generated columns itself and has no MySQL STORED storage modifier.
    if re.search(r"\bGENERATED\s+ALWAYS\s+AS\b", col, flags=re.I):
        return _h2_session_safe_in(re.sub(r"\s+STORED\s*$", "", col, flags=re.I))
    return col


def _sql_code_mask(sql, quoted=" "):
    """Mask literal/identifier bytes so type rewrites cannot change user values."""
    out = list(sql)
    quote = None
    i = 0
    while i < len(sql):
        char = sql[i]
        if quote is not None:
            out[i] = quoted
            if char == "\\" and i + 1 < len(sql):
                out[i + 1] = quoted
                i += 2
                continue
            if char == quote:
                if i + 1 < len(sql) and sql[i + 1] == quote:
                    out[i + 1] = quoted
                    i += 2
                    continue
                quote = None
        elif char in "'\"`":
            quote = char
            out[i] = quoted
        i += 1
    return "".join(out)



def _trim_sql_line_ends(sql):
    # Only code/comment padding may be trimmed; multiline quoted value bytes survive.
    mask = _sql_code_mask(sql, quoted="\0")
    parts = []
    cursor = 0
    for match in re.finditer(r"[ \t]+(?=\r?$)", mask, re.M):
        parts.append(sql[cursor:match.start()])
        cursor = match.end()
    parts.append(sql[cursor:])
    return "".join(parts)


def _h2_type(col: str) -> str:
    # JSON is a column type only here; a DEFAULT 'JSON' is not a type token.
    col = re.sub(
        r"^(\s*(?!(?:CONSTRAINT|CHECK|PRIMARY|UNIQUE|FOREIGN|KEY|INDEX)\b)\w+\s+)JSON\b",
        r"\1TEXT", col, flags=re.I)
    replacements = []
    mask = _sql_code_mask(col)
    mysql_collation = r"utf8mb4_(?:bin|unicode_520_ci)"
    attributes = rf"\b(?:CHARACTER\s+SET\s+utf8mb4(?:\s+COLLATE\s+{mysql_collation})?|COLLATE\s+{mysql_collation})\b"
    for match in re.finditer(attributes, mask, re.I):
        replacements.append((match.start(), match.end(), ""))
    simple = r"([A-Za-z_]\w*)"
    for match in re.finditer(r"\bJSON_VALID\(\s*" + simple + r"\s*\)", mask, re.I):
        replacements.append((match.start(), match.end(), f"({match.group(1)} IS JSON)"))
    for match in re.finditer(r"\bJSON_LENGTH\(\s*" + simple + r"\s*\)", mask, re.I):
        replacements.append((match.start(), match.end(), f"H2_JSON_LENGTH({match.group(1)})"))
    for match in re.finditer(r"\bMICROSECOND\(\s*" + simple + r"\s*\)", mask, re.I):
        replacements.append((match.start(), match.end(), f"EXTRACT(MICROSECOND FROM {match.group(1)})"))
    for match in re.finditer(r"\bJSON_TYPE\(\s*" + simple + r"\s*\)", mask, re.I):
        comparison = re.match(r"\s*=\s*'OBJECT'", col[match.end():], re.I)
        if comparison is not None:
            replacements.append((match.start(), match.end() + comparison.end(),
                                 f"({match.group(1)} IS JSON OBJECT)"))
    for first, last, replacement in sorted(replacements, reverse=True):
        col = col[:first] + replacement + col[last:]
    if re.search(r"\bJSON_[A-Za-z_]+\s*\(", _sql_code_mask(col), re.I):
        raise ValueError("Unsupported JSON function in retained H2 DDL: " + col)
    return _h2_session_safe_in(_h2_generated_column(col))


class MigrationProjection(NamedTuple):
    entry: dict
    descriptor: dict


def _policy_require(condition, reason):
    if not condition:
        raise ValueError("Invalid H2 fixture projection: " + reason)


def _json_unique(pairs):
    result = {}
    for key, value in pairs:
        _policy_require(key not in result, "duplicate JSON key " + key)
        result[key] = value
    return result


def _read_policy_json(path):
    return json.loads(path.read_text(), object_pairs_hook=_json_unique)


def _source_path(root, value):
    _policy_require(isinstance(value, str) and value, "relative path required")
    path = pathlib.PurePosixPath(value)
    _policy_require(not path.is_absolute() and ".." not in path.parts, "unsafe relative path")
    resolved = (root / value).resolve()
    _policy_require(root == resolved or root in resolved.parents, "path leaves source root")
    _policy_require(resolved.is_file(), "missing artifact " + value)
    return resolved


def load_projection_policy(src_dir, *, root=None, policy_path=None):
    """Load only the exact producer dataset; temporary snippets gain no exclusions."""
    root = ROOT.resolve() if root is None else pathlib.Path(root).resolve()
    src_dir = pathlib.Path(src_dir).resolve()
    try:
        relative = src_dir.relative_to(root).as_posix()
    except ValueError:
        return {}
    datasets = {
        "backend/shop-app/src/main/resources/db/migration": "PRIMARY",
    }
    if relative not in datasets:
        return {}
    policy_path = root / "backend/scripts/h2-fixture-policy.json" if policy_path is None else pathlib.Path(policy_path)
    policy = _read_policy_json(policy_path)
    _policy_require(isinstance(policy, dict) and set(policy) == {"schemaVersion", "purpose", "entries"},
                    "policy envelope")
    _policy_require(type(policy["schemaVersion"]) is int and policy["schemaVersion"] == 1
                    and policy["purpose"] == "H2_TEST_PROJECTION_V1", "policy version/purpose")
    _policy_require(isinstance(policy["entries"], list), "entries must be a list")
    required = {"migration", "sourceSha256", "descriptor", "descriptorSha256", "datasource", "mode",
                "capability", "guardClass", "absentTables", "retainedStatementHashes"}
    selected = {}
    for entry in policy["entries"]:
        _policy_require(isinstance(entry, dict) and set(entry) == required, "entry fields")
        migration_name = pathlib.PurePosixPath(entry["migration"])
        if migration_name.parent.as_posix() != relative:
            continue
        _policy_require(entry["datasource"] == datasets[relative], "wrong datasource")
        migration = _source_path(root, entry["migration"])
        descriptor_path = _source_path(root, entry["descriptor"])
        _policy_require(migration.parent == src_dir and migration not in selected, "duplicate/mismatched source")
        for field, path in [("sourceSha256", migration), ("descriptorSha256", descriptor_path)]:
            _policy_require(isinstance(entry[field], str) and re.fullmatch(r"[a-f0-9]{64}", entry[field]),
                            "invalid " + field)
            _policy_require(hashlib.sha256(path.read_bytes()).hexdigest() == entry[field], "changed " + field)
        _policy_require(entry["mode"] in {"PROJECT_WITH_NATIVE_TRIGGERS", "NATIVE_OWNER_ABSENT", "NATIVE_OWNER_ABSENT_WITH_COMMON_ALTERS"}, "unknown mode")
        _policy_require(isinstance(entry["capability"], str) and entry["capability"], "missing capability")
        _policy_require(isinstance(entry["guardClass"], str)
                        and re.fullmatch(r"(?:[A-Za-z_]\w*\.)+[A-Za-z_]\w*", entry["guardClass"]), "guard class")
        _policy_require(isinstance(entry["absentTables"], list)
                        and len(set(entry["absentTables"])) == len(entry["absentTables"]), "duplicate table")
        for name in entry["absentTables"]:
            _policy_require(isinstance(name, str) and re.fullmatch(r"[a-z_]\w*", name), "table name")
        _policy_require(isinstance(entry["retainedStatementHashes"], list)
                        and all(isinstance(value, str) and re.fullmatch(r"[a-f0-9]{64}", value)
                                for value in entry["retainedStatementHashes"]), "retained statement hashes")
        descriptor = _read_policy_json(descriptor_path)
        _policy_require(descriptor.get("schemaVersion") == 1, "descriptor version")
        if "migrationSha256" in descriptor:
            _policy_require(descriptor["migrationSha256"] == entry["sourceSha256"], "descriptor source hash")
        if "migrationScript" in descriptor:
            _policy_require(descriptor["migrationScript"] == migration.name, "descriptor source identity")
        version_field = "platformVersion" if entry["datasource"] == "PRIMARY" else "inventoryVersion"
        if version_field in descriptor:
            version = re.fullmatch(r"V(\d+)__.+\.sql", migration.name)
            _policy_require(version is not None and descriptor[version_field] == int(version.group(1)),
                            "descriptor migration version")
        selected[migration] = MigrationProjection(entry, descriptor)
    return selected


def project_migration(path, policies):
    """Validate every declared omission before returning any projected statements."""
    path = pathlib.Path(path).resolve()
    statements = list(sql_statements(path.read_text()))
    projection = policies.get(path)
    if projection is None:
        return statements
    entry, descriptor = projection
    tables = descriptor.get("tables", [descriptor.get("table")])
    _policy_require(isinstance(tables, list) and tables and all(isinstance(table, dict) for table in tables),
                    "descriptor table set")
    names = [table.get("name") for table in tables]
    _policy_require(all(isinstance(name, str) for name in names) and len(set(names)) == len(names),
                    "descriptor table identities")
    hybrid = entry["mode"] == "NATIVE_OWNER_ABSENT_WITH_COMMON_ALTERS"
    absent = entry["mode"] in {"NATIVE_OWNER_ABSENT", "NATIVE_OWNER_ABSENT_WITH_COMMON_ALTERS"}
    common = descriptor.get("commonTables", [])
    if hybrid:
        _policy_require(isinstance(common, list) and {t["name"] for t in common} == {
            "mch_booking_owner", "mch_resource_command", "mch_resource_bucket", "mch_booking_hold_unit"},
            "hybrid common target set")
        _policy_require(descriptor.get("retainedStatementHashes") == entry["retainedStatementHashes"]
                        and entry["retainedStatementHashes"], "hybrid descriptor retained hashes")
    expected_alters = []
    if hybrid:
        for table in common:
            name = table["name"]
            for column in table["addedColumns"]:
                definition = column["name"] + " " + column["type"].upper()
                if column["charset"]:
                    definition += " CHARACTER SET " + column["charset"]
                if column["collation"] and column["collation"] != "OWNER_TENANT":
                    definition += " COLLATE " + column["collation"]
                definition += " NULL" if column["nullable"] else " NOT NULL"
                if column["default"] is not None:
                    definition += " DEFAULT " + column["default"]
                expected_alters.append(f"ALTER TABLE {name} ADD COLUMN {definition}")
            expected_alters.extend(f"ALTER TABLE {name} DROP CHECK {check}" for check in table["droppedChecks"])
            expected_alters.extend(f"ALTER TABLE {name} ADD CONSTRAINT {check} CHECK ({expression})"
                                   for check, expression in table["addedChecks"].items())
            expected_alters.extend(f"ALTER TABLE {name} ADD UNIQUE KEY {key} ({', '.join(columns)})"
                                   for key, columns in table["addedUnique"].items())
    _policy_require(set(entry["absentTables"]) == (set(names) if absent else set()), "table omission set")
    trigger_specs = descriptor.get("triggers")
    _policy_require(isinstance(trigger_specs, list) and trigger_specs, "descriptor trigger set")
    trigger_specs = trigger_specs + descriptor.get("retiredTriggers", [])  # 迁移里仍建、运行期不再核对的
    expected = {trigger["name"]: trigger for trigger in trigger_specs}
    _policy_require(len(expected) == len(trigger_specs), "duplicate descriptor trigger")
    seen_tables = []
    seen_triggers = set()
    kept = []
    for statement in statements:
        trigger = re.fullmatch(
            r"CREATE\s+TRIGGER\s+(\w+)\s+(BEFORE|AFTER)\s+(INSERT|UPDATE|DELETE)\s+ON\s+(\w+)"
            r"\s+FOR\s+EACH\s+ROW\s+(.*)", statement, re.I | re.S)
        if trigger is not None:
            name, timing, event, table, body = trigger.groups()
            _policy_require(name in expected and name not in seen_triggers, "unlisted/duplicate trigger " + name)
            spec = expected[name]
            _policy_require(table == spec["table"] and timing.upper() == spec["timing"]
                            and event.upper() == spec["event"] and body.strip() == spec["body"].strip(),
                            "changed trigger definition " + name)
            seen_triggers.add(name)
            continue
        create = re.match(r"CREATE\s+TABLE(?:\s+IF\s+NOT\s+EXISTS)?\s+(\w+)\s*\(", statement, re.I)
        if create is not None:
            _policy_require(create.group(1) in names, "undeclared table")
            seen_tables.append(create.group(1))
            if not absent:
                kept.append(statement)
            continue
        if hybrid:
            _policy_require(len(kept) < len(expected_alters) and statement == expected_alters[len(kept)],
                            "unknown or changed hybrid common statement")
            kept.append(statement)
            continue
        _policy_require(not absent, "non-CREATE statement in native-owner migration")
        _policy_require(any(re.match(r"INSERT(?:\s+IGNORE)?\s+INTO\s+" + re.escape(name) + r"\b",
                                     statement, re.I) for name in names), "unlisted projected statement")
        kept.append(statement)
    _policy_require(len(seen_tables) == len(names) and set(seen_tables) == set(names), "incomplete table set")
    _policy_require(seen_triggers == set(expected), "incomplete trigger set")
    hashes = [hashlib.sha256(statement.encode()).hexdigest() for statement in kept]
    _policy_require(hashes == entry["retainedStatementHashes"], "changed retained statements")
    return kept


def _print_schema():
    path = pathlib.Path(__file__).with_name("sync-print-test-schema.py")
    spec = importlib.util.spec_from_file_location("sync_print_test_schema", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    # 可选的输出路径：**先生成到别处比对、确认无误再覆盖**。
    # 这个口子是有来由的：这份产物一度与生成器分叉了很久（生成器根本跑不通，
    # 文件其实在手工维护），而发现分叉的唯一办法就是先生成一份出来 diff ——
    # 直接覆盖的话，分叉会被自己的产物盖掉，再也看不出差在哪。
    out_path = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else OUT
    src_dir = pathlib.Path(sys.argv[2]).resolve() if len(sys.argv) > 2 else MIGRATION_DIR

    tables = {}   # name -> list[str] 列/约束定义，保持顺序
    order = []
    seeds = []    # INSERT 种子数据，原样保留
    altered = set()  # 被 ALTER 加过列的表 —— 只有它们的种子要钉列名
    renames = {}  # 旧表名 -> 新表名（ALTER ... RENAME TO）。种子里的旧名要按它回填

    policies = load_projection_policy(src_dir)
    consumed = set()

    # **按版本号数字排序**，不是字典序。字典序把 V15 排在 V2 前面，
    # 于是 V15 的 ALTER 在建表之前重放 —— alter_table() 里 tables.get() 拿到 None
    # 就直接 return，**不报错、不提示**，产出一份缺列的 schema。
    # 缺的列只有等某个测试恰好用到它才会暴露，而多数测试用不到。
    for f in sorted(src_dir.glob("V*.sql"),
                    key=lambda p: int(re.match(r"V(\d+)", p.name).group(1))):
        if f.resolve() in policies:
            replay_statements(project_migration(f, policies), tables, order, seeds, renames, altered)
            consumed.add(f.resolve())
        else:
            replay(f.read_text(), tables, order, seeds, renames, altered)
    _policy_require(consumed == set(policies), "unused declared projection")
    # 只在默认源目录时接上 db/pay、db/secret 与 db/invoice：传了第二个参数（拿别的目录做对照）就只重放那一个目录
    extras = [d for d in (PAY_MIGRATION_DIR, SECRET_MIGRATION_DIR, INVOICE_MIGRATION_DIR) if len(sys.argv) <= 2 and d.is_dir()]
    for extra in extras:
        for f in sorted(extra.glob("V*.sql"),
                        key=lambda p: int(re.match(r"V(\d+)", p.name).group(1))):
            replay(f.read_text(), tables, order, seeds, renames, altered)

    # 分拣调度已读交易设计表。建库和种子同时切换，重放时旧表不会再生。
    if src_dir == MIGRATION_DIR and "ful_batch" in tables:
        replay("ALTER TABLE ful_batch RENAME TO cmt_arrival_batch;", tables, order, seeds, renames, altered)

    # MySQL scopes index names to a table; H2 scopes named constraints to the schema.
    # Rename only collisions in the generated fixture, preserving production migrations.
    constraint_names = {}
    for cols in tables.values():
        for col in cols:
            match = re.match(r"\s*CONSTRAINT\s+(\w+)\b", col, re.I)
            if match:
                key = match.group(1).lower()
                constraint_names[key] = constraint_names.get(key, 0) + 1
    # 头部说清这份是从哪几个目录重放的：进销存那份只有它自己的 db/inventory，不能写成「再接 db/pay」
    out = [HEADER.replace("{source}", "db/migration/V*.sql、再接 " + "、".join(
        d.relative_to(ROOT).as_posix().split("resources/")[-1] + "/V*.sql" for d in extras) if extras
                          else src_dir.as_posix().split("resources/")[-1] + "/V*.sql")]
    if src_dir == MIGRATION_DIR:
        out.append('CREATE ALIAS IF NOT EXISTS SHA2 FOR "ai.neargo.shop.support.H2HashFunctions.sha2";\n\n')
    if any(re.search(r"\bH2_JSON_LENGTH\s*\(", _sql_code_mask(col), re.I)
           for cols in tables.values() for col in cols):
        out.append('CREATE ALIAS IF NOT EXISTS H2_JSON_LENGTH FOR "ai.neargo.shop.support.H2JsonFunctions.length";\n\n')
    for policy in policies.values():
        entry = policy.entry
        if entry["mode"] == "NATIVE_OWNER_ABSENT_WITH_COMMON_ALTERS":
            out.append("-- Native capability unavailable; common contract retained: " + entry["migration"]
                       + " | source=" + entry["sourceSha256"] + " | descriptor=" + entry["descriptorSha256"]
                       + " | retained=" + ",".join(entry["retainedStatementHashes"]) + "\n")
        elif entry["mode"] == "NATIVE_OWNER_ABSENT":
            out.append("-- Native capability absent: " + entry["migration"] + " | "
                       + ",".join(entry["absentTables"]) + "\n")
        else:
            out.append("-- Native trigger projection: " + entry["migration"] + " | "
                       + ",".join(trigger["name"] for trigger in policy.descriptor["triggers"]
                                  + policy.descriptor.get("retiredTriggers", [])) + "\n")
    for name in order:
        cols = []
        for col in tables[name]:
            match = re.match(r"(\s*CONSTRAINT\s+)(\w+)\b", col, re.I)
            if match and constraint_names[match.group(2).lower()] > 1:
                col = col[:match.start(2)] + name + "_" + col[match.start(2):]
            cols.append(_trim_sql_line_ends(_h2_type(col)))
        out.append(f"CREATE TABLE IF NOT EXISTS {name}\n(\n"
                   + ",\n".join(cols) + "\n);\n")
    if seeds:
        # 种子里的旧表名回填成改名后的新名（见 alter_table 里 RENAME TO 那段）
        fixed = []
        for table, snap, stmt in seeds:
            if table in altered:
                cols = _column_names(snap)
                if cols:
                    stmt = re.sub(r"^(INSERT\s+INTO\s+\w+)\s+VALUES\b",
                                  lambda mm: f"{mm.group(1)} ({', '.join(cols)}) VALUES",
                                  stmt, count=1, flags=re.S | re.I)
            # V27 seeds a natural-key MICRO row; V270 renames it. Replaying V27 would
            # recreate MICRO beside NATURAL_PERSON and V270 would collide on its unique key.
            # Emit the final natural key for that historical constant seed.
            if re.match(r"^INSERT\s+INTO\s+mch_admission_policy\b",stmt,re.I):
                stmt=stmt.replace("'MICRO'", "'NATURAL_PERSON'")
            stmt = stmt + ";"
            for old, new in renames.items():
                stmt = re.sub(rf"\b{re.escape(old)}\b", new, stmt)
            # **种子一律写成 INSERT IGNORE** —— 这是这份产物幂等的唯一来源，见 HEADER。
            # H2 2.4 在 MODE=MySQL 下认这个关键字（实测：重复插入 update count=0，
            # 且**保留原值不覆盖**，所以测试中途改过的数据不会被重放冲掉）。
            stmt = re.sub(r"^INSERT\s+INTO\b", "INSERT IGNORE INTO", stmt, count=1, flags=re.I)
            fixed.append(_trim_sql_line_ends(stmt))
        out.append("-- 种子数据\n" + "\n".join(fixed) + "\n")
    sql = "\n".join(out)
    if len(sys.argv) <= 2:
        # 打印表以设计 DDL 为准，不是迁移重放的旧结构。放在生成器里做：曾经是要人记得再跑一步，
        # 漏跑就把旧打印表写回来、丢掉 file_export / job_cursor，已付款订单的用例全红。
        sql = _print_schema().apply(sql)
    out_path.write_text(sql)
    try:
        shown = out_path.relative_to(ROOT)
    except ValueError:
        shown = out_path
    count = len(re.findall(r"^CREATE TABLE IF NOT EXISTS ", sql, re.M))
    print(f"wrote {shown}: {count} tables, {len(seeds)} seeds")
    return 0


def strip_comments(sql):
    """Remove SQL comments without altering quoted bytes or joining SQL tokens.

    Native executable comments need an explicit dialect policy; treating them as
    ordinary comments could silently discard schema or seed changes.
    """
    out = []
    quote = None
    quote_start = 0
    i = 0
    while i < len(sql):
        char = sql[i]
        if quote is not None:
            out.append(char)
            if char == "\\" and i + 1 < len(sql):
                out.append(sql[i + 1])
                i += 2
                continue
            if char == quote:
                if i + 1 < len(sql) and sql[i + 1] == quote:
                    out.append(sql[i + 1])
                    i += 2
                    continue
                quote = None
            i += 1
            continue
        if char in "'\"`":
            quote = char
            quote_start = i
            out.append(char)
            i += 1
            continue
        dash_comment = sql.startswith("--", i) and (
            i + 2 == len(sql) or sql[i + 2].isspace()
        )
        if dash_comment or char == "#":
            end = sql.find("\n", i)
            if end < 0:
                end = len(sql)
            out.append(" " * (end - i))
            i = end
            continue
        if sql.startswith("/*", i):
            if sql.startswith("/*!", i):
                raise ValueError("Executable MySQL comments need an explicit native fixture policy")
            end = sql.find("*/", i + 2)
            if end < 0:
                line = sql.count("\n", 0, i) + 1
                raise ValueError(f"Unterminated SQL block comment at line {line}")
            comment = sql[i:end + 2]
            out.append("".join(char if char in "\r\n" else " " for char in comment))
            i = end + 2
            continue
        out.append(char)
        i += 1
    if quote is not None:
        line = sql.count("\n", 0, quote_start) + 1
        raise ValueError(f"Unterminated SQL quoted value or identifier at line {line}")
    return "".join(out)


def sql_statements(sql):
    """Yield complete client-delimited SQL, preserving literal and trigger bodies.

    DELIMITER is a client directive, not a SQL statement. A compound statement
    reaches replay as one item; unsupported native semantics still fail there.
    """
    text = strip_comments(sql)
    delimiter = ";"
    quote = None
    pending = []
    for line_number, line in enumerate(text.splitlines(keepends=True), 1):
        if quote is None and re.match(r"(?i:DELIMITER)\b", line.lstrip()):
            directive = re.fullmatch(r"(?i:DELIMITER)[ \t]+(\S+)", line.strip())
            if directive is None or "".join(pending).strip():
                raise ValueError(f"Invalid DELIMITER directive at line {line_number}")
            candidate = directive.group(1)
            if len(candidate) > 16 or any(char in "'\"`#\\" for char in candidate):
                raise ValueError(f"Unsupported DELIMITER token at line {line_number}")
            delimiter = candidate
            pending.clear()
            continue
        i = 0
        while i < len(line):
            char = line[i]
            if quote is None and line.startswith(delimiter, i):
                statement = "".join(pending).strip()
                if statement:
                    yield statement
                pending.clear()
                i += len(delimiter)
                continue
            pending.append(char)
            if quote is not None:
                if char == "\\" and i + 1 < len(line):
                    pending.append(line[i + 1])
                    i += 2
                    continue
                if char == quote:
                    if i + 1 < len(line) and line[i + 1] == quote:
                        pending.append(line[i + 1])
                        i += 2
                        continue
                    quote = None
            elif char in "'\"`":
                quote = char
            i += 1
    remaining = "".join(pending).strip()
    if quote is not None:
        raise ValueError("Unterminated SQL quoted value or identifier")
    if remaining:
        if delimiter != ";":
            raise ValueError("Unterminated custom-delimited SQL statement")
        yield remaining


def _column_names(cols):
    """建表体里挑出真正的列名（跳过 PRIMARY KEY / CONSTRAINT 那几行）。"""
    out = []
    for line in cols:
        t = line.strip()
        if re.match(r"^(PRIMARY KEY|CONSTRAINT|UNIQUE|KEY|INDEX)\b", t, re.I):
            continue
        m = re.match(r"^(\w+)\s", t)
        if m:
            out.append(m.group(1))
    return out


def _snapshot(stmt, tables):
    """把这条种子和它**此刻**的列快照绑在一起，等重放完再决定要不要钉列名。

    <b>不能在收集时就决定</b>：V2 的种子先落，而给这张表加列的 ALTER 在 V274 ——
    收集那一刻还不知道它将来会被加列。也不能用最终列去钉：那时的值只有旧列那么多。
    """
    m = re.match(r"^(INSERT\s+INTO\s+(\w+))\s+VALUES\b", stmt, re.S | re.I)
    return (m.group(2) if m else None, list(tables.get(m.group(2), [])) if m else [], stmt)


def _pin_columns(stmt, tables, altered):
    """把 `INSERT INTO t VALUES (...)` 补成 `INSERT INTO t (col, ...) VALUES (...)`。

    **为什么必须补**：种子是按原样收集、最后统一重放的，而它们跑在**最终**表结构上。
    只要有一条 ALTER 给这张表加过列，位置式 INSERT 的列数就对不上，
    H2 直接报 `Column count does not match` —— 而真跑时的症状是
    「Spring 上下文起不来」，报错指向一个毫不相干的 Controller。
    2026-08-30 V274 给 sys_pay_channel 加两列时撞上，这是这个脚本的第三个盲点。

    补的是**这一刻**的列（重放到这条 INSERT 时的表结构），不是最终列 ——
    补最终列同样对不上，因为那时的值只有旧列那么多。
    """
    m = re.match(r"^(INSERT\s+INTO\s+(\w+))\s+VALUES\b(.*)$", stmt, re.S | re.I)
    if not m:
        return stmt
    head, table, rest = m.group(1), m.group(2), m.group(3)
    # **只动被 ALTER 加过列的表。** 全量改写会把每一条种子的形状都换掉，
    # 而有测试是按位置解析这些种子的（channel-subject-code 就读 sys_legal_form）——
    # 一次「更整齐」的改写让一条毫不相干的守卫红了。改窄到真正需要的那几张表。
    if table not in altered:
        return stmt
    cols = _column_names(tables.get(table, []))
    if not cols:
        return stmt
    return f"{head} ({', '.join(cols)}) VALUES{rest}"


# Known platform migrations replace unnamed checks by looking up generated names.
# Match their complete five-statement blocks; unknown or modified dynamic SQL still fails.
_KNOWN_DYNAMIC_CHECKS = [
    ('SET @sv_offline_constraint', """SET @sv_offline_constraint = (
    SELECT tc.CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON cc.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME=tc.CONSTRAINT_NAME
    WHERE tc.CONSTRAINT_SCHEMA=DATABASE() AND tc.TABLE_NAME='sv_recharge'
      AND cc.CHECK_CLAUSE LIKE '%collection_method%' LIMIT 1
);
SET @sv_offline_drop = IF(@sv_offline_constraint IS NULL,'SELECT 1',
    CONCAT('ALTER TABLE sv_recharge DROP ',IF(LOCATE('MariaDB',VERSION())>0,'CONSTRAINT','CHECK'),' `',REPLACE(@sv_offline_constraint,'`','``'),'`'));
PREPARE sv_offline_stmt FROM @sv_offline_drop;
EXECUTE sv_offline_stmt;
DEALLOCATE PREPARE sv_offline_stmt;""", 'sv_recharge', ('collection_method',)),
    ('SET @sv_selection_constraint', """SET @sv_selection_constraint = (
 SELECT tc.CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS tc
 JOIN information_schema.CHECK_CONSTRAINTS cc ON cc.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME=tc.CONSTRAINT_NAME
 WHERE tc.CONSTRAINT_SCHEMA=DATABASE() AND tc.TABLE_NAME='mbr_identity_ticket'
 AND cc.CHECK_CLAUSE LIKE '%purpose%' AND cc.CHECK_CLAUSE LIKE '%source_ticket_hash%' LIMIT 1
);
SET @sv_selection_drop=IF(@sv_selection_constraint IS NULL,'SELECT 1',CONCAT('ALTER TABLE mbr_identity_ticket DROP ',IF(LOCATE('MariaDB',VERSION())>0,'CONSTRAINT','CHECK'),' `',REPLACE(@sv_selection_constraint,'`','``'),'`'));
PREPARE sv_selection_stmt FROM @sv_selection_drop;
EXECUTE sv_selection_stmt;
DEALLOCATE PREPARE sv_selection_stmt;""", 'mbr_identity_ticket', ('purpose', 'source_ticket_hash')),
 ]


# V550 has no IF-NULL fallback: the metadata lookup must resolve exactly one
# existing check. Keep its reviewed dynamic SQL and variable cleanup together;
# other SET/PREPARE statements must still reach the fail-closed replay branch.
_RELEASE_SOURCE_DROP = """SET @sv_release_check = (SELECT tc.CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS tc JOIN information_schema.CHECK_CONSTRAINTS cc ON cc.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME=tc.CONSTRAINT_NAME WHERE tc.CONSTRAINT_SCHEMA=DATABASE() AND tc.TABLE_NAME='sv_release' AND tc.CONSTRAINT_TYPE='CHECK' AND cc.CHECK_CLAUSE LIKE '%source_kind%' LIMIT 1);
SET @sv_release_sql = CONCAT('ALTER TABLE sv_release DROP CHECK `',REPLACE(@sv_release_check,'`','``'),'`');
PREPARE sv_release_statement FROM @sv_release_sql;
EXECUTE sv_release_statement;
DEALLOCATE PREPARE sv_release_statement;"""


def release_source_drop(sql, tables):
    trigger = 'SET @sv_release_check'
    offset = sql.find(trigger)
    if offset < 0:
        return sql
    parts = sql[offset:].split(';', 5)
    cleanup = re.search(
        r"\s*SET @sv_release_check = NULL;\s*SET @sv_release_sql = NULL;\s*$",
        parts[5] if len(parts) == 6 else '')
    if (len(parts) != 6
            or ' '.join((';'.join(parts[:5]) + ';').split()) != ' '.join(_RELEASE_SOURCE_DROP.split())
            or cleanup is None):
        raise SystemExit('Unknown release source constraint migration; refusing to discard SQL')
    columns = tables.get('sv_release', [])
    matches = [column for column in columns if (
        re.search(r"\bCHECK\s*\(", column, re.I)
        and re.search(r"\bsource_kind\b", column, re.I))]
    if len(matches) != 1:
        raise SystemExit('Release source constraint migration requires exactly one sv_release source_kind CHECK')
    columns.remove(matches[0])
    # The replacement ALTER and all preceding additive DDL are replayed normally.
    # Only the validated dynamic block and its two session-variable resets vanish.
    return sql[:offset] + parts[5][:cleanup.start()]


def offline_receipt_drop(sql, tables):
    clean = strip_comments(sql).strip()
    for trigger, expected, table, fields in _KNOWN_DYNAMIC_CHECKS:
        offset = clean.find(trigger)
        if offset < 0:
            continue
        parts = clean[offset:].split(";", 5)
        if len(parts) != 6 or " ".join((";".join(parts[:5]) + ";").split()) != " ".join(expected.split()):
            raise SystemExit("Unknown dynamic constraint migration; refusing to discard SQL")
        columns = tables.get(table)
        if columns is None:
            raise SystemExit("Dynamic constraint migration requires " + table)
        columns[:] = [column for column in columns if not (
            re.search(r"\bCHECK\s*\(", column, re.I)
            and all(re.search(rf"\b{field}\b", column, re.I) for field in fields))]
        clean = clean[:offset] + parts[5]
    return release_source_drop(clean, tables)


def _h2_constant_json_append(stmt: str) -> str:
    """Replay constant permission-array appends using H2 string operations.

    Exact quoted-token membership preserves migration idempotency. Only the
    restricted permission-code alphabet is translated; arbitrary JSON is not.
    """
    append = re.compile(r"JSON_ARRAY_APPEND\(\s*(\w+)\s*,\s*'\$'\s*,\s*'([a-z:-]+)'\s*\)", re.I)
    def replace(match):
        column, permission = match.groups()
        return (f"CONCAT(LEFT(TRIM({column}),CHAR_LENGTH(TRIM({column}))-1),"
                f"CASE WHEN TRIM({column})='[]' THEN '' ELSE ',' END,'\"{permission}\"]')")
    stmt = append.sub(replace, stmt)
    # 去掉一个码：JSON_REMOVE(col, JSON_UNQUOTE(JSON_SEARCH(col,'one','code'))) → 按带引号的整码做字符串删除
    remove = re.compile(r"JSON_REMOVE\(\s*(\w+)\s*,\s*JSON_UNQUOTE\(\s*JSON_SEARCH\(\s*\1\s*,\s*'one'\s*,\s*'([a-z:-]+)'\s*\)\s*\)\s*\)", re.I)
    stmt = remove.sub(lambda m: (f"REPLACE(REPLACE(REPLACE({m.group(1)},'\"{m.group(2)}\",',''),"
                                 f"',\"{m.group(2)}\"',''),'\"{m.group(2)}\"','')"), stmt)
    membership = re.compile(r"JSON_CONTAINS\(\s*(\w+)\s*,\s*JSON_QUOTE\(\s*'([a-z:-]+)'\s*\)\s*\)\s*=\s*([01])", re.I)
    return membership.sub(lambda m: f"LOCATE('\"{m.group(2)}\"',{m.group(1)}){'=0' if m.group(3) == '0' else '>0'}", stmt)


def split_statements(sql):
    """Split terminators outside SQL string/identifier literals; never discard unknown SQL."""
    parts, start, quote, i = [], 0, None, 0
    while i < len(sql):
        ch = sql[i]
        if quote:
            if ch == "\\":
                i += 2
                continue
            if ch == quote:
                if i + 1 < len(sql) and sql[i + 1] == quote:
                    i += 2
                    continue
                quote = None
        elif ch in ("'", '"', '`'):
            quote = ch
        elif ch == ';':
            if sql[start:i].strip():
                parts.append(sql[start:i].strip())
            start = i + 1
        i += 1
    if quote:
        raise SystemExit("Unterminated SQL literal; refusing partial schema replay")
    if sql[start:].strip():
        parts.append(sql[start:].strip())
    return parts


# ── 改种子授权的已知语句（按归一化文本的 sha256 精确匹配）──────────────────────
#
# V655 把三张经营范围菜单的授权从「旧菜单码」迁到「真实端点读码」：先给持旧码的角色补
# ACT__SYSTEM_PARAM_READ，再撤掉不持有新读码的角色的菜单授权，最后按新读码补授权。
# 它读的 sys_role_point / sys_function_point 在 H2 里**就是种子**，跳过它的后果是
# H2 上技术运维仍持行业菜单、超管缺 ACT__SYSTEM_PARAM_READ —— OpsPermConfigFlowTest 两条红。
#
# 两条 INSERT IGNORE … SELECT … JOIN 原样重放（H2 MODE=MySQL 认得）；
# MySQL 多表 DELETE H2 不认，换成语义相同的单表 DELETE … NOT EXISTS。
# 原文一改哈希就对不上 → 落回下面的通用分支：多表 DELETE 直接红，不会被悄悄跳过。
_V655_MENUS = "('OPS_SYSTEM__TAB_INDUSTRY','OPS_SYSTEM__TAB_SCOPE','OPS_SYSTEM__TAB_AUTHCODE')"
_KNOWN_GRANT_REWRITES = {
    "8234041f857112d4a49132bb8ab81f6fa7843ab8c7ed118ff16a042112409cee": None,
    "6236ba57bd94ce09487e63e2ac96fbb84640e3370ad6554da71eab4883a0188f": f"""DELETE FROM sys_role_point WHERE point_code IN {_V655_MENUS}
  AND role_code<>'SUPER_ADMIN'
  AND NOT EXISTS (SELECT 1 FROM sys_role_point g JOIN sys_function_point p ON p.point_code=g.point_code
                  WHERE p.point_code NOT IN {_V655_MENUS}
                    AND g.role_code=sys_role_point.role_code AND g.end_code=sys_role_point.end_code
                    AND p.perm_code=CASE WHEN sys_role_point.point_code='OPS_SYSTEM__TAB_AUTHCODE'
                                         THEN 'product:category:read' ELSE 'system:industry:read' END)""",
    "a3809a114f6736c13163f91d9a8cfdf84680fe03b3ae11afa7026f5b8458c65c": None,
}


def _known_grant_rewrite(stmt):
    """None = 不认识；否则返回要作为种子重放的语句（值为 None 表示原样重放）。"""
    key = hashlib.sha256(re.sub(r"\s+", " ", stmt.strip()).encode()).hexdigest()
    if key not in _KNOWN_GRANT_REWRITES:
        return None
    return _KNOWN_GRANT_REWRITES[key] or stmt


def replay(sql, tables, order, seeds, renames, altered):
    sql = offline_receipt_drop(sql, tables)
    replay_statements(sql_statements(sql), tables, order, seeds, renames, altered)


def _h2_permission_seed(stmt):
    """Keep derived permission grants/revocations; both tables are generated seeds.

    Restrict this projection to sys_role_point/sys_function_point joins. Other
    joined DML may read historical business columns and remains a backfill.
    """
    refs = set(re.findall(r"\b(?:FROM|JOIN)\s+([A-Za-z_]\w*)", _sql_code_mask(stmt), re.I))
    if not refs or not refs <= {"sys_role_point", "sys_function_point"}:
        return None
    delete = re.match(r"DELETE\s+(\w+)\s+FROM\s+sys_role_point\s+(\w+)\s+(?=JOIN\b)", stmt, re.I)
    if delete and delete.group(1) == delete.group(2):
        # The primary key selects precisely the original single DELETE target.
        return ("DELETE FROM sys_role_point WHERE id IN (SELECT " + delete.group(1)
                + ".id FROM sys_role_point " + delete.group(2) + " " + stmt[delete.end():] + ")")
    if re.match(r"INSERT\s+IGNORE\s+INTO\s+sys_role_point\s*\([^)]*\)\s*SELECT\s+DISTINCT\b", stmt, re.I | re.S):
        return re.sub(r"^INSERT\s+IGNORE\s+INTO", "INSERT INTO", stmt, flags=re.I)
    return None


def replay_statements(statements, tables, order, seeds, renames, altered):
    # Temporary migration work tables have no rows or schema in the final H2 database.
    temporary_tables = set()
    for stmt in statements:
        if not stmt:
            continue
        stmt = _h2_constant_json_append(stmt)
        low = stmt.lower()
        known = _known_grant_rewrite(stmt)
        if known is not None:
            seeds.append((None, [], known))
        elif (target := re.match(r"delete\s+(\w+)\s+from\s+(\w+)\s+\1\s+join\b", low)) and target[2] in temporary_tables:
            continue
        elif re.match(r"delete\s+\w+\s+from\b", low):
            raise SystemExit("✗ MySQL 多表 DELETE H2 重放不了；改的若是种子，请在 _KNOWN_GRANT_REWRITES 登记等价写法：\n  " + stmt[:200])
        elif low.startswith("create table"):
            create_table(stmt, tables, order)
        elif low.startswith("alter table"):
            alter_table(stmt, tables, order, renames, altered)
        elif low.startswith("create unique index"):
            create_unique_index(stmt, tables)
        elif low.startswith("drop table"):
            drop_table(stmt, tables, order, seeds)
        elif (low.startswith("update sys_api_action_rule set selector='all'")
              and "updated_by='v764'" in low and "pattern='/biz/store/snapshots/members'" in low):
            # V764 把 V763 的会员快照规则改为组合鉴权。子查询只读取已生成的资源种子。
            seeds.append((None, [], stmt))
        elif (low.startswith("delete from sys_api_action_rule")
              and "created_by='sys:v763'" in low and "pattern='/biz/store/snapshots/members'" in low):
            # 与上一条成对：重放时 V763 会把单码规则再补一遍，先清掉它，V764 的改写才不撞唯一键。
            seeds.append((None, [], stmt))
        elif (permission_seed := _h2_permission_seed(stmt)) is not None:
            seeds.append((None, [], permission_seed))
        elif low.startswith("update ") or low.startswith("delete from"):
            # UPDATE / DELETE 有**两种**，处理方式相反，判据是「有没有 JOIN / SELECT」：
            #
            # 1. **改种子行的**（单表、常量条件）—— 必须重放。
            #    这里原先一律 `pass`，理由是「作用于生产存量数据，H2 测试库是空的」。
            #    那个理由对业务数据成立，对**主数据**不成立：V22 用 UPDATE 停用行业与
            #    授权码，改的正是 V2/V5 用 INSERT 灌进来的种子行，而那些种子就在
            #    这份产物里。跳过的后果是 H2 上七个行业全启用而真库只剩两个 ——
            #    「一期只能选两个行业」那条用例永远失败，且看起来像校验没写对。
            #
            # 2. **回填存量业务数据的**（带 JOIN 或子查询）—— 不能重放，
            #    与 INSERT ... SELECT 同一个理由，外加一条更硬的：它们是 MySQL 方言。
            #    V16 那条 `UPDATE cmt_pickup_point p JOIN mch_store s ...` 在 H2 上
            #    直接语法错（H2 的 UPDATE 不接 JOIN），整个 schema 加载失败。
            #    而它要搬的是存量自提点的归属，H2 测试库里一行都没有 —— 搬无可搬。
            if re.search(r"\b(join|select)\b", low):
                pass
            elif re.fullmatch(r"update (\w+) set (\w+)\s*=\s*(?!null\b)[a-z_]\w* where \2 is null", low.strip().rstrip(";")):
                # 新列照抄旧列（如 `SET customer_no=user_no WHERE customer_no IS NULL`）也是回填存量数据：
                # 建库时表是空的，搬无可搬；而旧列后来会被删掉，重放时就停在这一句。
                pass
            elif re.search(r"\bJSON_[A-Za-z_]+\s*\(", _sql_code_mask(stmt), re.I):
                # JSON writes to an empty business owner are historical backfills,
                # not replayable seeds. Never silently discard a seeded-table write.
                target = re.match(r"UPDATE\s+(\w+)\b", stmt, re.I)
                if target and not any(re.match(r"INSERT\s+INTO\s+" + re.escape(target.group(1))
                                               + r"\b", seed, re.I) for _, _, seed in seeds):
                    continue
                raise ValueError("Unsupported JSON mutation of retained H2 seed data: " + stmt)
            else:
                seeds.append(_snapshot(stmt, tables))
        elif low.startswith("insert ignore into"):
            # `INSERT IGNORE` 是可重入写法（V72/V74 用它灌权限点与授权）。
            # 这里先归一成普通 INSERT，**输出时再统一加回 IGNORE**（见下方写文件那段）——
            # 所有种子走同一条路，不必区分源迁移用的是哪种写法。
            #
            # ⚠️ 这里原本写着「H2 不认这个 MySQL 关键字」，**2026-09-29 实测证伪**：
            # H2 2.4.240 + MODE=MySQL 认得，且重复插入时 update count=0、保留原值。
            stmt_h2 = re.sub(r"^INSERT\s+IGNORE\s+INTO", "INSERT INTO", stmt, flags=re.I)
            if re.search(r"\bselect\b", low):
                pass
            else:
                seeds.append(_snapshot(stmt_h2, tables))
        elif low.startswith("insert into"):
            # 用正则而不是 `" select " in low`：回填语句里 SELECT 常常另起一行，
            # 而 low 是原样文本 —— 子串判断会漏掉带换行的写法，然后把回填当种子抄进测试库
            if re.search(r"\bfrom\s+dual\b", low):
                # **`INSERT … SELECT … FROM DUAL WHERE NOT EXISTS (…)` 是可重入的种子，
                # 不是回填。** 数据源是常量（DUAL），不读任何存量表 ——
                # V74 用这个写法灌权限点授权，跳过它的后果是：H2 上 SUPER_ADMIN
                # 只有 82 个功能点而代码期望 104，OpsPermConfigFlowTest 直接红，
                # 而报错看起来像「权限配置写错了」，与生成器毫无关系。
                # H2 跑在 MODE=MySQL 下，认识 FROM DUAL。
                seeds.append((None, [], stmt))
            elif _reads_only(low, stmt):
                # **常量派生表也是种子**，与上面 FROM DUAL 同一条理由 ——
                # 数据源是 `FROM (SELECT … UNION ALL …) t`，不读任何存量表；
                # 末尾的 `WHERE NOT EXISTS (SELECT 1 FROM 自己)` 只是可重入判据。
                #
                # 不认它的后果**已经发生过**：V156 那批「场景×通道」种子被当成回填跳掉，
                # 于是有人把整段 H2 等价物**手工抄进产物**（产物开头明明写着「勿手改」）。
                # 下一个人重新生成 → 手抄的那段被冲掉 → 站内信照发、微信订阅消息一条不出，
                # 而报错是 `Expected size: 1 but was: 0`，和 schema 看不出任何关系。
                #
                # 判据用「除目标表外不读任何表」，不用「长得像不像」：
                # 回填语句一定要读别的表（那才是它存在的意义），种子一定不读。
                seeds.append((None, [], stmt))
            elif _is_reentrant_seed(low):
                # **可重入的派生授权也是种子** —— 判据与理由见 _is_reentrant_seed。
                # 它读了第三张表，但那张表是同一个迁移刚灌好的，且这里按一串写死的
                # 编码去捞行；数据源仍然是常量。丢掉它 = 权限点静默少几个。
                seeds.append((None, [], stmt))
            elif re.search(r"\bselect\b", low):
                # **INSERT ... SELECT 是数据回填，不是种子。**
                #
                # 回填读的是**中间态的表结构** —— V42 的回填从 usr_merchant.address
                # 取值，而同一个迁移随后就把那一列删了。重放到最终 schema 上必然报
                # 「列不存在」，而报错指向的是一个毫不相干的 Controller（上下文起不来）。
                #
                # 何况它的目的是搬运存量数据，而 H2 测试库本来就是空的 —— 搬无可搬。
                pass
            else:
                # 种子数据：H2 建表脚本里保留，测试要用到（如端×品类可售规则的 25 行）
                seeds.append(_snapshot(stmt, tables))
        elif low in ("start transaction", "commit"):
            # 存量回填事务的边界不属于 H2 最终结构。
            pass
        elif low.startswith("create temporary table") or low.startswith("drop temporary table"):
            temp = re.match(r"(create|drop) temporary table (\w+)", low)
            if temp and temp[1] == "create":
                temporary_tables.add(temp[2])
            elif temp:
                temporary_tables.discard(temp[2])
            # **临时表是迁移过程中的草稿纸，不是结构的一部分。**
            #
            # V72 用 `CREATE TEMPORARY TABLE tmp_rp_identity AS SELECT …` 把「清空重建
            # 之前的自定义角色授权」暂存下来，重建完再 `INSERT … SELECT … FROM tmp_…`
            # 搬回去 —— 与 INSERT ... SELECT 是同一件事：**搬运存量数据**。
            # H2 测试库本来就是空的，搬无可搬；而它的建表体是一条 MySQL 方言的
            # 多表 JOIN 查询，重放到 H2 上只会语法错。
            #
            # 之前这里没有这一支，V72 一进来整个生成器就 SystemExit ——
            # 报错说「不认识的语句」，而真正该说的是「这类语句本来就不该进 schema」。
            pass
        elif low.startswith("create index"):
            # 普通索引 H2 测试用不上
            pass
        elif low.startswith("drop index"):
            # 普通索引忽略即可 —— 但**唯一约束不行**。
            #
            # 这里原本一律 pass，注释写着「约束由 CREATE UNIQUE INDEX 重建」。
            # 那句话只说对了一半：新的确实会被重建，而<b>旧的没有被删掉</b>。
            # 于是 `DROP INDEX uk_x ON t` + `CREATE UNIQUE INDEX uk_x ON t (…)`
            # 这组「改一道唯一键」的标准写法，产出的是**两条同名 CONSTRAINT**，
            # H2 建表当场报错 —— 而错误信息指向的是某个毫不相干的测试类。
            #
            # 2026-09-02 给批次唯一键加币种时撞上。
            di = re.match(r"DROP INDEX\s+(\w+)\s+ON\s+(\w+)", stmt, re.I)
            if di:
                idx, tbl = di.group(1), di.group(2)
                cols = tables.get(tbl)
                if cols is not None:
                    cols[:] = [c for c in cols
                               if not re.match(rf"^\s*CONSTRAINT\s+{idx}\b", c, re.I)]
        elif re.fullmatch(r"select\s+[\d'\"][^;]*", low) and not re.search(r"\bfrom\b", low):
            # **只为占位的空查询**（`SELECT 1;`）。
            #
            # V318 是一条纯注记迁移：它一个字节的结构都不改，存在只是为了给 V315
            # 留一句「已应用的迁移是冻结的」——而 Flyway 要求文件里得有条能跑的语句，
            # 于是 body 是 `SELECT 1;`。
            #
            # **判据刻意收得很紧**：不带 FROM，且选的是字面量。
            # 一律按前缀 `select` 跳过的话，`INSERT ... SELECT` 那类真回填
            # 也会被静默放过 —— 那正是本脚本开头那条「不认识的语句必须炸」
            # 要防的事，放宽它等于把闸门拆了。
            pass
        else:
            # **不认识的语句必须炸，不能静默跳过。**
            # 这个脚本此前只认 CREATE TABLE 与部分 ALTER，DROP TABLE / DROP COLUMN
            # 全被丢弃 —— 产出的 schema 看着正常，实际多了一张已删的表、
            # 少删了两列。缺的东西只有等某个测试恰好用到才会暴露。
            raise SystemExit(f"✗ 不认识的语句，请在本脚本里实现：\n  {stmt[:120]}")


def create_table(stmt, tables, order):
    m = re.match(r"CREATE TABLE(?: IF NOT EXISTS)?\s+(\w+)\s*\((.*)\)", stmt, re.S | re.I)
    if not m:
        return
    name, body = m.group(1), m.group(2)
    cols = []
    # Physical lines are formatting: compact migrations put multiple fields on one
    # line, and multiline CHECK/COMMENT expressions are still one definition.
    for line in _split_actions(body):
        line = re.sub(r"\s+COMMENT\s+'[^']*'", "", line.rstrip(",")).strip()
        if not line:
            continue
        if re.match(r"^(KEY|INDEX)\s", line, re.I):
            continue
        u = re.match(r"^UNIQUE KEY\s+(\w+)\s*\((.*)\)$", line, re.I)
        if u:
            line = f"CONSTRAINT {u.group(1)} UNIQUE ({u.group(2)})"
        line = _h2_type(line)
        cols.append("    " + line)
    # ENGINE=... 尾巴会粘在最后一行上，切掉
    if cols:
        cols[-1] = re.sub(r"\)?\s*ENGINE\s*=.*$", "", cols[-1], flags=re.I).rstrip()
    tables[name] = cols
    if name not in order:
        order.append(name)


def alter_table(stmt, tables, order, renames, altered):
    m = re.match(r"ALTER TABLE\s+(\w+)\s+(.*)", stmt, re.S | re.I)
    if not m:
        return
    table, action = m.group(1), m.group(2).strip()

    # 表改名：整表挪到新名下。不认它的话，后续针对新表名的 ALTER 全部报
    # 「目标表还不存在」，而真正的原因在几十行之前
    ren_tbl = re.match(r"RENAME TO\s+(\w+)", action, re.I)
    if ren_tbl:
        new_name = ren_tbl.group(1)
        if table not in tables:
            raise SystemExit(f"✗ RENAME TO：源表 {table} 不存在\n  {stmt[:80]}")
        tables[new_name] = tables.pop(table)
        order[order.index(table)] = new_name
        # **种子里的旧表名也要跟着改**。
        #
        # 这个脚本把所有迁移压平成一份最终 schema：建表按最终名生成，
        # 而**更早的 INSERT 用的是改名前的表名** —— 真实数据库按顺序重放没问题
        # （那时表还叫旧名），压平之后就变成「往一张不存在的表插数据」。
        #
        # 症状极难认：Spring 上下文起不来，报错指向一个毫不相干的 Controller。
        # 2026-08-17 撞到一次（msg_template → notify_template），
        # 而 SchemaGeneratorTest 的报错文案早就预言了这个形状。
        renames[table] = new_name
        return

    cols = tables.get(table)
    if cols is None:
        # 静默 return 是这个脚本此前最坏的行为：迁移顺序一错，整批 ALTER 全被丢掉，
        # 而产出的 schema 看上去完全正常。宁可炸。
        raise SystemExit(f"✗ ALTER 的目标表 {table} 还不存在 —— 迁移重放顺序错了？\n  {stmt[:80]}")

    # **一条 ALTER 里可以有多个动作**（MySQL 允许 `MODIFY ..., ADD UNIQUE KEY ...`）。
    # 不切分的话整段当成一个动作，而 MODIFY 的正则是贪婪的 —— 它会把
    # 「, ADD UNIQUE KEY uk_x (c)」一起吞进列定义，产出
    # 「area_no VARCHAR(64) NOT NULL, ADD UNIQUE KEY ...」这样的列行，H2 建表即语法错。
    # 而报错指向的是一个毫不相干的 Controller（上下文起不来），根因在这里。
    for one in _split_actions(action):
        if _apply_action(table, one, cols):
            altered.add(table)


def _split_actions(action):
    """按顶层逗号切多动作 ALTER —— 括号内（如 UNIQUE KEY 的列清单）与
    单引号内（COMMENT 文本）的逗号不算分隔符。"""
    parts, start, depth = [], 0, 0
    for at, ch in enumerate(_sql_code_mask(action)):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif ch == "," and depth == 0:
            parts.append(action[start:at].strip())
            start = at + 1
    tail = action[start:].strip().rstrip(";")
    if tail:
        parts.append(tail)
    return [part for part in parts if part]


def _apply_action(table, action, cols):
    """返回 True 表示这次动作**加了列** —— 加过列的表，种子要钉列名。"""

    rename = re.match(r"RENAME COLUMN\s+(\w+)\s+TO\s+(\w+)", action, re.I)
    if rename:
        old, new = rename.group(1), rename.group(2)
        hit = False
        for i, c in enumerate(cols):
            if re.match(rf"^\s*{old}\s", c):
                cols[i] = re.sub(rf"^(\s*){old}(\s)", rf"\g<1>{new}\g<2>", c)
                hit = True
                continue
            # 约束里的列引用也要改名。漏掉这一步的后果不是"少改一处"，而是产出一份
            # **建不起来的 schema**：UNIQUE (merchant_no, channel) 指向一个已经不存在的列，
            # H2 在建表那一刻就报错，整个 Spring 上下文起不来 —— 而错误信息指向的是
            # 一个毫不相干的 Controller，很难看出根因在生成器上。
            if re.match(r"^\s*(UNIQUE|KEY|CONSTRAINT|PRIMARY|INDEX)\b", c, re.I):
                cols[i] = re.sub(rf"(?<![\w]){old}(?![\w])", new, c)
        if not hit:
            raise SystemExit(f"✗ RENAME COLUMN {table}.{old}：这一列本来就不存在")
        return

    # MODIFY COLUMN：改类型与可空性。**不重放的话测试库停在建表当天的定义** ——
    # V46 把 user_no 从 NOT NULL 改成可空，而测试库仍是 NOT NULL，
    # 于是「员工不必有 C 端账号」这条在真库成立、在测试里插不进去。
    # 两边结构分叉是最难查的一类差异：代码没错，只有测试环境炸。
    mod = re.match(r"MODIFY\s+(?:COLUMN\s+)?(\w+)\s+(.+)", action, re.I | re.S)
    if mod:
        col, rest = mod.group(1), mod.group(2).strip()
        # 只取类型与 NULL/NOT NULL / DEFAULT，丢掉 COMMENT（H2 不需要）
        rest = re.sub(r"\s*COMMENT\s+'(?:[^']|'')*'", "", rest, flags=re.I).strip().rstrip(";")
        for i, c in enumerate(cols):
            if re.match(rf"^\s*{col}\s", c):
                cols[i] = f"    {col} {rest}"
                break
        else:
            raise SystemExit(f"✗ MODIFY COLUMN {table}.{col}：这一列本来就不存在")
        return

    drop = re.match(r"DROP COLUMN\s+(\w+)", action, re.I)
    if drop:
        col = drop.group(1)
        before = len(cols)
        cols[:] = [c for c in cols if not re.match(rf"^\s*{col}\s", c)]
        if len(cols) == before:
            raise SystemExit(f"✗ DROP COLUMN {table}.{col}：这一列本来就不存在")
        return

    drop_check = re.fullmatch(r"DROP\s+CHECK\s+(\w+)", action, re.I)
    if drop_check:
        name = drop_check.group(1)
        before = len(cols)
        cols[:] = [c for c in cols
                   if not re.match(rf"^\s*CONSTRAINT\s+{name}\s+CHECK\b", c, re.I)]
        if table == "sv_statement" and name == "sv_statement_chk_2" and len(cols) == before:
            # V535's second, unnamed CHECK gets this MySQL name. H2 keeps the original expression.
            cols.remove("    CHECK ((type='RECHARGE' AND signed_amount_minor>0) OR (type='REDEMPTION' AND signed_amount_minor<0))")
        if table == "ord_price_quote" and name == "ord_price_quote_chk_1" and len(cols) == before:
            # V558's first, unnamed CHECK (status values) gets this MySQL name; V746 replaces it.
            cols[:] = [c for c in cols if not re.match(r"^\s*CHECK \(\(CASE status WHEN 'READY'", c)]
        if table == "pmt_quota" and name == "pmt_quota_chk_1" and len(cols) == before:
            # V723's first, unnamed CHECK (activity-only target) gets this MySQL name; V773 widens it.
            cols.remove("    CHECK (target_type='ACTIVITY' AND activity_no=target_no)")
        if len(cols) == before:
            raise SystemExit(f"✗ DROP CHECK {table}.{name}：约束不存在")
        return

    # `DROP CONSTRAINT x`：MySQL 8.0.19+ 与 MariaDB 都认、H2 也认（db/secret 的迁移直接在 H2 上跑，只能用它）
    drop_constraint = re.fullmatch(r"DROP\s+CONSTRAINT\s+(\w+)", action, re.I)
    if drop_constraint:
        name = drop_constraint.group(1)
        before = len(cols)
        cols[:] = [c for c in cols if not re.match(rf"^\s*CONSTRAINT\s+{name}\b", c, re.I)]
        if len(cols) == before:
            raise SystemExit(f"✗ DROP CONSTRAINT {table}.{name}：约束不存在")
        return

    add = re.match(r"ADD\s+(?:COLUMN\s+)?(?:IF NOT EXISTS\s+)?"
                   r"(?!(?:CONSTRAINT|UNIQUE|PRIMARY|KEY|INDEX|CHECK|COLUMN)\b)(\w+\s+.*)", action, re.I | re.S)
    if add:
        # ↑ `IF NOT EXISTS` 要在这里吃掉。不吃的话它会当成**列名**落进建表语句
        #   （`IF NOT EXISTS archived_at DATETIME ...`），H2 建表即语法错。
        col = re.sub(r"\s+COMMENT\s+'[^']*'", "", add.group(1).strip())
        # `AFTER x` / `FIRST` 是 MySQL 的列序语法，**H2 不认**，而且这里也不需要它 ——
        # 我们在重建 CREATE TABLE，列序由下面的插入位置决定。
        # 不剥的话它原样落进建表语句（`grid VARCHAR(64) DEFAULT NULL AFTER city_code`），
        # H2 在建表那一刻就报错，整个 Spring 上下文起不来 ——
        # 而错误信息指向的是一个毫不相干的 Controller，很难看出根因在生成器上。
        col = re.sub(r"\s+(AFTER\s+\w+|FIRST)\s*$", "", col, flags=re.I).strip()
        # 插在最后一个业务列之后。**PRIMARY KEY 也算约束行** ——
        # 只认 CONSTRAINT 的话，新列会插到 `PRIMARY KEY (id)` 后面，
        # 建表语句里出现「主键声明之后又冒出一列」，同样建不起来。
        idx = next((i for i, c in enumerate(cols)
                    if re.match(r"^\s*(CONSTRAINT|PRIMARY\s+KEY|UNIQUE)\b", c, re.I)), len(cols))
        cols.insert(idx, "    " + _h2_generated_column(col))
        return True

    # ALTER 里的唯一键增删。**必须实现，不能靠「反正 H2 用不上索引」糊过去** ——
    # 唯一键不是索引，它是约束：漏掉一次 DROP + ADD，测试库就停在旧的键上，
    # 于是 V14 把 uk_mp_entity_channel 从 (entity_no,pay_channel) 换成
    # (entity_no,pay_channel,store_no) 之后，H2 里仍是两列版，
    # 「一个主体给两家店各进一次件」在测试里必然 DuplicateKey，而生产是好的。
    # 这类漂移最难查：报错指向业务代码，根因在这个脚本里。
    drop_idx = re.match(r"DROP\s+(?:INDEX|KEY)\s+(?:IF\s+EXISTS\s+)?(\w+)", action, re.I)
    if drop_idx:
        name = drop_idx.group(1)
        before = len(cols)
        cols[:] = [c for c in cols
                   if not re.match(rf"^\s*CONSTRAINT\s+{name}\b", c, re.I)]
        if len(cols) == before:
            # 普通索引没被写进建表语句，删不到是正常的；唯一键删不到才是问题，
            # 但这里分不出来，所以只提示不中断
            print(f"  · DROP {name} on {table}: 建表语句里没有同名约束（普通索引则正常）")
        return

    add_uk = re.match(
        r"ADD\s+(?:CONSTRAINT\s+\w+\s+)?UNIQUE(?:\s+(?:KEY|INDEX))?\s*"
        r"(?:IF\s+NOT\s+EXISTS\s+)?(\w+)?\s*\(([^)]+)\)", action, re.I)
    if add_uk:
        name, uk_cols = add_uk.group(1), add_uk.group(2)
        name = name or f"uk_{table}_{re.sub(r'[^a-z0-9]+', '_', uk_cols.lower())}"
        idx = next((i for i, c in enumerate(cols)
                    if re.match(r"^\s*(CONSTRAINT|PRIMARY\s+KEY|UNIQUE)\b", c, re.I)), len(cols))
        cols.insert(idx, f"    CONSTRAINT {name} UNIQUE ({uk_cols.strip()})")
        return

    # Added financial checks must survive H2 fixture generation as well as CREATE TABLE checks.
    add_check = re.fullmatch(
        r"ADD\s+(?:CONSTRAINT\s+(\w+)\s+)?CHECK\s*(\(.*\))", action, re.I | re.S)
    if add_check:
        name, expression = add_check.groups()
        prefix = f"CONSTRAINT {name} " if name else ""
        cols.append(_h2_type(f"    {prefix}CHECK {expression}"))
        return

    if re.match(r"ADD\s+(?:INDEX|KEY)\s+(?:IF\s+NOT\s+EXISTS\s+)?\w*\s*\(", action, re.I):
        # 普通索引：H2 测试库用不上，与 CREATE INDEX 同样跳过
        return

    if re.fullmatch(r"(?:ALGORITHM|LOCK)\s*=\s*\w+", action, re.I):
        # MySQL 在线 DDL 的执行方式（ALGORITHM=INSTANT / LOCK=NONE），不改表结构；H2 没有对应语法
        return

    # **兜底必须炸。** 这个分支此前是隐式的 `pass` —— 与本脚本开头写的
    # 「不认识的语句必须炸，不能静默跳过」自相矛盾，而唯一键漂移正是它放过去的。
    raise SystemExit(f"✗ 不认识的 ALTER 动作，请在本脚本里实现：\n  {table}: {action[:100]}")


def drop_table(stmt, tables, order, seeds=None):
    m = re.match(r"DROP TABLE(?: IF EXISTS)?\s+(\w+)", stmt, re.I)
    if not m:
        return
    name = m.group(1)
    tables.pop(name, None)
    if name in order:
        order.remove(name)
    if seeds is not None:
        # 表删了，之前写它的种子（如 V347 改 mkt_group_buy 的图片域名）也不能留，否则建库时撞上不存在的表
        writes = re.compile(r"^\s*(?:UPDATE|DELETE\s+FROM|INSERT\s+(?:IGNORE\s+)?INTO|REPLACE\s+INTO)\s+`?"
                            + re.escape(name) + r"`?\b", re.I)
        seeds[:] = [seed for seed in seeds if seed[0] != name and not writes.match(seed[2])]


def create_unique_index(stmt, tables):
    m = re.match(r"CREATE UNIQUE INDEX\s+(\w+)\s+ON\s+(\w+)\s*\((.*)\)", stmt, re.I | re.S)
    if not m:
        return
    name, table, cols_expr = m.group(1), m.group(2), m.group(3)
    if table in tables:
        tables[table].append(f"    CONSTRAINT {name} UNIQUE ({cols_expr.strip()})")


def _reads_only(low: str, stmt: str) -> bool:
    """`INSERT INTO t … SELECT …` 是否**只读它自己**（= 常量种子，不是回填）。

    真表引用取 `FROM x` / `JOIN x` 中 x 不是左括号的那些。`FROM (` 是派生表，
    里面全是常量 SELECT；`FROM t`（目标表自己）出现在可重入的 NOT EXISTS 里。
    只要出现**第三张表**，它就是在搬运存量数据 —— 那种语句重放到最终 schema 上
    会报「列不存在」（读的是中间态结构），且 H2 测试库本来就没有存量可搬。
    """
    if not re.search(r"\bselect\b", low):
        return False
    target = re.match(r"insert\s+(?:ignore\s+)?into\s+([\w.]+)", low)
    if not target:
        return False
    refs = re.findall(r"\b(?:from|join)\s+([\w.]+)", low)
    # 一个真表引用都没有（纯常量 SELECT）同样是种子 —— all([]) 为真，正是要的语义
    return all(r == target.group(1) for r in refs)


def _is_reentrant_seed(low: str) -> bool:
    """读了第三张表，但仍然是**种子**的那一类：可重入的派生授权。

    形如（V199 / V72 里都有）::

        INSERT INTO sys_role_point (...)
        SELECT 'SUPER_ADMIN', p.point_code, 'OPS', NOW(), NOW()
          FROM sys_function_point p
         WHERE p.point_code IN ('A','B','C')
           AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE ...);

    它确实读了 `sys_function_point`，所以 :func:`_reads_only` 判它是回填、丢掉。
    **但它不是搬运存量数据**：那张表是同一个迁移在上面几行刚灌进去的，
    这里只是按一串**写死的点码**把行捞出来建关联 —— 数据源仍然是常量。

    丢掉它的代价已经付过一次：V199 给 SUPER_ADMIN / GOODS_OPS 授的那四个规格功能点
    整段消失，于是 H2 上超管拿到 153 个点而库里有 157，`superAdminHasEveryPoint` 长期
    红着，报错是「expected 157 but was 153」—— 看起来像权限配置写漏了，
    而生产（真跑 V199）一个都不少。

    判据取**两条同时成立**，不看语句长得像不像：

    1. 带 ``NOT EXISTS (SELECT`` 幂等闸 —— 回填不需要幂等，它是一次性的；
    2. 每一张非目标表都被一个**常量键列表**框住（``IN ('..','..')`` 或 ``= '..'``）。
       回填一定是**整表扫**（那才是它存在的意义：把存量搬过来），
       一旦框到几个写死的编码上，它搬的就不是存量了。

    两条缺一条就仍按回填丢掉 —— 宁可漏一条种子（红得明显），
    不可放进一条回填（它读中间态列，重放到最终 schema 上炸在毫不相干的地方）。
    """
    if not re.search(r"not\s+exists\s*\(\s*select\b", low):
        return False
    target = re.match(r"insert\s+(?:ignore\s+)?into\s+([\w.]+)", low)
    if not target:
        return False
    # 表引用连同别名一起取：别名是把「常量框」对应到具体那张表的唯一线索
    others = [(t, a) for t, a in
              re.findall(r"\b(?:from|join)\s+([\w.]+)\s+(?:as\s+)?(\w+)?", low)
              if t != target.group(1) and t != "dual"]
    if not others:
        return False
    for _table, alias in others:
        if not alias:
            return False
        # 网关规则按唯一的 (end_code, method, pattern) 取资源 ID。三项都为常量才是单行种子。
        if target.group(1) == "sys_api_action_rule" and _table == "sys_api_resource" and all(
            re.search(r"\b" + re.escape(alias) + r"\." + key + r"\s*=\s*'[^']+'", low)
            for key in ("end_code", "method", "pattern")
        ):
            continue
        # 该别名的某一列被写死的字符串列表框住
        # **只认 `IN ('..','..')` 这种写死的键列表。**
        # 一开始我把 `alias.col = '常量'` 也算进来，结果三条真回填当场混了进去：
        # 「按 status='PENDING' 搬审核单」「按 deleted=0 搬优惠券」「按
        # perm_code='merchant:merchant:read' 给所有角色补点」——
        # 它们都带 `= '字面量'`，可那是**过滤条件**，不是把范围框死到几行上；
        # 连 `CASE WHEN c.type = 'DISCOUNT'` 都能撞上这个正则。
        # 整表扫 + 一个条件 = 回填；写死的一串编码 = 种子。
        if not re.search(r"\b" + re.escape(alias) + r"\.\w+\s+in\s*\(\s*'[^)]*\)", low):
            return False
    return True



if __name__ == "__main__":
    sys.exit(main())
