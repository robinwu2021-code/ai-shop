#!/usr/bin/env python3
"""MySQL 9 并发写对照。只在本进程创建的禁网实例执行。依赖 PyMySQL。"""
import argparse
import importlib.util
import math
import statistics
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pymysql

spec = importlib.util.spec_from_file_location('ddl', Path(__file__).with_name('check-ddl-vs-flyway.py'))
ddl = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ddl)
TRADE = ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_trade'
# 旧版送审在八并发下曾耗尽 16 次尝试。仅压测为收集全批结果而重试，计时包含退避。
MAX_ATTEMPTS = 64
BEAUTY = ddl.ROOT / 'backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty'


def connect(server, db):
    conn = pymysql.connect(unix_socket=server.socket, user='root', database=db, autocommit=True)
    with conn.cursor() as c:
        c.execute("SET SESSION innodb_lock_wait_timeout=3")
    return conn


def prepare(server, domain, version, suffix=''):
    db = domain + str(version) + suffix
    server.run(f"CREATE DATABASE {db} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci")
    paths = ddl.migrations(TRADE if domain == 'trade' else BEAUTY)
    assert any(v == (version,) for v, _ in paths)
    server.run('\n'.join(p.read_text() for v, p in paths if v <= (version,)), db)
    if domain == 'trade':
        server.run("""
            INSERT INTO prd_category(category_no,name) VALUES ('C','Tea'),('D','Coffee');
            INSERT INTO prd_goods(goods_no,store_no,entity_no,category_no)
              WITH RECURSIVE seq(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM seq WHERE i<100)
              SELECT CONCAT('G',i),'S','E','C' FROM seq;
            INSERT INTO prd_sku(id,entity_no,sku_no,goods_no,market,price)
              SELECT id,'E',goods_no,goods_no,'TW',1 FROM prd_goods;
        """, db)
    else:
        server.run("""
            INSERT INTO rsv_resource(entity_no,resource_no,resource_type,personnel_no,name,capacity,status)
              VALUES ('E','R','STAFF','P','Technician',1,'ACTIVE');
        """, db)
    return db


