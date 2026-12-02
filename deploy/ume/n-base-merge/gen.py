#!/usr/bin/env python3
"""由 tables.tsv 生成 n_base 合库的三个脚本（TDD-平台基础库与基础能力库合并为n_base §2 第一步）。

用法：
    python3 deploy/ume/n-base-merge/gen.py           # 生成 01-preflight.sql、02-move.sql、03-rollback.sql
    python3 deploy/ume/n-base-merge/gen.py --check   # 只核对产物是否最新

三个脚本都以 DBA 账号在同一个 MySQL 实例上执行（mysql 客户端遇错即停，不要加 --force）。
每条检查是一张带具名 CHECK 的临时表：不过时报错里的约束名就是检查名，前面的 SELECT 会列出具体是哪几张表。
"""
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
TARGET = 'n_base'
SOURCES = ('n_platform', 'n_common')

# 搬表上原有、要随表带走的触发器（MySQL 不允许跨库改名带触发器的表）：搬前删、搬后在 n_base 原样重建，回退反之。
# protect_pay_global_sequence 由 near-pay 建在 n_common.sys_sequence 上，保护支付号段不被回拨（2026-12-02 演练发现，仓库里没有它的建表语句）。
CARRIED_TRIGGERS = [
    ('n_common', 'sys_sequence', 'protect_pay_global_sequence', 'BEFORE UPDATE', '''BEGIN
  IF OLD.tenant_no IS NULL AND OLD.scope_kind IS NULL AND OLD.scope_no IS NULL
     AND (BINARY OLD.seq_name='PAY_ORDER_NO' OR LEFT(BINARY OLD.seq_name,18)='PLATFORM_MERCHANT:')
     AND (NEW.next_value IS NULL OR NEW.next_value < OLD.next_value
          OR NOT (BINARY NEW.seq_name <=> BINARY OLD.seq_name) OR NEW.id <> OLD.id
          OR NEW.tenant_no IS NOT NULL OR NEW.scope_kind IS NOT NULL OR NEW.scope_no IS NOT NULL) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Payment number ranges cannot be released or reclassified';
  END IF;
END'''),
]
CARRIED_NAMES = "(" + ", ".join(f"'{t[2]}'" for t in CARRIED_TRIGGERS) + ")"


def drop_triggers(schema_of):
    return '\n'.join(f"DROP TRIGGER {q(schema_of(src))}.{q(name)};" for src, _, name, _, _ in CARRIED_TRIGGERS)


def create_triggers(schema_of):
    out = ['DELIMITER $$']
    for src, tbl, name, timing, body in CARRIED_TRIGGERS:
        out.append(f"CREATE TRIGGER {q(schema_of(src))}.{q(name)} {timing} ON {q(schema_of(src))}.{q(tbl)} FOR EACH ROW\n{body}$$")
    out.append('DELIMITER ;')
    return '\n'.join(out)


def load():
    rows = []
    for line in (HERE / 'tables.tsv').read_text(encoding='utf-8').splitlines():
        if not line or line.startswith('#') or line.startswith('table\t'):
            continue
        table, source, action, cls, _note = (line.split('\t') + [''] * 5)[:5]
        assert source in SOURCES and action in ('move', 'archive'), line
        rows.append((table, source, action, cls))
    names = [r[0] for r in rows if r[2] == 'move']
    assert len(names) == len(set(names)), '同名表不能从两个库都搬进 n_base'
    return rows


def q(name):
    return '`' + name + '`'


def check(name, condition, diagnose=None):
    """一条检查：先列出违例（可选），再插一行 condition 到带 CHECK 的临时表。"""
    out = []
    if diagnose:
        out.append(f"-- {name}：不过时下面这条会列出违例\n{diagnose};")
    out.append(f"DROP TEMPORARY TABLE IF EXISTS {name};\n"
               f"CREATE TEMPORARY TABLE {name} (passed TINYINT NOT NULL, "
               f"CONSTRAINT {name} CHECK (passed = 1)) ENGINE = InnoDB;\n"
               f"INSERT INTO {name} SELECT {condition};")
    return '\n'.join(out)


def plan_table(rows):
    values = ',\n'.join(f"  ('{t}', '{s}', '{a}')" for t, s, a, _ in rows)
    return ("DROP TEMPORARY TABLE IF EXISTS nb_plan;\n"
            "CREATE TEMPORARY TABLE nb_plan (tbl VARCHAR(64) NOT NULL, src VARCHAR(64) NOT NULL, "
            "action VARCHAR(8) NOT NULL, PRIMARY KEY (src, tbl)) ENGINE = InnoDB;\n"
            f"INSERT INTO nb_plan (tbl, src, action) VALUES\n{values};")


SRC_IN = "('n_platform', 'n_common')"
REFS = "(%s LIKE '%%n\\_platform%%' OR %s LIKE '%%n\\_common%%')"


