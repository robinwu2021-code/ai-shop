#!/usr/bin/env python3
"""rehearse.sh 用的假数据：按表结构填必填列，指定的列用给的值。只写演练容器。"""
import pathlib, re, shlex, subprocess, sys
M = shlex.split(sys.argv[1]) + ['-N', '--default-character-set=utf8mb4']
def q(sql): return subprocess.run(M, input=sql, capture_output=True, text=True, check=True).stdout
cols = {}
for line in q("SELECT table_schema,table_name,column_name,data_type,column_type,is_nullable,column_default IS NULL,extra,"
              "COALESCE(character_maximum_length,0) FROM information_schema.columns WHERE table_schema IN ('n_industry','n_trade_full')"
              " ORDER BY 1,2,ordinal_position").splitlines():
    s, t, *c = line.split('\t'); cols.setdefault((s, t), []).append(c)
out, seq = ['SET NAMES utf8mb4;'], [0]
def add(db, table, **given):
    seq[0] += 1; row = {}
    for name, kind, ctype, nullable, nodef, extra, size in cols[(db, table)]:
        if name in given: row[name] = given.pop(name); continue
        if nullable == 'YES' or nodef == '0' or 'auto_increment' in extra or 'GENERATED' in extra: continue
        row[name] = {'json': '{}', 'date': '2026-12-01', 'datetime': '2026-12-01 01:00:00', 'timestamp': '2026-12-01 01:00:00'}.get(kind) \
            or (1 if kind in ('int', 'bigint', 'tinyint', 'smallint', 'decimal') else ('a' * 64 if ctype == 'char(64)' else f'{name[:6]}{seq[0]}'[:int(size) or 9]))
    assert not given, (table, given)
    val = lambda v: 'NULL' if v is None else str(v) if isinstance(v, (int, float)) else "'" + str(v).replace("'", "''") + "'"
    out.append(f"INSERT INTO {db}.{table} ({','.join('`%s`' % k for k in row)}) VALUES ({','.join(map(val, row.values()))});")
I, T = 'n_industry', 'n_trade_full'
# 主体号从 qa-bindings.sh 取，不在这里另写一份
E = re.search(r"entity_no='(\w+)'", pathlib.Path('qa-bindings.sh').read_text()).group(1)
key = dict(tenant_no='MAIN', entity_no=E)
def order(no, ap, status, task, tstatus, **kw):
    add(I, 'bty_work_order', **key, work_order_no=no, store_no='S1', appointment_no=ap, status=status, scope_revision=1, scope_frozen=0, **kw)
    done = 1 if tstatus == 'DONE' else 0
    add(I, 'bty_service_task', **key, task_no=task, work_order_no=no, scope_revision=1, qty=1, done_qty=done, voided_qty=0, status=tstatus, binding_revision=1 if no[:5] != 'WOOLD' else 0)
# 正常的：有新预约、绑了零售单
for n in (1, 2, 3):
    add(I, 'bty_source_allocation_guard', **key, guard_no=f'G{n}', source_kind='STORE_ORDER', source_no=f'OS{n}', source_line_ref='L1', source_qty=1, allocated_qty=1, admission_kind='STORE_SALE')
add(I, 'bty_appointment', **key, appointment_no='AP1', store_no='S1', status='ARRIVED', deposit_minor=0)
add(I, 'bty_appointment', **key, appointment_no='AP2', store_no='S1', status='CONFIRMED')
add(I, 'bty_appointment_item', **key, appointment_no='AP1', appointment_item_no='AI1', status='CONFIRMED')
add(I, 'rsv_booking', **key, hold_no='H1', store_no='S1', source_type='APPOINTMENT', source_no='AP1', status='CONFIRMED')
order('WOLIVE', 'AP1', 'OPEN', 'TKLIVE', 'PENDING')
order('WOWALK', None, 'OPEN', 'TKWALK', 'PENDING')
# 与 qa-bindings.sh 认的那两条一样
for i, tag in ((1, 'L'), (3, 'B')):
    add(I, 'bty_trade_binding', **key, id=i, binding_no=f'BDQA81{tag}1217', created_by=f'QA81{tag}1217', task_no=f'TKQA81{tag}1217', binding_revision=1, source_kind='STORE_ORDER', source_no=f'OQ{tag}',
        source_line_ref='L1', qty=1, admission_kind='MANUAL_OFFLINE', customer_kind='USER', buyer_no='U1', manual_source_revision=1, manual_source_hash='b' * 64)
    order(f'WOQA{tag}', None, 'FINISHED', f'TKQA81{tag}1217', 'DONE', started_at='2026-12-17 01:00:00', finished_at='2026-12-17 02:00:00')
for n in (1, 2, 3):
    add(I, 'bty_trade_binding', **key, id=10 + n, binding_no=f'BD{n}', task_no=f'TK{n}', binding_revision=1, source_kind='STORE_ORDER', source_no=f'OS{n}', source_line_ref='L1', qty=1, admission_kind='STORE_SALE')
add(I, 'bty_service_submission', **key, submission_no='SB1', trade_state='PAID', trade_paid_minor=70, trade_paid_amount=70, store_order_no='OS1', work_order_no='WOLIVE', store_no='S1')
# 预约只在旧表里的 4 张
for n, day in ((1, '2026-11-30'), (2, '2026-11-30'), (3, '2026-12-03'), (4, '2026-12-03')):
    order(f'WOOLD{n}', f'APOLD{n}', 'OPEN', f'TKOLD{n}A', 'PENDING', created_at=day + ' 01:00:00')
    add(T, 'ord_appointment', **key, appointment_no=f'APOLD{n}', store_no='S1', status='ARRIVED')
    add(T, 'ord_appointment_item', **key, appointment_no=f'APOLD{n}', appointment_item_no=f'AIOLD{n}')
    add(T, 'ord_appointment_revision', **key, appointment_no=f'APOLD{n}', arrangement_revision=1)
    add(T, 'rsv_booking', **key, hold_no=f'HOLD{n}', store_no='S1', source_type='APPOINTMENT', source_no=f'APOLD{n}')
    add(T, 'rsv_booking_unit', **key, hold_no=f'HOLD{n}', unit_no=f'UN{n}', bucket_no=f'BK{n}')
    add(T, 'rsv_resource_bucket', **key, bucket_no=f'BK{n}', resource_no='R1')
add(T, 'rsv_resource', **key, resource_no='R1')
add(T, 'bty_appointment_operation', **key, operation_no='OP1', deleted=0)
# 旧柜台单两张：一张没付，一张付了没退
for n, st in ((1, 'WAIT_PAY'), (2, 'FULFILLING')):
    add(T, 'ord_store_order', tenant_no='MAIN', store_order_no=f'OM{n}', status=st, admission_kind='MANUAL_OFFLINE', pay_amount=100, deleted=0)
# 执行围栏的取值约束很长，只为有 2 行可丢，造数据时暂时放开
names = q("SELECT table_name,constraint_name FROM information_schema.table_constraints WHERE constraint_schema='n_industry' AND table_name='bty_service_execution_fence' AND constraint_type='CHECK'").splitlines()
off = [f"ALTER TABLE n_industry.{a} ALTER CHECK {b} NOT ENFORCED;" for a, b in (x.split('\t') for x in names)]
for n in (1, 2): add(I, 'bty_service_execution_fence', **key)
r = subprocess.run(M, input='\n'.join(off + out), capture_output=True, text=True)
if r.returncode: sys.exit('造数据失败：' + r.stderr + '\n' + out[int(re.search(r'line (\d+)', r.stderr).group(1)) - len(off) - 1])
