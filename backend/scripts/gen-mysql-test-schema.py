#!/usr/bin/env python3
"""由 H2 测试建表脚本生成 MySQL 版（本机测试库可选 MySQL，见 shop-app/src/test/resources/application-mysqldb.yml）。

H2 版是测试世界的唯一来源（各自由 gen-*-test-schema.py 从迁移 / 设计 DDL 生成）；这里只做方言转换，
不另维护一份结构 —— 两份手写必然漂移。转换规则（都是 H2 能吃、MySQL 不认的写法）：
  CREATE ALIAS …                         → 去掉（H2 的 Java 函数别名）
  CREATE TRIGGER … CALL "java.Class"     → 换成等价的 MySQL 原生触发器 + 存储过程（NATIVE_TRIGGERS）
  H2_JSON_LENGTH(                        → JSON_LENGTH(
  (x IS JSON)                            → JSON_VALID(x)
  CHECK ((CASE c WHEN 'A' THEN TRUE …))  → CHECK (c IN ('A', …))（列为空时两边都放行）
  ALTER COLUMN c DROP NOT NULL           → 同一张表的合成一次 CALL t_nullable(表, 列…)，照库里现有定义 MODIFY
  ALTER COLUMN c SET DEFAULT CURRENT_TIMESTAMP → 默认值加括号
  ALTER COLUMN [IF EXISTS] a RENAME TO b → RENAME COLUMN a TO b
  约束 / 索引名超过 64 字符               → 截断 + 短哈希
  DELETE … WHERE … IN (SELECT … FROM 同表) → 子查询包一层派生表（MySQL 1093）
H2 版头部登记的「只在真 MySQL 上安装」的原生能力（Native capability absent / unavailable / trigger projection）
在这里同样缺省：它们启动时按描述文件逐项核对结构，只补一部分会被判为漂移、整个能力关掉，要装就得完整安装。
（这份库名以 shopt_ 开头，MapperSmokeTest 据此把它当作 H2 版的投影。）
产物用 `$$` 作语句分隔符（触发器体里有分号）。
用法：python3 backend/scripts/gen-mysql-test-schema.py [--check]
"""
import hashlib
import re
import sys
from pathlib import Path

RES = Path(__file__).resolve().parents[1] / "shop-app/src/test/resources"
SOURCES = ["schema-platform-test.sql", "schema-product-test.sql", "schema-test.sql",
           "schema-platform-test-after.sql", "schema-test-extra.sql"]
OUT = RES / "schema-mysql-test.sql"
# 平台服务库（发票）：主库之外的第二个数据源，单独一份
SERVICE_SOURCE = "schema-service-test.sql"
SERVICE_OUT = RES / "schema-service-mysql-test.sql"
HEADER = """-- 【自动生成，勿手改】由 backend/scripts/gen-mysql-test-schema.py 从 H2 测试建表脚本转换得到：
--   {sources}
-- 只在本机测试选 MySQL 时使用（SHOP_TEST_DB=mysql，见 application-mysqldb.yml）；结构以 H2 版为准。

"""


def split_statements(sql):
    """按语句切分：跳过注释与字符串里的分号"""
    out, buf, i, n = [], [], 0, len(sql)
    in_str = None
    while i < n:
        c = sql[i]
        if in_str:
            buf.append(c)
            if c == in_str:
                if i + 1 < n and sql[i + 1] == in_str:
                    buf.append(sql[i + 1])
                    i += 1
                else:
                    in_str = None
            elif c == "\\" and i + 1 < n:
                buf.append(sql[i + 1])
                i += 1
        elif c in ("'", '"', "`"):
            in_str = c
            buf.append(c)
        elif sql.startswith("--", i):
            j = sql.find("\n", i)
            j = n if j < 0 else j
            i = j
            continue
        elif sql.startswith("/*", i):
            j = sql.find("*/", i + 2)
            i = n if j < 0 else j + 2
            continue
        elif c == ";":
            stmt = "".join(buf).strip()
            if stmt:
                out.append(stmt)
            buf = []
        else:
            buf.append(c)
        i += 1
    tail = "".join(buf).strip()
    if tail:
        out.append(tail)
    return out


