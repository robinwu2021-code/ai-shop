#!/usr/bin/env python3
"""由 tables.tsv 生成商城搬库脚本（docs/technical/审查单-商城从n_base搬到n_mall-2026-12-15.md）。

    python3 deploy/ume/n-mall-split/gen.py           # 生成 01–04
    python3 deploy/ume/n-mall-split/gen.py --check   # 只核对产物是否最新

检查与改名的写法沿用 ../n-base-merge/gen.py：每条检查是一张带具名 CHECK 的临时表，不过时报错里的约束名就是检查名。
"""
import importlib.util
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location('n_base_merge', HERE.parent / 'n-base-merge' / 'gen.py')
base = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(base)
check, counts, rename, compare = base.check, base.counts, base.rename, base.compare

FOUNDATION, MALL, ARCHIVE = 'n_base', 'n_mall', 'n_mall_archive'

HEAD = """-- 由 gen.py 从 tables.tsv 生成，不要手改。{what}
-- 审查单：docs/technical/审查单-商城从n_base搬到n_mall-2026-12-15.md。
-- 以 DBA 账号执行；mysql 客户端遇错即停，不要加 --force。
USE `{schema}`;
-- 有没结束的事务占着表时，等 60 秒就报错停下（缺省会等一年）
SET SESSION lock_wait_timeout = 60;
"""


def load():
    rows = [line.split('\t')[:3] for line in (HERE / 'tables.tsv').read_text(encoding='utf-8').splitlines()
            if line and not line.startswith(('#', 'table\t'))]
    by = {a: [t for t, _, x in rows if x == a] for a in ('move', 'stay', 'archive')}
    assert len(by['move']) == 30 and len(by['archive']) == 30, '表数变了：同步改审查单与演练记录'
    return by


def plan(by):
    values = ',\n'.join(f"  ('{t}', '{a}')" for a, names in by.items() for t in names)
    return ("DROP TEMPORARY TABLE IF EXISTS nb_plan;\n"
            "CREATE TEMPORARY TABLE nb_plan (tbl VARCHAR(64) NOT NULL, action VARCHAR(8) NOT NULL, "
            "PRIMARY KEY (action, tbl)) ENGINE = InnoDB;\n"
            f"INSERT INTO nb_plan (tbl, action) VALUES\n{values};")


def absent(action, schema):
    return (f"SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = '{schema}' "
            f"AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE p.action = '{action}' AND t.table_name IS NULL")


def present(action, schema):
    return (f"SELECT p.tbl FROM nb_plan p JOIN information_schema.tables t ON t.table_schema = '{schema}' "
            f"AND t.table_name = p.tbl WHERE p.action = '{action}'")


def must_be_empty(name, query):
    return check(name, f"NOT EXISTS ({query})", query)


def schema_exists(name, schema):
    return check(name, f"EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = '{schema}')")


def archive_checks():
    unplanned = (f"SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name "
                 f"AND p.action = 'archive' WHERE t.table_schema = '{MALL}' AND p.tbl IS NULL")
    existing = f"SELECT table_name FROM information_schema.tables WHERE table_schema = '{ARCHIVE}'"
    triggers = f"SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = '{MALL}'"
    objects = ' UNION ALL '.join(
        f"SELECT '{view}' AS kind, {label}_schema AS db, {label}_name AS name FROM information_schema.{view} "
        f"WHERE {label}_schema = '{MALL}' OR INSTR({column}, '{MALL}') > 0"
        for view, label, column in (('views', 'table', 'view_definition'), ('routines', 'routine', 'routine_definition'),
                                    ('triggers', 'trigger', 'action_statement'), ('events', 'event', 'event_definition')))
    return [schema_exists('nm_ok_archive_exists', ARCHIVE),
            must_be_empty('nm_ok_archive_empty', existing),
            must_be_empty('nm_ok_old_tables_present', absent('archive', MALL)),
            must_be_empty('nm_ok_no_unplanned_old_tables', unplanned),
            must_be_empty('nm_ok_no_old_triggers', triggers),
            must_be_empty('nm_ok_no_old_refs', objects)]