def forward_checks():
    missing = ("SELECT p.src, p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t "
               "ON t.table_schema = p.src AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' "
               "WHERE t.table_name IS NULL")
    unplanned = ("SELECT t.table_schema, t.table_name, t.table_type FROM information_schema.tables t "
                 "LEFT JOIN nb_plan p ON p.src = t.table_schema AND p.tbl = t.table_name "
                 f"WHERE t.table_schema IN {SRC_IN} AND p.tbl IS NULL")
    # 只看要搬的表；存档表留在原库，带触发器无妨。随表带走的触发器另行处理（CARRIED_TRIGGERS）
    triggers = ("SELECT g.trigger_schema, g.trigger_name, g.event_object_table FROM information_schema.triggers g "
                "JOIN nb_plan p ON p.src = g.event_object_schema AND p.tbl = g.event_object_table AND p.action = 'move' "
                f"WHERE g.trigger_name NOT IN {CARRIED_NAMES}")
    carried = ("SELECT x.name FROM (" + " UNION ALL ".join(
        f"SELECT '{src}' AS src, '{tbl}' AS tbl, '{name}' AS name" for src, tbl, name, _, _ in CARRIED_TRIGGERS)
        + ") x LEFT JOIN information_schema.triggers g ON g.event_object_schema = x.src AND g.event_object_table = x.tbl "
        "AND g.trigger_name = x.name WHERE g.trigger_name IS NULL")
    ext_views = ("SELECT table_schema, table_name FROM information_schema.views "
                 f"WHERE table_schema NOT IN {SRC_IN} AND " + REFS % ('view_definition', 'view_definition'))
    ext_routines = ("SELECT routine_schema, routine_name FROM information_schema.routines "
                    f"WHERE routine_schema NOT IN {SRC_IN} AND " + REFS % ('routine_definition', 'routine_definition'))
    ext_triggers = ("SELECT trigger_schema, trigger_name FROM information_schema.triggers "
                    f"WHERE trigger_schema NOT IN {SRC_IN} AND " + REFS % ('action_statement', 'action_statement'))
    ext_events = ("SELECT event_schema, event_name FROM information_schema.events "
                  f"WHERE event_schema NOT IN {SRC_IN} AND " + REFS % ('event_definition', 'event_definition'))
    return '\n\n'.join([
        check('nb_ok_target_exists',
              f"EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = '{TARGET}')"),
        check('nb_ok_target_empty',
              f"NOT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = '{TARGET}')",
              f"SELECT table_name FROM information_schema.tables WHERE table_schema = '{TARGET}'"),
        check('nb_ok_planned_tables_present', f"NOT EXISTS ({missing})", missing),
        check('nb_ok_no_unplanned_tables', f"NOT EXISTS ({unplanned})", unplanned),
        check('nb_ok_no_triggers_on_sources', f"NOT EXISTS ({triggers})", triggers),
        check('nb_ok_carried_triggers_present', f"NOT EXISTS ({carried})", carried),
        check('nb_ok_no_external_views', f"NOT EXISTS ({ext_views})", ext_views),
        check('nb_ok_no_external_routines', f"NOT EXISTS ({ext_routines})", ext_routines),
        check('nb_ok_no_external_triggers', f"NOT EXISTS ({ext_triggers})", ext_triggers),
        check('nb_ok_no_external_events', f"NOT EXISTS ({ext_events})", ext_events),
        check('nb_ok_common_event_consumed_empty',
              "NOT EXISTS (SELECT 1 FROM `n_common`.`sys_event_consumed`)"),
    ])


def report():
    return f"""-- 只供人看：外键、实时连接、授权。切换窗口里凡出现在连接与授权名单上的应用都要同时改配置。
SELECT constraint_schema, table_name, constraint_name, unique_constraint_schema, referenced_table_name
  FROM information_schema.referential_constraints
 WHERE constraint_schema IN {SRC_IN} OR unique_constraint_schema IN {SRC_IN};
SELECT user, host, db, command, time FROM information_schema.processlist WHERE db IN {SRC_IN};
SELECT grantee, table_schema, privilege_type FROM information_schema.schema_privileges WHERE table_schema IN {SRC_IN};
SELECT grantee, table_schema, table_name, privilege_type FROM information_schema.table_privileges WHERE table_schema IN {SRC_IN};"""


def counts(table, pairs):
    parts = [f"SELECT '{t}' AS tbl, COUNT(*) AS n FROM {q(s)}.{q(t)}" for t, s in pairs]
    return (f"DROP TEMPORARY TABLE IF EXISTS {table};\n"
            f"CREATE TEMPORARY TABLE {table} (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;\n"
            f"INSERT INTO {table} (tbl, n)\n" + '\nUNION ALL '.join(parts) + ';')


