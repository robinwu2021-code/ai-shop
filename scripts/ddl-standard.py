#!/usr/bin/env python3
"""按全库字段标准改写、核对建表语句（docs/technical/design/数据库设计/02-命名与字段规范.md §3、§4）。

    python3 scripts/ddl-standard.py            # 按 TARGETS 就地改写
    python3 scripts/ddl-standard.py --check    # 只核对，有不合标准的退出码 1
    python3 scripts/ddl-standard.py --alter 现场结构.sql --only fnb_,ind_   # 由现场结构生成对齐的 ALTER

一个库对齐时，把它的设计稿与测试建表脚本加进 TARGETS；没对齐的库先不加。
只认 SHOW CREATE TABLE / mysqldump 风格：一列一行，反引号列名。
不自动改的：毫秒整数改时间、长文本改 json（会影响代码读写），逐库单独处理。
"""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INDUSTRY = ('fnb_', 'ind_', 'bty_', 'rsv_')
# 没有代码用、下一批就删的表（美业任务清单 3.16），不对齐
RETIRING = {'bty_service_execution_fence', 'bty_service_execution_stock_intent', 'bty_source_observation'}
TARGETS = {
    'docs/technical/design/schema/ddl/06-n_industry.sql': INDUSTRY,
    'docs/technical/design/schema/retail-ddl/food-industry-tables.sql': INDUSTRY,
    'backend-plugins/shop-industry-food/food-core/src/test/resources/db/n_industry/V1__industry_design.sql': INDUSTRY,
    'backend-plugins/shop-industry-food/food-core/src/test/resources/db/n_industry/V2__industry_supplement.sql': INDUSTRY,
    'backend-plugins/shop-industry-beauty/beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql': INDUSTRY,
}
BIN = 'CHARACTER SET utf8mb4 COLLATE utf8mb4_bin'
TABLE_COLLATION = 'utf8mb4_0900_ai_ci'
SHORT_NO = {'tenant_no', 'entity_no', 'store_no'}
NOW = 'CURRENT_TIMESTAMP(3)'
FIXED = {  # 列名 -> (类型与约束, 缺注释时的注释)
    'id': ('bigint unsigned NOT NULL AUTO_INCREMENT', '主键，自增'),
    'tenant_no': (f"varchar(32) {BIN} NOT NULL DEFAULT 'MAIN'", '租户号，一期为 MAIN'),
    'created_at': (f'datetime(3) NOT NULL DEFAULT {NOW}', '创建时间'),
    'created_by': ('varchar(64) DEFAULT NULL', '创建人'),
    'updated_at': (f'datetime(3) NOT NULL DEFAULT {NOW} ON UPDATE {NOW}', '更新时间，每次修改自动更新'),
    'updated_by': ('varchar(64) DEFAULT NULL', '更新人'),
    'version': ("bigint NOT NULL DEFAULT '0'", '乐观锁版本号，每次修改加 1'),
    'deleted': ("tinyint NOT NULL DEFAULT '0'", '逻辑删除：0 = 正常，1 = 已删除'),
}
COMMON = {'entity_no': '主体编号', 'store_no': '门店编号'}
# 原来没有注释、或注释只是把列名抄了一遍的列与表（含义取自读写它的代码）
COLUMN_COMMENTS = {
    'fnb_kds_voice_command': {
        'station_no': '工位编号', 'command_no': '语音指令编号', 'action': '动作', 'status': '状态',
        'source_version': '发起时工位的版本号', 'reason': '原因', 'device_no': '目标设备编号', 'voice_text': '播报内容',
        'requested_by': '发起人', 'request_key': '请求键，同一发起人同一键只受理一次', 'request_hash': '请求内容摘要，同键重放时比对',
        'claim_actor': '领取人', 'lease_token': '领取令牌', 'lease_until': '领取到期时间', 'response_code': '设备回执码'},
    'fnb_capacity_claim': {
        'claim_no': '占用编号', 'slot_no': '出餐时段编号', 'source_no': '占用来源编号', 'quantity': '占用数量',
        'status': '状态：RESERVED 已占用、CONSUMED 已消耗、RELEASED 已释放', 'batch_no': '下单批次编号'},
    'fnb_service_slot': {
        'slot_no': '出餐时段编号', 'starts_at': '开始时间', 'ends_at': '结束时间', 'order_cutoff_at': '下单截止时间',
        'dispatch_at': '下厨时间', 'capacity': '可接数量', 'reserved_qty': '已占用数量', 'consumed_qty': '已消耗数量',
        'unit': '数量单位', 'status': '状态'},
    'fnb_station': {'station_no': '工位编号', 'name': '工位名称', 'station_type': '工位类型', 'enabled': '是否启用：1 是，0 否',
                    'published_revision_no': '已发布的配置修订编号'},
    'fnb_reservation': {'request_key': '请求键，同一门店同一键只受理一次', 'request_hash': '请求内容摘要，同键重放时比对'},
    'fnb_reservation_table': {'reservation_no': '订位编号', 'table_no': '桌台编号'},
    'bty_reception_operation': {
        'operation_no': '接待操作编号', 'actor_no': '操作人编号', 'actor_realm': '操作人所在的登录端', 'actor_kind': '操作人账号类型',
        'endpoint': '受理的接口编号，如 BAPI-032', 'action': '动作：CHECK_IN 到店签到、RECEIVE_WALK_IN 直客接待、OPEN_WORK_ORDER 开工单、'
        'RECEPTION_EXCEPTION 接待异常处理、CLAIM_GUEST 临客认领', 'key_hash': '请求键摘要，同一操作人同一接口同一键只受理一次',
        'request_hash': '请求内容摘要，同键重放时比对', 'appointment_no': '预约单号；没有预约的为空', 'work_order_no': '开出的工单号；还没开单为空',
        'identity_kind': '顾客身份类型：USER 会员、GUEST 临客', 'identity_ref': '顾客身份引用：用户号或临客号',
        'appointment_operation_no': '推进预约时的预约操作编号', 'derived_key_hash': '推进后续步骤用的派生请求键摘要',
        'frozen_payload': '受理时冻结的请求内容，恢复时按它继续', 'result': '成功后的结果，重放时原样返回', 'next_retry_at': '下次重试时间',
        'lease_until': '恢复任务的租约到期时间', 'failure_code': '失败原因码'},
    'bty_arrival_challenge': {
        'challenge_no': '挑战码编号', 'code': '一次性到店码，随机生成', 'issued_at': '发出时间', 'expires_at': '到期时间', 'actor_no': '发码店员编号',
        'actor_realm': '发码人所在的登录端', 'actor_kind': '发码人账号类型', 'key_hash': '请求键摘要，同一店员同一键只发一次'},
    'bty_guest_claim_receipt': {
        'guest_no': '临客号', 'claim_revision': '认领后的临客登记版本', 'user_no': '认领到的用户号',
        'owner_receipt_hash': '认领结果的摘要，重放时比对', 'recorded_at': '记录时间'},
    'bty_work_order': {
        'identity_kind': '开单时的顾客身份类型：USER 会员、GUEST 临客', 'identity_ref': '开单时的顾客身份引用：用户号或临客号',
        'source_reception_operation_no': '开出本工单的接待操作编号', 'appointment_arrangement_revision': '开单时的预约安排版本；没有预约的为空',
        'frozen_scope': '开单时冻结的服务范围'},
    'bty_trade_binding': {'admission_kind': '准入方式：STORE_SALE 零售门店订单；LEGACY_FUNDED、MANUAL_OFFLINE 只在旧行上'},
    'bty_source_allocation_guard': {'admission_kind': '准入方式：STORE_SALE 零售门店订单；LEGACY_FUNDED、MANUAL_OFFLINE 只在旧行上'},
}
TABLE_COMMENTS = {'fnb_kds_voice_command': '厨显语音指令', 'fnb_capacity_claim': '出餐时段的数量占用', 'fnb_service_slot': '出餐时段与可接数量'}
# 整表补公共列：原主键改成唯一键
SURROGATE_ID = {'fnb_kds_voice_command': ('command_no', 'uk_kds_voice_command')}