def statements(case, key, worker, confirmed, inline_key=False, capacity=False):
    if case == 'rename':
        return [f"UPDATE prd_category SET name='{key}' WHERE category_no='C'"]
    if case == 'price':
        return [f"""UPDATE prd_sku SET price=price+1,version=version+1 WHERE tenant_no='MAIN' AND id={worker+1}
                     AND entity_no='E' AND sku_no='G{worker+1}' AND goods_no='G{worker+1}' AND market='TW' AND deleted=0"""]
    if case == 'goods':
        return [f"INSERT INTO prd_goods(goods_no,store_no,entity_no,category_no) VALUES ('{key}','S','E','C')",
                f"UPDATE prd_goods SET category_no='D' WHERE goods_no='{key}'"]
    if case in ('dine', 'postpay'):
        # 行业后付点菜单含支付组、行号，结账时才写来源批次。dine 保留原来源行压测口径。
        if case == 'postpay':
            item = (f"INSERT INTO ord_item(store_order_no,pay_group_no,line_no,goods_no,sku_no,qty) "
                    f"VALUES ('{key}','{key}','L{key}','G','K',1)")
        else:
            item = f"INSERT INTO ord_item(store_order_no,source_batch_no) VALUES ('{key}','B{key}')"

        column = ',dine_idem_key' if inline_key else ''
        value = f",'B{key}'" if inline_key else ''
        if case == 'postpay':
            column += ',status'
            value += ",'WAIT_PAY'"
        return [f"""INSERT INTO ord_create_intent(user_no,pay_no,endpoint,idem_key,request_hash,stock_authority,
                     stock_needs_json,status,next_attempt_at,created_at,updated_at)
                     VALUES ('U','{key}','TEST','B{key}','h','test','[]','OK',0,NOW(),NOW())""",
                f"""INSERT INTO ord_store_order(store_order_no,pay_group_no,store_no,entity_no,order_kind,pay_state{column})
                     VALUES ('{key}','{key}','S','E','DINE_BATCH','UNPAID'{value})""",
                item]
    if case == 'refund':
        return [f"""INSERT INTO ord_store_order(store_order_no,entity_no,store_no,admission_kind,paid_at,currency)
                     VALUES ('{key}','E','S','STORE_SALE',1000,'TWD')""",
                f"""INSERT INTO ord_refund_obligation(execution_no,store_order_no,authority_proof,kind,state,payload_json)
                     VALUES ('SRX{key}','{key}','{key}','COLLECT','FAILED','PAY')"""]
    resource = f'R{worker}' if capacity else 'R'
    begin, end = ('2026-01-01 10:00:00', '2026-01-01 11:00:00') if capacity else ('2026-01-01', '2026-01-02')
    if case == 'book':
        status = 'CONFIRMED' if confirmed else 'HELD'
        def unit(j):
            bucket = f'B{worker}-{j}' if capacity else str(j)
            start_at = f"'{begin}' + INTERVAL {5*j} MINUTE" if capacity else f"'{begin}'"
            end_at = f"'{begin}' + INTERVAL {5*j+5} MINUTE" if capacity else f"'{end}'"
            return (f"('E','{key}-{j}','{key}','S','{resource}','{bucket}',"
                    f"{start_at},{end_at},1,'I:{j}','{status}')")
        values = ','.join(unit(j) for j in range(12))
        return [f"""INSERT INTO bty_appointment(entity_no,appointment_no,store_no,source,status,start_at,end_at,
                     timezone,hold_no,policy_version_no) VALUES ('E','{key}','S','PHONE','CONFIRMED',
                     '{begin}','{end}','UTC','{key}','PV')""",
                f"""INSERT INTO rsv_booking(entity_no,hold_no,store_no,source_type,source_no,status)
                     VALUES ('E','{key}','S','APPOINTMENT','{key}','CONFIRMED')""",
                f"""INSERT INTO rsv_booking_unit(entity_no,unit_no,hold_no,store_no,resource_no,bucket_no,
                     start_at,end_at,qty,source_line_ref,status) VALUES {values}"""]
    if case == 'serve':
        lines = ','.join(f"'I:{j}'" for j in range(12))
        guard = (f" AND store_no='S' AND source_line_ref IN ({lines}) AND status='CONFIRMED'"
                 " AND released_at IS NULL AND consumed_at IS NULL AND deleted=0") if confirmed else ""
        version = ",version=version+1" if confirmed else ""
        return [f"""UPDATE rsv_booking_unit SET consumed_at=NOW(3),status='CONSUMED'{version}
                     WHERE tenant_no='MAIN' AND entity_no='E' AND hold_no='{key}'{guard}""",
                f"""INSERT INTO rsv_booking_segment(entity_no,segment_no,occupation_no,logical_demand_no,resource_no,
                     source_group_ref,role_slot,qty,qualification_json,actual_start_at,expected_end_at)
                     VALUES ('E','{key}','{key}','L','{resource}','I:1','MAIN',1,'{{}}','{begin}','{end}')""",
                f"""UPDATE rsv_booking_segment SET actual_end_at=NOW(3)
                     WHERE tenant_no='MAIN' AND entity_no='E' AND segment_no='{key}'"""]
    if case == 'settle':
        return [f"""INSERT INTO bty_work_order(entity_no,work_order_no,appointment_no,store_no,customer_ref,
                     status,scope_revision,scope_frozen) VALUES ('E','{key}','{key}','S','C','OPEN',1,0)""",
                f"""INSERT INTO bty_service_submission(entity_no,submission_no,store_no,work_order_no,action,
                     request_key_hash,payload_hash,status,frozen_command)
                     VALUES ('E','{key}','S','{key}','STORE_SALE',LPAD('{key}',64,'0'),REPEAT('p',64),'BOUND','{{}}')""",
                f"""UPDATE bty_work_order SET scope_frozen=1
                     WHERE tenant_no='MAIN' AND entity_no='E' AND work_order_no='{key}'"""]
    raise ValueError(case)


def counters(server):
    names = ('Innodb_row_lock_waits','Innodb_row_lock_time')
    rows = server.run(f"SHOW GLOBAL STATUS WHERE Variable_name IN {names}")[1]
    rows += server.run("SELECT name,count FROM information_schema.innodb_metrics WHERE name IN ('lock_deadlocks','lock_timeouts') AND status='enabled'")[1]
    return {k: int(v) for k, v in (line.split() for line in rows.splitlines())}