def rename(pairs):
    return 'RENAME TABLE\n' + ',\n'.join(f"  {q(a)}.{q(t)} TO {q(b)}.{q(t)}" for t, a, b in pairs) + ';'


def compare(name, expected):
    # MySQL 一条语句里不能两次打开同一张临时表，所以逐表比对与总数分两条检查。
    diff = ("SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b "
            "LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n")
    return '\n\n'.join([
        check(name, f"NOT EXISTS ({diff})", diff),
        check(name + '_total', f"(SELECT COUNT(*) FROM nb_rows_after) = {expected}"),
    ])


HEAD = """-- 由 gen.py 从 tables.tsv 生成，不要手改。{what}
-- 方案：docs/technical/TDD-平台基础库与基础能力库合并为n_base.md §2 第一步。
-- 以 DBA 账号执行；mysql 客户端遇错即停，不要加 --force。
-- 检查用的临时表建在 n_base 下（临时表不进 information_schema.tables）；n_base 不存在时第一行就停。
USE `n_base`;
"""


def build(rows):
    moves = [(t, s) for t, s, a, _ in rows if a == 'move']
    pre = HEAD.format(what='只读预检：任何一项不过就报错停下，不改任何库。') + '\n' + '\n\n'.join([
        plan_table(rows), forward_checks(), report(),
        "-- 各表行数（只读）\n" + '\nUNION ALL '.join(
            f"SELECT '{s}' AS src, '{t}' AS tbl, COUNT(*) AS n FROM {q(s)}.{q(t)}" for t, s in moves) + ';',
        "SELECT 'preflight passed' AS result;"]) + '\n'

    move = HEAD.format(what='搬表：再跑一遍预检，记行数，一条 RENAME TABLE（原子），比对行数。'
                       '\n-- 前提：所有连 n_platform、n_common 的应用已停写；n_base 已建且为空。') + '\n' + '\n\n'.join([
        plan_table(rows), forward_checks(),
        counts('nb_rows_before', moves),
        drop_triggers(lambda src: src),
        rename([(t, s, TARGET) for t, s in moves]),
        create_triggers(lambda src: TARGET),
        counts('nb_rows_after', [(t, TARGET) for t, _ in moves]),
        compare('nb_ok_rows_unchanged', len(moves)),
        "SELECT 'moved' AS result, COUNT(*) AS tables FROM nb_rows_after;"]) + '\n'

    stray = (f"SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p "
             f"ON p.tbl = t.table_name AND p.action = 'move' WHERE t.table_schema = '{TARGET}' AND p.tbl IS NULL")
    absent = (f"SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = '{TARGET}' "
              f"AND t.table_name = p.tbl WHERE p.action = 'move' AND t.table_name IS NULL")
    occupied = ("SELECT p.src, p.tbl FROM nb_plan p JOIN information_schema.tables t "
                "ON t.table_schema = p.src AND t.table_name = p.tbl WHERE p.action = 'move'")
    trig = (f"SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = '{TARGET}' "
            f"AND trigger_name NOT IN {CARRIED_NAMES}")
    back = HEAD.format(what='回退：n_base 的表原样搬回 n_platform、n_common。'
                       '\n-- 前提：所有连 n_base 的应用已停；n_base 里没有清单外的新表（有就先人工处理）。') + '\n' + '\n\n'.join([
        plan_table(rows),
        check('nb_ok_base_has_all_moved', f"NOT EXISTS ({absent})", absent),
        check('nb_ok_base_has_no_strays', f"NOT EXISTS ({stray})", stray),
        check('nb_ok_sources_free', f"NOT EXISTS ({occupied})", occupied),
        check('nb_ok_no_triggers_on_base', f"NOT EXISTS ({trig})", trig),
        counts('nb_rows_before', [(t, TARGET) for t, _ in moves]),
        drop_triggers(lambda src: TARGET),
        rename([(t, TARGET, s) for t, s in moves]),
        create_triggers(lambda src: src),
        counts('nb_rows_after', moves),
        compare('nb_ok_rows_unchanged', len(moves)),
        "SELECT 'rolled back' AS result, COUNT(*) AS tables FROM nb_rows_after;"]) + '\n'
    return {'01-preflight.sql': pre, '02-move.sql': move, '03-rollback.sql': back}


def main():
    outputs = build(load())
    stale = [n for n, text in outputs.items()
             if not (HERE / n).exists() or (HERE / n).read_text(encoding='utf-8') != text]
    if '--check' in sys.argv:
        if stale:
            sys.exit('过期：' + '、'.join(stale) + '（跑 gen.py 重新生成）')
        print('最新')
        return
    for n, text in outputs.items():
        (HERE / n).write_text(text, encoding='utf-8')
    print('已生成：' + '、'.join(outputs))


if __name__ == '__main__':
    main()