TABLE = re.compile(r'(CREATE TABLE (?:IF NOT EXISTS )?`(\w+)` \(\n)(.*?)(\n\)[^;]*;)', re.S)
COL = re.compile(r'^  `(\w+)` (.+?)(,?)$')
COMMENT = re.compile(r" COMMENT ('(?:[^'\\]|\\.|'')*')$")


def fix_text(text):
    """还原被存坏的中文：latin1 连接写入的 utf8（.61 的 mysqlw 默认如此）。不是乱码就原样返回。"""
    try:
        raw = b''.join(c.encode('latin1') if ord(c) < 256 else c.encode('cp1252') for c in text)
        fixed = raw.decode('utf-8')
    except (UnicodeEncodeError, UnicodeDecodeError):
        return text
    return fixed


def column(table, name, spec):
    """一列的标准写法；spec 不含列名与行尾逗号。"""
    m = COMMENT.search(spec)
    comment, body = (m.group(1), spec[:m.start()]) if m else (None, spec)
    text = FIXED[name][1] if name in FIXED else COMMON.get(name)
    text = COLUMN_COMMENTS.get(table, {}).get(name, text)
    if name in FIXED:
        body = FIXED[name][0]
    elif 'GENERATED ALWAYS' not in body:
        if re.search(r'(^|_)(status|state)$', name):
            body = re.sub(r'^varchar\((\d+)\)', lambda x: 'varchar(24)' if int(x.group(1)) < 24 else x.group(0), body)
        if name.endswith('_no') and body.startswith('varchar('):
            width = 32 if name in SHORT_NO else max(64, int(re.match(r'varchar\((\d+)', body).group(1)))
            rest = re.sub(r'^varchar\(\d+\)( CHARACTER SET \w+)?( COLLATE \w+)?', '', body)
            body = f'varchar({width}) {BIN}{rest}'
        if name.endswith('_at'):
            body = re.sub(r'^(datetime|timestamp)(\(\d\))?(?= |$)( NULL(?= ))?', 'datetime(3)', body)
        if name == 'currency':
            body = re.sub(r'^varchar\(\d+\)', 'char(3)', body)
    if text and (comment is None or comment == f"'{name}'"):
        comment = "'" + text + "'"
    return body + (f' COMMENT {comment}' if comment else '')