def projection_sql():
    # 用构建后的 Java 常量，避免手写一个更便宜的刷新表达式。
    source = ddl.ROOT / 'backend/shop-core/target/classes/ai/neargo/shop/trade/order/projection/StoreOrderProjectionSql.class'
    if not source.exists():
        raise SystemExit('请先编译 shop-core')
    fields = subprocess.check_output(['javap', '-constants', str(source)], text=True)
    line = next(row for row in fields.splitlines() if 'java.lang.String SET = ' in row)
    return line.split(' = "', 1)[1].removesuffix('";')


def placement(key, worker, db, refresh):
    intent = statements('postpay', key, worker, False)[0]
    sub = f'S{key}'
    group = (f"INSERT INTO ord_pay_group(pay_group_no,user_no,status,currency,pay_scene,points_integrated) "
             f"VALUES ('{key}','U','WAIT_PAY','TWD','POS',0)")
    fields = "store_order_no,pay_group_no,store_no,entity_no,fulfillment,order_kind,pay_state,status"
    values = f"'{sub}','{key}','S','E','DINE_IN','DINE_BATCH','UNPAID','WAIT_PAY'"
    if db != 'trade27':
        fields += ',dine_idem_key'
        values += f",'B{key}'"
    if db.endswith('_init'):
        fields += ',pay_scene,pay_stage,progress,points_integrated'
        values += ",'POS','NONE','NONE',0"
    order = f"INSERT INTO ord_store_order({fields}) VALUES ({values})"
    item = (f"INSERT INTO ord_item(store_order_no,pay_group_no,line_no,goods_no,sku_no,qty) "
            f"VALUES ('{sub}','{key}','L{key}','G','K',1)")
    if db.endswith('_init'):
        return [intent, group, order, item]
    bill = (f"SELECT COUNT(*) > 0 FROM ord_store_order WHERE store_order_no='{sub}' AND order_kind='NORMAL' "
            "AND order_channel='STORE' AND fulfillment IN ('DINE_IN','STORE_PICKUP') "
            "AND pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')")
    return [intent, group, order, refresh + f" WHERE s.store_order_no='{sub}'", bill, item]


def verify_projection(server, db, expected):
    matched = server.run("""SELECT COUNT(*) FROM ord_store_order s
        JOIN ord_pay_group g ON g.pay_group_no=s.pay_group_no
        WHERE s.store_order_no=CONCAT('S',g.pay_group_no) AND s.pay_scene=g.pay_scene AND s.currency=g.currency AND s.progress='NONE'
        AND s.pay_stage='NONE' AND s.points_integrated=g.points_integrated
        AND s.paid_at IS NULL AND s.pay_deadline_at IS NULL AND s.payable_sealed_at IS NULL
        AND s.offline_confirmed_by IS NULL AND s.offline_confirmed_at IS NULL
        AND s.receipt_provenance IS NULL AND s.invoice_timing IS NULL AND s.client_order_no IS NULL""", db)[1]
    if int(matched) != expected:
        raise AssertionError((db, matched, expected))


def bench(server, db, case, run, workers, n, confirmed=False, capacity=False):
    refresh = projection_sql() if case == 'placement' else None
    start = threading.Barrier(workers + 1, timeout=20, action=lambda: clock.append(time.perf_counter()))
    clock = []
    def worker(k):
        samples, retries = [], 0
        with connect(server, db) as conn, conn.cursor() as cur:
            start.wait()
            for i in range(n):
                key = f'{case if case not in ("book","serve","settle","start") else "appt"}-{run}-{k}-{i}'
                if case == 'placement':
                    batch = placement(key, k, db, refresh)
                else:
                    batch = statements('serve' if case == 'start' else case, key, k, confirmed,
                                       inline_key=db in ('trade30', 'trade31', 'trade32'), capacity=capacity)
                if case == 'start':
                    batch = bucket_changes(db, k) + batch
                before = time.perf_counter_ns()
                for attempt in range(MAX_ATTEMPTS):
                    try:
                        conn.begin()
                        for sql in batch:
                            affected = cur.execute(sql)
                            if case == 'placement' and sql.startswith('SELECT') and cur.fetchone()[0]:
                                raise AssertionError('新点菜单不能触发账单收款')
                            if case == 'start':
                                if sql.startswith('SELECT COUNT'):
                                    affected = cur.fetchone()[0]
                                expected = 12 if ('rsv_booking_unit' in sql or
                                                  ('rsv_resource_bucket' in sql and db.endswith('_batch'))) else 1
                                if affected != expected:
                                    raise AssertionError((db, sql, affected, expected))
                        conn.commit()
                        break
                    except pymysql.err.OperationalError as exc:
                        conn.rollback()
                        if exc.args[0] not in (1205, 1213) or attempt == MAX_ATTEMPTS - 1:
                            raise
                        retries += 1
                        time.sleep(min(.05, (k+1)*.0005*2**attempt))
                samples.append((time.perf_counter_ns()-before)/1e6)
        return samples, retries
    before = counters(server)
    with ThreadPoolExecutor(max_workers=workers) as pool:
        jobs = [pool.submit(worker, k) for k in range(workers)]
        start.wait()
        t0 = clock[0]
        results = [job.result() for job in jobs]
        duration = time.perf_counter()-t0
    after = counters(server)
    samples = sorted(t for times, _ in results for t in times)
    print('batch', db, case, run, len(samples), round(len(samples)/duration, 1),
          round(statistics.median(samples), 3), round(samples[math.ceil(len(samples)*.95)-1], 3),
          *(after[x]-before[x] for x in ('Innodb_row_lock_waits','Innodb_row_lock_time','lock_deadlocks','lock_timeouts')),
          sum(n for _, n in results), flush=True)