CASE_CHECK = re.compile(
    r"\(CASE\s+(\w+)\s+((?:WHEN\s+(?:'[^']*'|-?\d+)\s+THEN\s+TRUE\s+)+)"
    r"ELSE\s+CASE\s+WHEN\s+\1\s+IS\s+NULL\s+THEN\s+NULL\s+ELSE\s+FALSE\s+END\s+END\)", re.I)
IS_JSON = re.compile(r"\(\s*([\w.]+)\s+IS\s+JSON(?:\s+(OBJECT|ARRAY))?\s*\)", re.I)
LONG_NAME = re.compile(r"\b(CONSTRAINT|INDEX|KEY)\s+(`?)(\w{65,})\2", re.I)
ALTER_ADD_IF_ABSENT = re.compile(r"^(ALTER\s+TABLE\s+\w+\s+ADD\s+(?:COLUMN|CONSTRAINT))\s+IF\s+NOT\s+EXISTS\b", re.I)
CREATE_TABLE = re.compile(r"\s*CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?[`\"]?(\w+)[`\"]?\s*\((.*)\)", re.I | re.S)
COLUMN_START = re.compile(r"(?:^|,)\s*[`\"]?(\w+)[`\"]?\s+\w", re.M)
ADD_COLUMN_IF_ABSENT = re.compile(r"\s*ALTER\s+TABLE\s+(\w+)\s+ADD\s+COLUMN\s+IF\s+NOT\s+EXISTS\s+[`\"]?(\w+)", re.I)
SET_DEFAULT_NOW = re.compile(r"^(ALTER\s+TABLE\s+\w+\s+ALTER\s+COLUMN\s+\w+\s+SET\s+DEFAULT)\s+CURRENT_TIMESTAMP$", re.I)
DROP_NOT_NULL = re.compile(r"\s*ALTER\s+TABLE\s+(\w+)\s+ALTER\s+COLUMN\s+(\w+)\s+DROP\s+NOT\s+NULL\s*$", re.I)
RENAME_COLUMN = re.compile(r"^(ALTER\s+TABLE\s+\w+)\s+ALTER\s+COLUMN\s+(?:IF\s+EXISTS\s+)?(\w+)\s+RENAME\s+TO\s+(\w+)$", re.I)
ALTER_DROP_IF_EXISTS = re.compile(r"^(ALTER\s+TABLE\s+\w+\s+DROP\s+CONSTRAINT)\s+IF\s+EXISTS\b", re.I)
SELF_DELETE = re.compile(r"^DELETE\s+FROM\s+(\w+)\s+WHERE\s+(.*)$", re.I | re.S)


SEP = "\n$$\n"

