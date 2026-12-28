#!/usr/bin/env python3
"""由设计 DDL 生成「交易库按设计结构单独建」的 MySQL 测试建表脚本（TDD-交易域旧库配置清理 R5-2 / C4）。

shop-app 场景测试的主库仍由旧主库迁移链生成，同名交易表（ord_pay_group 等）是旧结构；设计路径（rsv_*、ord_visit、
生成的 store.mapper 交易组）要在设计结构上测。这里把 docs/technical/design/schema/ddl/05-n_trade.sql 原样转成
测试脚本：去掉建库与 USE，语句分隔符换成 `$$`（与 MysqlTestDatabaseContextCustomizerFactory 的脚本约定一致）。
测试设 SHOP_TEST_TRADE_DB=separate（或上下文属性 shop.test.trade-db=separate）时，交易句柄绑到用它建的独立库。

    python3 backend/scripts/gen-trade-design-test-schema.py           # 重新生成
    python3 backend/scripts/gen-trade-design-test-schema.py --check   # 只比对，不一致退出码 1
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DDL = ROOT / 'docs/technical/design/schema/ddl/05-n_trade.sql'
OUT = ROOT / 'backend/shop-app/src/test/resources/schema-trade-design-mysql-test.sql'
HEADER = """-- 【自动生成，勿手改】由 backend/scripts/gen-trade-design-test-schema.py 从设计 DDL 转换得到：
--   docs/technical/design/schema/ddl/05-n_trade.sql
-- 只在测试的交易库单独建时使用（SHOP_TEST_TRADE_DB=separate，见 MysqlTestDatabaseContextCustomizerFactory）。

SET SESSION sql_mode = 'NO_ENGINE_SUBSTITUTION'
$$
"""


def render():
    text = DDL.read_text(encoding='utf-8')
    text = re.sub(r'(?m)^(CREATE DATABASE|USE) .*$\n?', '', text)
    # 每条 CREATE TABLE 以 「) ENGINE=… ;」 结尾；只换这些语句尾的分号，注释里的分号不动
    text = re.sub(r'(?m)^(\) ENGINE=.*);\s*$', r'\1\n$$', text)
    text = text.replace("DELIMITER $$\n", "").replace("DELIMITER ;\n", "")
    return HEADER + text.strip() + '\n'


want = render()
if '--check' in sys.argv:
    have = OUT.read_text(encoding='utf-8') if OUT.exists() else ''
    if have != want:
        print('schema-trade-design-mysql-test.sql 与 05-n_trade.sql 不一致：python3 backend/scripts/gen-trade-design-test-schema.py')
        sys.exit(1)
    print('✓ 交易设计结构测试脚本与 05-n_trade.sql 一致')
    sys.exit(0)
OUT.write_text(want, encoding='utf-8')
print('wrote %s (%d tables)' % (OUT.relative_to(ROOT), want.count('CREATE TABLE')))