def verify(server, db, domain, total, confirmed=False):
    def scalar(sql):
        return int(server.run(sql, db)[1].strip())

    def check(sql, expected=0):
        count = scalar(sql)
        if count != expected:
            raise AssertionError((db, sql, count, expected))

    if domain == 'trade':
        check("SELECT SUM(price-1) FROM prd_sku", total)
        check("SELECT COUNT(*) FROM prd_goods WHERE category_no='D'", total)
        check("SELECT COUNT(*) FROM ord_refund_obligation", total)
        check("SELECT COUNT(*) FROM ord_item", total)
        check("SELECT COUNT(*) FROM ord_store_order", 2*total)
        check("SELECT COUNT(*) FROM prd_category WHERE category_no='C' AND name LIKE 'rename-%'", 1)
        if db != 'trade27':
            check("""SELECT COUNT(*) FROM ord_store_order s LEFT JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
                     WHERE s.order_kind='DINE_BATCH' AND (c.pay_no IS NULL OR NOT (s.dine_idem_key <=> c.idem_key))""")
            check("""SELECT COUNT(*) FROM ord_refund_obligation o LEFT JOIN ord_store_order s
                     ON s.store_order_no=o.store_order_no AND s.tenant_no=o.tenant_no
                     WHERE s.id IS NULL OR NOT (s.entity_no <=> o.entity_no AND s.store_no <=> o.store_no)""")
        if db == 'trade28':
            check("""SELECT COUNT(*) FROM prd_goods g JOIN prd_category c ON c.category_no=g.category_no
                     WHERE NOT (BINARY g.category_name <=> BINARY c.name)""")
    else:
        check("SELECT COUNT(*) FROM rsv_booking_unit WHERE consumed_at IS NOT NULL AND status='CONSUMED'", 12*total)
        if confirmed:
            check("SELECT COUNT(*) FROM rsv_booking_unit WHERE version=1", 12*total)
        check("SELECT COUNT(*) FROM rsv_booking_segment WHERE actual_end_at IS NOT NULL", total)
        check("""SELECT COUNT(*) FROM bty_service_submission s JOIN bty_work_order w
                 ON w.entity_no=s.entity_no AND w.tenant_no=s.tenant_no AND w.work_order_no=s.work_order_no
                 JOIN bty_appointment a ON a.entity_no=w.entity_no AND a.tenant_no=w.tenant_no
                    AND a.appointment_no=w.appointment_no
                 WHERE w.scope_frozen=1 AND w.store_no=s.store_no AND a.store_no=s.store_no""", total)
        if db != 'beauty16':
            check("SELECT COUNT(*) FROM rsv_booking_segment WHERE source_appointment_no IS NOT NULL"
                  " OR resource_personnel_no IS NOT NULL")
        if db == 'beauty18':
            check("SELECT COUNT(*) FROM bty_service_submission WHERE NOT (order_store_no <=> 'S')"
                  " OR paid_opened_at IS NOT NULL OR prepay_confirmed<>0")
            check("SELECT COUNT(*) FROM rsv_booking_unit WHERE source_appointment_no IS NOT NULL")
    print('verified', db, total, flush=True)