# H2 的 Java 触发器（support/StoreRoleToGrantTrigger、RolePermsToPointsTrigger）的 MySQL 原生等价：
# 旧测试还按旧表写，触发器把它同步到新结构（门店授权 mch_grant、角色权限点 mch_role_point）
NATIVE_TRIGGERS = {
    "mch_store_role_to_grant": [
        """CREATE PROCEDURE t_store_role_revoke(IN p_account VARCHAR(64), IN p_store VARCHAR(64), IN p_role VARCHAR(64))
BEGIN
  UPDATE mch_grant SET status='REVOKED' WHERE actor_no=CONCAT('MCH:', p_account) AND resource_type='STORE'
     AND resource_no=p_store AND grant_kind='ROLE' AND role_code=p_role;
END""",
        """CREATE PROCEDURE t_store_role_grant(IN p_account VARCHAR(64), IN p_store VARCHAR(64), IN p_role VARCHAR(64))
proc: BEGIN
  DECLARE v_entity VARCHAR(64) DEFAULT NULL;
  DECLARE v_management VARCHAR(64) DEFAULT NULL;
  SELECT e.entity_no, e.management_no INTO v_entity, v_management FROM mch_store s
    JOIN mch_entity e ON e.entity_no=s.entity_no WHERE s.store_no=p_store AND s.deleted=0 LIMIT 1;
  IF v_entity IS NULL THEN LEAVE proc; END IF;
  IF v_management IS NULL OR TRIM(v_management)='' THEN
    SET v_management = LEFT(CONCAT('TG', v_entity), 64);
    INSERT INTO mch_group(tenant_no, management_no, name, owner_actor_no, status, bootstrap_source_account_no,
        auth_revision, created_at, updated_at)
      SELECT 'MAIN', v_management, 'test group', 'MCH:TEST', 'ACTIVE', 'TEST', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
      FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM mch_group WHERE management_no=v_management);
    UPDATE mch_entity SET management_no=v_management WHERE entity_no=v_entity;
  END IF;
  UPDATE mch_grant SET status='ACTIVE', valid_to=NULL, deleted=0 WHERE management_no=v_management
     AND actor_no=CONCAT('MCH:', p_account) AND resource_type='STORE' AND resource_no=p_store AND grant_kind='ROLE'
     AND role_code=p_role AND permission_code='';
  IF ROW_COUNT() = 0 THEN
    INSERT INTO mch_grant(tenant_no, grant_no, management_no, actor_no, resource_type, resource_no, grant_kind,
        role_code, permission_code, status, valid_from, authority_source_type, delegatable, created_at, updated_at)
      VALUES('MAIN', CONCAT('TG', LEFT(REPLACE(UUID(), '-', ''), 28)), v_management, CONCAT('MCH:', p_account), 'STORE',
        p_store, 'ROLE', p_role, '', 'ACTIVE', TIMESTAMP '2000-01-01 00:00:00', 'OWNER_ACCOUNT', 0,
        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);
  END IF;
END""",
        """CREATE TRIGGER mch_store_role_to_grant_ins AFTER INSERT ON mch_store_role FOR EACH ROW
BEGIN
  IF NEW.deleted IS NULL OR NEW.deleted = 0 THEN CALL t_store_role_grant(NEW.mch_account_no, NEW.store_no, NEW.role); END IF;
END""",
        """CREATE TRIGGER mch_store_role_to_grant_upd AFTER UPDATE ON mch_store_role FOR EACH ROW
BEGIN
  CALL t_store_role_revoke(OLD.mch_account_no, OLD.store_no, OLD.role);
  IF NEW.deleted IS NULL OR NEW.deleted = 0 THEN CALL t_store_role_grant(NEW.mch_account_no, NEW.store_no, NEW.role); END IF;
END""",
        """CREATE TRIGGER mch_store_role_to_grant_del AFTER DELETE ON mch_store_role FOR EACH ROW
BEGIN
  CALL t_store_role_revoke(OLD.mch_account_no, OLD.store_no, OLD.role);
END""",
    ],
    "mch_role_perms_to_points": [
        """CREATE PROCEDURE t_role_points_rebuild(IN p_entity VARCHAR(64), IN p_role VARCHAR(64), IN p_perms TEXT)
BEGIN
  DELETE FROM mch_role_point WHERE entity_no=p_entity AND role_code=p_role;
  INSERT INTO mch_role_point(entity_no, role_code, perm_code, granted_at, created_at, updated_at)
    SELECT DISTINCT p_entity, p_role, TRIM(j.code), CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
    FROM JSON_TABLE(CONCAT('["', REPLACE(REPLACE(REPLACE(REPLACE(p_perms, '[', ''), ']', ''), '"', ''), ',', '","'), '"]'),
         '$[*]' COLUMNS (code VARCHAR(128) PATH '$')) j
    WHERE TRIM(j.code) <> '';
END""",
        """CREATE TRIGGER mch_role_perms_to_points_ins AFTER INSERT ON mch_role FOR EACH ROW
BEGIN
  IF NEW.perms IS NOT NULL THEN CALL t_role_points_rebuild(NEW.entity_no, NEW.role_code, NEW.perms); END IF;
END""",
        """CREATE TRIGGER mch_role_perms_to_points_upd AFTER UPDATE ON mch_role FOR EACH ROW
BEGIN
  IF NEW.perms IS NOT NULL THEN
    IF NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.role_code <=> NEW.role_code) THEN
      DELETE FROM mch_role_point WHERE entity_no=OLD.entity_no AND role_code=OLD.role_code;
    END IF;
    CALL t_role_points_rebuild(NEW.entity_no, NEW.role_code, NEW.perms);
  END IF;
END""",
        """CREATE TRIGGER mch_role_perms_to_points_del AFTER DELETE ON mch_role FOR EACH ROW
BEGIN
  DELETE FROM mch_role_point WHERE entity_no=OLD.entity_no AND role_code=OLD.role_code;
END""",
    ],
}


