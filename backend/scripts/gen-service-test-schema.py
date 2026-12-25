#!/usr/bin/env python3
"""把平台服务库里发票、图片记账用到的表转成 H2（MODE=MySQL）能反复执行的建表脚本。

来源：invoice-domain 测试资源里 db/n_service 的全部 V<n>__*.sql，按版本号从小到大读；
图片记账 file_media_asset 直接取设计建表语句 12-n_service.sql。
产物：shop-app/src/test/resources/schema-service-test.sql，由 h2db profile 里发票数据源的
JDBC 地址用 INIT=RUNSCRIPT 加载。H2 内存库会跨 Spring 上下文存活、脚本会被每个新连接重放，
所以产物必须幂等：一律 CREATE TABLE IF NOT EXISTS，各版本的 ALTER 在这里先合进表定义。
不认识的语句一律报错，不跳过：跳过就会少列，测试要到用上那一列才红。

用法：python3 backend/scripts/gen-service-test-schema.py          # 生成
      python3 backend/scripts/gen-service-test-schema.py --check  # 只比对，不一致返回 1
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "backend/invoice/invoice-domain/src/test/resources/db/n_service"
OUT = ROOT / "backend/shop-app/src/test/resources/schema-service-test.sql"
DESIGN = ROOT / "docs/technical/design/schema/ddl/12-n_service.sql"
# 主应用按默认配置绑到服务库、测试也要在服务库里有的非发票表
DESIGN_TABLES = ["file_media_asset"]

# 脚本里有、但主应用的测试服务库不建的表：通知投递与开通代办，由 invoice-domain 直接用这些脚本建库来测
SKIPPED_TABLES = {"notify_message", "notify_delivery", "ivc_channel_request"}

CREATE = re.compile(r"CREATE TABLE `(\w+)` \(\n(.*)\n\) (?:COMMENT|ENGINE)=.*", re.S)
ALTER = re.compile(r"ALTER TABLE `(\w+)` (.*)", re.S)


def scripts():
    found = {}
    for path in SRC.glob("*.sql"):
        m = re.match(r"V(\d+)__\w+\.sql$", path.name)
        if not m or int(m.group(1)) in found:
            raise SystemExit(f"版本号认不出或重复：{path.relative_to(ROOT)}")
        found[int(m.group(1))] = path
    return [found[v] for v in sorted(found)]


def statements(sql):
    """去掉整行注释，按引号外的分号切开。"""
    sql = "\n".join(l for l in sql.split("\n") if not l.lstrip().startswith("--"))
    parts = re.findall(r"(?:'(?:[^']|'')*'|[^';])+", sql)
    return [p.strip() for p in parts if p.strip()]


def is_line(prefix):
    return lambda line: re.match(prefix, line.strip()) is not None


def alter(lines, table, action):
    """把一条 ALTER 合进表定义；找不到要改的那一行也报错。"""
    drop_index = re.match(r"DROP INDEX `(\w+)`$", action)
    drop_column = re.match(r"DROP COLUMN `(\w+)`$", action)
    add_line = re.match(r"ADD (UNIQUE KEY `\w+` \(.*\)|CONSTRAINT `\w+` CHECK \(.*\))$", action)
    add_column = re.match(r"ADD COLUMN (`\w+` .*?)(?: AFTER `(\w+)`)?$", action, re.S)
    if drop_index or drop_column:
        gone = is_line(r"(?:UNIQUE )?KEY `%s` " % drop_index.group(1) if drop_index
                       else r"`%s` " % drop_column.group(1))
        kept = [l for l in lines if not gone(l)]
        if len(kept) != len(lines) - 1:
            raise SystemExit(f"找不到要删的索引或列：ALTER TABLE {table} {action}")
        return kept
    if add_line:
        return lines + ["  " + add_line.group(1)]
    if add_column:
        after = is_line(r"`%s` " % add_column.group(2) if add_column.group(2) else r"`")
        at = [i for i, l in enumerate(lines) if after(l)]
        if not at:
            raise SystemExit(f"找不到要接在后面的列：ALTER TABLE {table} {action}")
        return lines[:at[-1] + 1] + ["  " + add_column.group(1)] + lines[at[-1] + 1:]
    raise SystemExit(f"脚本里有本生成器不认识的写法：ALTER TABLE {table} {action}")


def apply(defs, path):
    for statement in statements(path.read_text()):
        create, change = CREATE.fullmatch(statement), ALTER.fullmatch(statement)
        if create:
            defs[create.group(1)] = [line.rstrip(",") for line in create.group(2).split("\n")]
        elif change and change.group(1) in defs:
            defs[change.group(1)] = alter(defs[change.group(1)], change.group(1), change.group(2).strip())
        else:
            raise SystemExit(f"{path.name} 里有本生成器不认识的写法：{statement[:120]}")


def design_tables():
    sql = DESIGN.read_text()
    found = {}
    for name in DESIGN_TABLES:
        m = re.search(r"CREATE TABLE `%s` \((.*?)\n\) ENGINE=" % name, sql, re.S)
        if not m:
            raise SystemExit(f"{DESIGN.relative_to(ROOT)} 里没有 {name}")
        found[name] = [line.rstrip(",") for line in m.group(1).strip("\n").split("\n")]
    return found


def h2_line(line):
    line = re.sub(r" COMMENT '(?:[^']|'')*'", "", line)
    line = line.replace(" unsigned", "")
    line = re.sub(r"\bjson\b", "TEXT", line)   # H2 的 JSON 列不接受带引号的字符串写入；与主库测试脚本同一取法
    line = re.sub(r"^(\s*)CONSTRAINT `\w+` CHECK .*$", "", line)   # CHECK 留给真 MySQL 的测试
    return line


def render(defs):
    out = ["-- 【自动生成，勿手改】由 backend/scripts/gen-service-test-schema.py 生成。",
           "-- 平台服务库里发票、图片记账用到的表，H2（MODE=MySQL）版；每个新连接都会重放，必须幂等。", ""]
    for name, lines in defs.items():
        body = [h2_line(l) for l in lines]
        out.append(f"CREATE TABLE IF NOT EXISTS `{name}` (")
        out.append(",\n".join(l for l in body if l.strip()))
        out.append(");\n")
    return "\n".join(out)


def main():
    defs = {}
    for path in scripts():
        apply(defs, path)
    for name in SKIPPED_TABLES:
        del defs[name]
    defs.update(design_tables())
    text = render(defs)
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text() != text:
            print(f"✗ {OUT.relative_to(ROOT)} 与 db/n_service 对不上：重跑 backend/scripts/gen-service-test-schema.py")
            return 1
        print(f"✓ {OUT.relative_to(ROOT)} 是最新的（{len(defs)} 张表）")
        return 0
    OUT.write_text(text)
    print(f"wrote {OUT.relative_to(ROOT)}: {len(defs)} tables")
    return 0


if __name__ == "__main__":
    sys.exit(main())