def lock_order(server, db, domain):
    """先固定两个已有行锁，再同时发起反向写。这个试验单独记账，不计入吞吐。"""
    if domain == 'trade':
        first = "SELECT id FROM prd_category WHERE category_no='D' FOR UPDATE"
        second = "SELECT id FROM prd_goods WHERE goods_no='G1' FOR UPDATE"
        child = "UPDATE prd_goods SET category_no='D' WHERE goods_no='G1'"
        parent = "UPDATE prd_category SET name='New name' WHERE category_no='C'"
    else:
        first = "SELECT id FROM bty_work_order WHERE tenant_no='MAIN' AND entity_no='E' AND work_order_no='appt-0-0-1' FOR UPDATE"
        second = "SELECT id FROM bty_service_submission WHERE tenant_no='MAIN' AND entity_no='E' AND submission_no='appt-0-0-0' FOR UPDATE"
        child = "UPDATE bty_service_submission SET work_order_no='appt-0-0-1' WHERE tenant_no='MAIN' AND entity_no='E' AND submission_no='appt-0-0-0'"
        parent = "UPDATE bty_work_order SET scope_frozen=0 WHERE tenant_no='MAIN' AND entity_no='E' AND work_order_no='appt-0-0-0'"

    def update(cur, sql):
        try:
            cur.execute(sql)
            return 0
        except pymysql.err.OperationalError as exc:
            if exc.args[0] not in (1205, 1213):
                raise
            return exc.args[0]

    with connect(server, db) as a, connect(server, db) as b, a.cursor() as ca, b.cursor() as cb:
        a.begin()
        b.begin()
        if ca.execute(first) != 1 or cb.execute(second) != 1:
            raise AssertionError("未命中交错测试行")
        with ThreadPoolExecutor(max_workers=1) as pool:
            job = pool.submit(update, cb, child)
            # 当前读若申请对方的锁，应在交错的第二步之前进入等待。
            limit = time.monotonic() + 1
            while not job.done() and time.monotonic() < limit:
                ca.execute("SHOW GLOBAL STATUS LIKE 'Innodb_row_lock_current_waits'")
                if int(ca.fetchone()[1]):
                    break
                time.sleep(.002)
            if job.done():
                b.rollback()
            outcome = update(ca, parent)
            a.rollback()
            other = job.result()
            b.rollback()
    print('lock-order', db, outcome, other, flush=True)
    if db in ('trade29', 'trade30', 'trade31', 'trade32', 'beauty19', 'beauty20', 'beauty21') and (outcome or other):
        raise AssertionError((db, outcome, other))


def check_active_segment(server, db):
    """两位写入者交错修改同一个活动段的来源和技师，随后关闭段并核对。"""
    key = "appt-0-0-0"
    segment = "tenant_no='MAIN' AND entity_no='E' AND segment_no='appt-0-0-0'"
    server.run(f"UPDATE rsv_booking_segment SET actual_end_at=NULL WHERE {segment}", db)
    gate = threading.Barrier(2, timeout=10)

    def change(sql):
        with connect(server, db) as conn, conn.cursor() as cur:
            gate.wait()
            for i in range(20):
                for attempt in range(MAX_ATTEMPTS):
                    try:
                        if cur.execute(sql, (str(i),)) != 1:
                            raise AssertionError(sql)
                        break
                    except pymysql.err.OperationalError as exc:
                        if exc.args[0] not in (1205, 1213) or attempt == MAX_ATTEMPTS - 1:
                            raise
                        time.sleep(.005)

    before = counters(server)
    with ThreadPoolExecutor(max_workers=2) as pool:
        a = pool.submit(change, f"UPDATE rsv_booking SET source_no=%s WHERE tenant_no='MAIN' AND entity_no='E' AND hold_no='{key}'")
        b = pool.submit(change, "UPDATE rsv_resource SET personnel_no=CONCAT('P',%s) WHERE tenant_no='MAIN' AND entity_no='E' AND resource_no='R'")
        a.result()
        b.result()
    after = counters(server)
    for expected, sql in [('19\tP19', ''), ('NULL\tP19', f"UPDATE rsv_booking SET deleted=1 WHERE hold_no='{key}'"),
                          ('NULL\tNULL', f"UPDATE rsv_booking_segment SET actual_end_at=NOW(3) WHERE {segment}")]:
        if sql:
            server.run(sql, db)
        row = server.run(f"SELECT source_appointment_no,resource_personnel_no FROM rsv_booking_segment WHERE {segment}", db)[1]
        if row.strip() != expected:
            raise AssertionError((expected, row))
    if after['lock_deadlocks'] != before['lock_deadlocks']:
        report = server.run("SHOW ENGINE INNODB STATUS")[1].replace('\\n', '\n')
        print(report.split('LATEST DETECTED DEADLOCK')[-1].split('TRANSACTIONS')[0])
    delta = {k: after[k]-before[k] for k in before}
    print('active-segment', db, delta, flush=True)
    if db in ('beauty19', 'beauty20', 'beauty21') and (delta['lock_deadlocks'] or delta['lock_timeouts']):
        raise AssertionError((db, delta))