# MySQL 改可空要重写整个列定义：类型、字符集、默认值照库里现有的拼
NULLABLE_PROCEDURE = """CREATE PROCEDURE t_nullable(IN p_table VARCHAR(64), IN p_columns TEXT)
BEGIN
  SET SESSION group_concat_max_len = 65535;
  SELECT CONCAT('ALTER TABLE `', p_table, '` ', GROUP_CONCAT(CONCAT('MODIFY COLUMN `', column_name, '` ', column_type,
      IF(character_set_name IS NULL, '', CONCAT(' CHARACTER SET ', character_set_name, ' COLLATE ', collation_name)),
      ' NULL', CASE WHEN column_default IS NULL THEN '' WHEN extra LIKE '%DEFAULT_GENERATED%'
        THEN CONCAT(' DEFAULT (', column_default, ')') ELSE CONCAT(' DEFAULT ', QUOTE(column_default)) END)
      SEPARATOR ', ')) INTO @t_nullable_sql
    FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=p_table
      AND FIND_IN_SET(column_name, p_columns);
  PREPARE t_nullable_stmt FROM @t_nullable_sql;
  EXECUTE t_nullable_stmt;
  DEALLOCATE PREPARE t_nullable_stmt;
END"""


def short(name):
    return name[:55] + "_" + hashlib.sha1(name.encode()).hexdigest()[:8]


def translate(stmt):
    head = stmt.lstrip()[:40].upper()
    if head.startswith("CREATE ALIAS"):
        return None
    if head.startswith("CREATE TRIGGER") and re.search(r'\bCALL\s+"', stmt):
        name = re.search(r"CREATE\s+TRIGGER\s+(?:IF\s+NOT\s+EXISTS\s+)?(\w+)", stmt, re.I).group(1).lower()
        if name not in NATIVE_TRIGGERS:
            raise SystemExit(f"H2 的 Java 触发器 {name} 没有 MySQL 等价物：在 NATIVE_TRIGGERS 里补一份")
        return SEP.join(NATIVE_TRIGGERS[name])
    s = stmt.replace("H2_JSON_LENGTH(", "JSON_LENGTH(")
    s = IS_JSON.sub(lambda m: f"(JSON_VALID({m.group(1)}) AND JSON_TYPE({m.group(1)}) = '{m.group(2).upper()}')"
                    if m.group(2) else f"JSON_VALID({m.group(1)})", s)
    s = CASE_CHECK.sub(lambda m: "(" + m.group(1) + " IN (" + ", ".join(
        re.findall(r"WHEN\s+('[^']*'|-?\d+)\s+THEN", m.group(2), re.I)) + "))", s)
    s = LONG_NAME.sub(lambda m: f"{m.group(1)} {m.group(2)}{short(m.group(3))}{m.group(2)}", s)
    # 可重放是 H2 那边要的；MySQL 库每次从空建，也不认这个写法
    s = ALTER_ADD_IF_ABSENT.sub(r"\1", s.lstrip())
    s = ALTER_DROP_IF_EXISTS.sub(r"\1", s)
    s = RENAME_COLUMN.sub(r"\1 RENAME COLUMN \2 TO \3", s)
    s = SET_DEFAULT_NOW.sub(r"\1 (CURRENT_TIMESTAMP)", s)
    m = SELF_DELETE.match(s)
    if m and re.search(r"\bFROM\s+" + m.group(1) + r"\b", m.group(2), re.I):
        t = m.group(1)
        s = f"DELETE FROM {t} WHERE id IN (SELECT id FROM (SELECT {t}.id FROM {t} WHERE {m.group(2)}) AS t_self)"
    return s