def table(name, inner, tail):
    lines = inner.split('\n')
    cols = [COL.match(x).group(1) for x in lines if COL.match(x)]
    if name in SURROGATE_ID and 'id' not in cols:
        old, key = SURROGATE_ID[name]
        last = max(i for i, x in enumerate(lines) if COL.match(x))
        lines[last + 1:last + 1] = [f'  `{c}` {FIXED[c][0]},' for c in ('created_by', 'updated_at', 'updated_by') if c not in cols]
        lines = [f'  UNIQUE KEY `{key}` (`{old}`)' + (',' if x.endswith(',') else '') if x.startswith(f'  PRIMARY KEY (`{old}`)') else x
                 for x in lines]
        at = next(i for i, x in enumerate(lines) if x.startswith(f'  UNIQUE KEY `{key}`'))
        lines.insert(at, '  PRIMARY KEY (`id`),')
        lines.insert(0, f"  `id` {FIXED['id'][0]},")
    out = []
    for x in lines:
        m = COL.match(x)
        out.append(f'  `{m.group(1)}` {column(name, m.group(1), m.group(2))}{m.group(3)}' if m else x)
    tail = tail.replace(' COLLATE=utf8mb4_bin', f' COLLATE={TABLE_COLLATION}')
    if name in TABLE_COMMENTS and ' COMMENT=' not in tail:
        tail = tail[:-1] + f" COMMENT='{TABLE_COMMENTS[name]}';"
    return '\n'.join(out), tail