def explain_routines(server, db):
    # EXPLAIN 不能直接跟 CALL。按当前版本提取静态语句，对首批候选代入样本键。
    import re
    from workflow_joins import routine_statements
    params = {
        'p_entity': "'E'", 'p_store': "'S'", 'p_order': "'appt-0-0-0'",
        'p_before': "'2030-01-01'", 'p_open': "'2026-01-01'", 'p_up': "'2030-01-01'",
        'stamp': 'NULL', 'last_id': '0', 'p_limit': '30',
        'candidates': """'[[1,"E","appt-0-0-0","appt-0-0-0"]]'""", 'valid_ids': "'[1]'",
    }
    source = (BEAUTY / 'V19__reduce_booking_writes.sql').read_text()
    for name, statement in routine_statements(source):
        query = statement[statement.index('SELECT '):].replace(' INTO validOrder', '')
        query = re.sub(r'\b(' + '|'.join(params) + r')\b', lambda m: params[m[0]], query)
        plan = server.run('EXPLAIN FORMAT=TRADITIONAL ' + query, db)[1]
        print('plan', name, ' '.join('/'.join(row.split('\t')[i] for i in (2, 4, 6, 9))
                                     for row in plan.splitlines()), flush=True)


def bucket_changes(db, worker):
    resource = f'R{worker}'
    scope = f"tenant_no='MAIN' AND entity_no='E' AND resource_no='{resource}'"
    starts = [f"'2026-01-01 10:{i*5:02}:00'" for i in range(12)]
    open_slot = "status='OPEN' AND deleted=0"
    update = "UPDATE rsv_resource_bucket SET confirmed_qty=confirmed_qty-1,version=version+1"
    if db.endswith('_batch'):
        where = f"{scope} AND {open_slot} AND start_at IN ({','.join(starts)})"
        return [f"SELECT COUNT(*) FROM rsv_resource_bucket WHERE {where}",
                f"{update} WHERE {where} AND confirmed_qty>=1"]
    return [f"SELECT * FROM rsv_resource_bucket WHERE {scope} AND start_at={stamp} AND deleted=0"
            for stamp in starts] + [
        f"{update} WHERE {scope} AND start_at={stamp} AND {open_slot} AND confirmed_qty>=1" for stamp in starts]