def already_there(stmt, tables):
    """「没有才加」的列，前面建表时已经有了就不能再加：H2 会跳过，MySQL 会报重复列。顺带记下每张表有哪些列"""
    created = CREATE_TABLE.match(stmt)
    if created:
        # 同一张表写了两次建表时，第二次不生效，以第一次的列为准
        tables.setdefault(created.group(1).lower(), {c.lower() for c in COLUMN_START.findall(created.group(2))})
        return False
    added = ADD_COLUMN_IF_ABSENT.match(stmt)
    if not added:
        return False
    columns = tables.setdefault(added.group(1).lower(), set())
    if added.group(2).lower() in columns:
        return True
    columns.add(added.group(2).lower())
    return False


def render_one(names):
    # 种子里有超出列宽的文案（H2 照收）：建表灌种子这一段放宽严格模式，末尾恢复会话默认
    parts = [HEADER.format(sources=", ".join(names)), "SET SESSION sql_mode = 'NO_ENGINE_SUBSTITUTION'" + SEP]
    tables, nullable = {}, {}
    for name in names:
        parts.append(f"-- ===== {name}\n")
        for stmt in split_statements((RES / name).read_text(encoding="utf-8")):
            if already_there(stmt, tables):
                continue
            relaxed = DROP_NOT_NULL.match(stmt)
            if relaxed:
                nullable.setdefault(relaxed.group(1), []).append(relaxed.group(2))
                continue
            t = translate(stmt)
            if t:
                parts.append(t + SEP)
    if nullable:
        parts.append(NULLABLE_PROCEDURE + SEP)
        parts += [f"CALL t_nullable('{table}', '{','.join(columns)}')" + SEP for table, columns in nullable.items()]
    parts.append("SET SESSION sql_mode = DEFAULT" + SEP)
    return "".join(parts)


def render():
    # V28 原生同步仅安装在 MySQL。旧混合库已有设计表和补充列。
    migration = RES.parents[3] / "shop-core/src/main/resources/db/n_trade/V28__trade_read_projections.sql"
    triggers = re.findall(r"(?ms)^CREATE TRIGGER .*?;", migration.read_text(encoding="utf-8"))
    removed = "\n".join(migration.with_name(name).read_text(encoding="utf-8") for name in (
        "V29__remove_category_fanout.sql", "V30__write_dine_key_from_intent.sql"))
    dropped = set(re.findall(r"DROP TRIGGER IF EXISTS (\w+);", removed))
    snapshot = migration.with_name("V32__snapshot_by_key.sql").read_text(encoding="utf-8")
    routine = snapshot.split("DELIMITER $$\n")[1].split("$$\nDELIMITER ;")[0]
    active = "".join(t[:-1] + SEP for t in triggers if t.split()[2] not in dropped)
    return render_one(SOURCES) + active + routine + SEP


def main():
    outputs = {OUT: render(), SERVICE_OUT: render_one([SERVICE_SOURCE])}
    if "--check" in sys.argv:
        stale = [p.name for p, t in outputs.items() if not p.exists() or p.read_text(encoding="utf-8") != t]
        print("✗ 过期：" + ", ".join(stale) + "（跑 python3 backend/scripts/gen-mysql-test-schema.py）" if stale
              else "✓ MySQL 测试建表脚本是最新的")
        sys.exit(1 if stale else 0)
    for p, t in outputs.items():
        p.write_text(t, encoding="utf-8")
        print(f"✓ 写出 {p.name}（{t.count(SEP)} 条语句）")


if __name__ == "__main__":
    main()