def rewrite(sql, prefixes):
    def one(m):
        if not m.group(2).startswith(prefixes) or m.group(2) in RETIRING:
            return m.group(0)
        inner, tail = table(m.group(2), m.group(3), m.group(4))
        return m.group(1) + inner + tail
    return TABLE.sub(one, sql)


def alter(sql, prefixes, reverse=False):
    """由现场结构生成对齐（或回退）的 ALTER；只列有变化的列；存坏的中文注释一并还原。"""
    out = []
    for m in TABLE.finditer(sql):
        name = m.group(2)
        if not name.startswith(prefixes) or name in RETIRING:
            continue
        inner, tail = table(name, '\n'.join(map(fix_text, m.group(3).split('\n'))), fix_text(m.group(4)))
        a, b = (m.group(3), m.group(4)), (inner, tail)
        if reverse:
            a, b = b, a
        old = {c.group(1): c.group(2) for c in map(COL.match, a[0].split('\n')) if c}
        new = {c.group(1): c.group(2) for c in map(COL.match, b[0].split('\n')) if c}
        ops = [f'DROP COLUMN `{c}`' for c in old if c not in new]
        if 'id' in new and 'id' not in old:
            k, uk = SURROGATE_ID[name]
            ops += ['DROP PRIMARY KEY', f"ADD COLUMN `id` {new['id']} FIRST", 'ADD PRIMARY KEY (`id`)', f'ADD UNIQUE KEY `{uk}` (`{k}`)']
        if 'id' in old and 'id' not in new:
            k, uk = SURROGATE_ID[name]
            ops += ['DROP PRIMARY KEY', f'DROP KEY `{uk}`', f'ADD PRIMARY KEY (`{k}`)']
        ops += [f'ADD COLUMN `{c}` {v}' for c, v in new.items() if c not in old and c != 'id']
        ops += [f'MODIFY COLUMN `{c}` {v}' for c, v in new.items() if c in old and old[c] != v]
        # 表默认排序规则写在最前：不写排序规则的列（created_by 等）按它定
        collation = [re.search(r' COLLATE=(\w+)', x) for x in (a[1], b[1])]
        if all(collation) and collation[0].group(1) != collation[1].group(1):
            ops.insert(0, f'DEFAULT CHARACTER SET utf8mb4 COLLATE {collation[1].group(1)}')
        comment = [re.search(r" COMMENT='(.*)'", x) for x in (a[1], b[1])]
        if (comment[0] and comment[0].group(1)) != (comment[1] and comment[1].group(1)):
            ops.append(f"COMMENT='{comment[1].group(1) if comment[1] else ''}'")
        if ops:
            out.append(f'ALTER TABLE `{name}`\n  ' + ',\n  '.join(ops) + ';')
    # 必须声明字符集：mysqlw 默认 latin1，不写这句中文注释又会存坏
    return 'SET NAMES utf8mb4;\n\n' + '\n\n'.join(out) + '\n'


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--check', action='store_true')
    ap.add_argument('--alter')
    ap.add_argument('--reverse', action='store_true')
    ap.add_argument('--only', default=','.join(INDUSTRY))
    a = ap.parse_args()
    if a.alter:
        sys.stdout.write(alter(Path(a.alter).read_text(encoding='utf-8'), tuple(a.only.split(',')), a.reverse))
        return 0
    bad = 0
    for f, prefixes in TARGETS.items():
        p = ROOT / f
        old = p.read_text(encoding='utf-8')
        new = rewrite(old, prefixes)
        if old != new:
            n = sum(x != y for x, y in zip(old.split('\n'), new.split('\n')))
            print(('不合标准：' if a.check else '已改写：') + f'{f}（约 {n} 行）')
            bad += 1
            if not a.check:
                p.write_text(new, encoding='utf-8')
    if not bad:
        print(f'✓ {len(TARGETS)} 份建表语句符合字段标准')
    return 1 if a.check and bad else 0


if __name__ == '__main__':
    sys.exit(main())