def start_workload(server, args):
    """补测开工时的真实容量操作。每线程一项独立资源，12 个连续五分钟时段。"""
    total = 8 + args.rounds * args.loops
    dbs = []
    for version, suffix in [(16, ''), (18, ''), (19, ''), (19, '_batch'), (20, '_batch')]:
        db = prepare(server, 'beauty', version, suffix)
        dbs.append(db)
        for k in range(args.workers):
            server.run(f"""
                INSERT INTO rsv_resource(entity_no,resource_no,resource_type,personnel_no,name,capacity,status)
                    VALUES ('E','R{k}','STAFF','P{k}','Technician',{total},'ACTIVE');
                INSERT INTO rsv_resource_bucket(entity_no,bucket_no,resource_no,store_no,start_at,end_at,
                   capacity,confirmed_qty,status)
                WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i<11)
                SELECT 'E',CONCAT('B{k}-',i),'R{k}','S','2026-01-01 10:00:00' + INTERVAL (i*5) MINUTE,
                       '2026-01-01 10:00:00' + INTERVAL ((i+1)*5) MINUTE,{total},{total},'OPEN' FROM seq;
            """, db)
            # 同一资源的历史时段不能被批量扣减，亦不应进入锁定范围。
            server.run(f"""
                INSERT INTO rsv_resource_bucket(entity_no,bucket_no,resource_no,store_no,start_at,end_at,
                   capacity,confirmed_qty,status)
                WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i<287)
                SELECT 'E',CONCAT('H{k}-',i),'R{k}','S','2025-12-31' + INTERVAL (i*5) MINUTE,
                       '2025-12-31' + INTERVAL ((i+1)*5) MINUTE,1,0,'CLOSED' FROM seq;
            """, db)
        server.run("ANALYZE TABLE rsv_resource_bucket", db)
        sqls = bucket_changes(db, 0)
        for sql in (sqls[0], sqls[-1]):
            print('plan', db, server.run('EXPLAIN FORMAT=TRADITIONAL ' + sql, db)[1].strip())
    for run in range(args.rounds + 1):
        n = 8 if run == 0 else args.loops
        for case in ('book', 'start'):
            for db in dbs:
                bench(server, db, case, run, args.workers, n, True, capacity=True)
        for db in dbs:
            done = 8 + run * args.loops
            for sql, expected in [
                ("SELECT COUNT(*) FROM rsv_resource_bucket WHERE status='CLOSED' AND version=0 AND confirmed_qty=0",
                 args.workers * 288),
                (f"SELECT COUNT(*) FROM rsv_resource_bucket WHERE confirmed_qty={total-done} AND version={done}",
                 args.workers * 12),
                ("SELECT COUNT(*) FROM rsv_booking_unit u JOIN rsv_resource_bucket b ON b.tenant_no=u.tenant_no"
                 " AND b.entity_no=u.entity_no AND b.resource_no=u.resource_no AND b.bucket_no=u.bucket_no"
                 " AND b.start_at=u.start_at AND b.end_at=u.end_at WHERE u.version=1 AND u.status='CONSUMED'"
                 " AND u.consumed_at IS NOT NULL", done * args.workers * 12),
                ("SELECT COUNT(*) FROM rsv_booking_segment s JOIN rsv_booking b ON b.tenant_no=s.tenant_no"
                 " AND b.entity_no=s.entity_no AND b.hold_no=s.occupation_no JOIN rsv_resource r"
                 " ON r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no AND r.resource_no=s.resource_no"
                 " WHERE s.actual_end_at IS NOT NULL" + ("" if db == "beauty16" else
                 " AND s.source_appointment_no IS NULL AND s.resource_personnel_no IS NULL"), done * args.workers)
            ]:
                if int(server.run(sql, db)[1]) != expected:
                    raise AssertionError((db, sql, expected))
            print('verified', db, args.workers * done, flush=True)
        dbs = dbs[1:] + dbs[:1]