def source_checks(schema):
    """待搬的表都在 schema、没有触发器、没有别的库对象引用它们；n_base 里没有清单外的商城表。"""
    triggers = ("SELECT g.trigger_name, g.event_object_table FROM information_schema.triggers g JOIN nb_plan p "
                f"ON p.tbl = g.event_object_table AND p.action = 'move' WHERE g.event_object_schema = '{schema}'")
    unplanned = ("SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name "
                 f"AND p.action IN ('move', 'stay') WHERE t.table_schema = '{FOUNDATION}' AND p.tbl IS NULL AND "
                 "(t.table_name LIKE 'mall\\_%' OR t.table_name LIKE 'mch\\_subscription\\_%' "
                 "OR t.table_name LIKE 'commerce\\_%')")

    def refs(view, label, column):
        return (f"SELECT DISTINCT x.{label}_schema, x.{label}_name FROM information_schema.{view} x JOIN nb_plan p "
                f"ON p.action = 'move' AND INSTR(x.{column}, p.tbl) > 0 "
                f"WHERE x.{label}_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema')")
    return [must_be_empty('nm_ok_moving_tables_present', absent('move', schema)),
            must_be_empty('nm_ok_no_triggers', triggers),
            must_be_empty('nm_ok_no_unplanned_tables', unplanned),
            must_be_empty('nm_ok_no_views', refs('views', 'table', 'view_definition')),
            must_be_empty('nm_ok_no_routines', refs('routines', 'routine', 'routine_definition')),
            must_be_empty('nm_ok_no_trigger_refs', refs('triggers', 'trigger', 'action_statement')),
            must_be_empty('nm_ok_no_events', refs('events', 'event', 'event_definition'))]


def report(by):
    rows = [f"SELECT '{s}' AS db, '{t}' AS tbl, COUNT(*) AS n FROM `{s}`.`{t}`"
            for s, a in ((FOUNDATION, 'move'), (MALL, 'archive')) for t in by[a]]
    return (f"""-- 只供人看：谁连着这两个库、谁有权限、各表行数。
-- 应用账号必须对 {MALL} 有增删改查；表级授权不会随 RENAME 走。这里只供参考，以应用账号实连读写为准。
SELECT user, host, db, command, time FROM information_schema.processlist WHERE db IN ('{FOUNDATION}', '{MALL}');
SELECT grantee, table_schema, privilege_type FROM information_schema.schema_privileges WHERE REPLACE(table_schema, '\\\\', '') IN ('{FOUNDATION}', '{MALL}');
SELECT grantee, privilege_type FROM information_schema.user_privileges WHERE privilege_type IN ('SELECT', 'INSERT', 'UPDATE', 'DELETE');
SELECT grantee, table_schema, table_name, privilege_type FROM information_schema.table_privileges WHERE table_schema IN ('{FOUNDATION}', '{MALL}');
""" + '\nUNION ALL '.join(rows) + ';')


def moved(tables, source, target, result):
    return [counts('nb_rows_before', [(t, source) for t in tables]),
            rename([(t, source, target) for t in tables]),
            counts('nb_rows_after', [(t, target) for t in tables]),
            compare('nm_ok_rows_unchanged', len(tables)),
            f"SELECT '{result}' AS result, COUNT(*) AS tables FROM nb_rows_after;"]


def script(what, schema, parts):
    return HEAD.format(what=what, schema=schema) + '\n' + '\n\n'.join(parts) + '\n'


def build(by):
    free = [must_be_empty('nm_ok_mall_free', present('move', MALL))]
    return {
        '01-preflight.sql': script(
            f'预检：任何一项不过就停，不改任何表。\n-- 前提：已建空库 {ARCHIVE}（检查用的临时表建在它下面）。',
            ARCHIVE, [plan(by), *archive_checks(), *source_checks(FOUNDATION), report(by),
                      "SELECT 'preflight passed' AS result;"]),
        '02-archive.sql': script(
            f'归档：{MALL} 现有 30 张旧表整批移到 {ARCHIVE}，不删数据。只执行一次。',
            ARCHIVE, [plan(by), *archive_checks(), *source_checks(FOUNDATION), *moved(by['archive'], MALL, ARCHIVE, 'archived')]),
        '03-move.sql': script(
            f'搬表：商城 30 张表 {FOUNDATION} → {MALL}，一条 RENAME TABLE（原子），比对行数。'
            f'\n-- 前提：02 已执行；所有读写这些表的应用已停。之后在 {MALL} 执行 db/mall/order/V2__mall_store_writer.sql。',
            MALL, [plan(by), *free, *source_checks(FOUNDATION), *moved(by['move'], FOUNDATION, MALL, 'moved')]),
        '04-rollback.sql': script(
            f'回退：30 张表 {MALL} → {FOUNDATION}，数据随表回去。'
            f'\n-- 前提：应用已停。{ARCHIVE} 与 mall_store_writer* 留在原处，旧包不读；重新搬库时从 03 开始，不再跑 02。',
            MALL, [plan(by), must_be_empty('nm_ok_foundation_free', present('move', FOUNDATION)),
                   *source_checks(MALL), *moved(by['move'], MALL, FOUNDATION, 'rolled back')]),
    }


def main():
    outputs = build(load())
    stale = [n for n, text in outputs.items()
             if not (HERE / n).exists() or (HERE / n).read_text(encoding='utf-8') != text]
    if '--check' in sys.argv:
        sys.exit('过期：' + '、'.join(stale) + '（跑 gen.py 重新生成）' if stale else None)
    for n, text in outputs.items():
        (HERE / n).write_text(text, encoding='utf-8')
    print('已生成：' + '、'.join(outputs))


if __name__ == '__main__':
    main()