def dining_workload(server, args):
    # V32 仅新增只读过程。各版本轮转先后次序。
    if args.domain == 'placement':
        dbs = [prepare(server, 'trade', v) for v in (27, 30, 32)]
        dbs.append(prepare(server, 'trade', 32, '_init'))
    else:
        dbs = [prepare(server, 'trade', v) for v in (27, 30, 32)]

    def io_counters():
        result = server.run("SHOW GLOBAL STATUS WHERE Variable_name IN "
                            "('Innodb_os_log_written','Innodb_buffer_pool_reads','Innodb_log_waits')")[1]
        return {k: int(v) for k, v in (row.split() for row in result.splitlines())}

    print("write-io db round redo_bytes_per_order physical_reads log_waits", flush=True)
    for run in range(args.rounds + 1):
        n = 8 if run == 0 else args.loops
        for db in dbs:
            before = io_counters()
            bench(server, db, args.domain, run, args.workers, n)
            after = io_counters()
            print("write-io", db, run, round((after['Innodb_os_log_written'] - before['Innodb_os_log_written'])
                                            / (args.workers * n), 1),
                  after['Innodb_buffer_pool_reads'] - before['Innodb_buffer_pool_reads'],
                  after['Innodb_log_waits'] - before['Innodb_log_waits'], flush=True)
            expected = (8 + args.loops * run) * args.workers
            condition = "" if db == 'trade27' else " AND BINARY s.dine_idem_key=BINARY c.idem_key"
            if args.domain == 'placement':
                if run == 0 and db == 'trade32':
                    query = projection_sql() + " WHERE s.store_order_no='Splacement-0-0-0'"
                    print('plan', db, server.run('EXPLAIN FORMAT=TRADITIONAL ' + query, db)[1])
                verify_projection(server, db, expected)
            if args.domain in ('postpay', 'placement'):
                condition += (" AND i.source_batch_no IS NULL AND i.pay_group_no=c.pay_no"
                              " AND i.line_no=CONCAT('L',c.pay_no) AND c.idem_key=CONCAT('B',c.pay_no)"
                              " AND s.status='WAIT_PAY' AND s.pay_state='UNPAID'")
            else:
                condition += " AND i.source_batch_no=c.idem_key"
            count = server.run("""SELECT COUNT(*) FROM ord_store_order s
                    JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
                    JOIN ord_item i ON i.store_order_no=s.store_order_no
                    WHERE s.order_kind='DINE_BATCH'""" + condition, db)[1]
            if int(count) != expected:
                raise AssertionError((db, count, expected))
            print('verified', db, expected, flush=True)
        dbs = dbs[1:] + dbs[:1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--workers', type=int, default=4)
    parser.add_argument('--rounds', type=int, default=3)
    parser.add_argument('--loops', type=int, default=100)
    parser.add_argument('--domain', choices=('trade','beauty','start','dine','postpay','placement','all'), default='all')
    parser.add_argument('--dine-cache-mib', type=int, choices=(256, 512, 1024),
                        help='仅供 dine、postpay 或 placement 隔离实例，对所有版本使用相同大小的 InnoDB 缓冲池。')
    parser.add_argument('--confirmed', action='store_true',
                        help='直接写已确认时段，核销使用实际来源行、状态和版本条件。默认用预留时段模拟批量写入。')
    parser.add_argument('--hot-runs', type=int, default=1, help='改派与换技师的交错轮数')
    args = parser.parse_args()
    if min(args.rounds, args.loops, args.workers, args.hot_runs) < 1:
        parser.error('参数必须为正数')
    if args.workers > 100:
        parser.error("最多 100 个写入线程")
    if args.dine_cache_mib and args.domain not in ('dine', 'postpay', 'placement'):
        parser.error('--dine-cache-mib 仅适用于 dine、postpay 或 placement')
    if args.domain == 'start':
        args.confirmed = True
    server = ddl.Server(None, None)
    try:
        if not server.run('SELECT VERSION()')[1].startswith('9.'):
            raise SystemExit("需要 MySQL 9")
        print(server.run('SELECT VERSION(),@@transaction_isolation,@@innodb_flush_log_at_trx_commit')[1])
        print('confirmed', args.confirmed, 'workers', args.workers, 'hot-runs', args.hot_runs)
        print('batch db case round commits tps p50_ms p95_ms waits wait_ms deadlocks timeouts retries')
        if args.domain in ('dine', 'postpay', 'placement'):
            if args.dine_cache_mib:
                size = args.dine_cache_mib * 1024 ** 2
                server.run(f"SET GLOBAL innodb_buffer_pool_size={size}")
                for _ in range(100):
                    if int(server.run("SELECT @@innodb_buffer_pool_size")[1]) == size:
                        break
                    time.sleep(0.1)
                else:
                    raise RuntimeError('缓冲池未按指定大小就绪')
            print('buffer redo', server.run('SELECT @@innodb_buffer_pool_size,@@innodb_redo_log_capacity')[1])
            dining_workload(server, args)
            return
        if args.domain == 'start':
            start_workload(server, args)
            return
        for domain, versions, cases in [('trade',[27,28,29,30,32],['rename','goods','price','dine','refund']),
                                        ('beauty',[16,18,19,20,21],['book','serve','settle'])]:
            if args.domain not in (domain,'all'):
                continue
            dbs = [prepare(server, domain, v) for v in versions]
            for run in range(args.rounds + 1):
                for case in cases:
                    for db in dbs:
                        bench(server, db, case, run, args.workers, 8 if run == 0 else args.loops, args.confirmed)
                    if case == 'book':
                        for db in dbs:
                            sql = "SELECT COUNT(*) FROM rsv_booking_unit WHERE consumed_at IS NULL"
                            if int(server.run(sql, db)[1]) != 12 * args.workers * (8 if run == 0 else args.loops):
                                raise AssertionError(db)
                for db in dbs:
                    verify(server, db, domain, args.workers * (8 + run*args.loops), args.confirmed)
                dbs = dbs[1:] + dbs[:1]
            for db in dbs:
                lock_order(server, db, domain)
                if db in ("beauty18", "beauty19", "beauty20", "beauty21"):
                    for i in range(args.hot_runs):
                        if i:
                            server.run("UPDATE rsv_booking SET deleted=0 WHERE hold_no='appt-0-0-0'", db)
                        check_active_segment(server, db)
                if db in ('beauty19', 'beauty20', 'beauty21'):
                    explain_routines(server, db)
    finally:
        server.close()


if __name__ == '__main__':
    main()
