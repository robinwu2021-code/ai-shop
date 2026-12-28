"""Build the four-order cleanup pack locally. Never commit the pack or order numbers."""
import re
import sys
from pathlib import Path

TABLES = """rsv_resource rsv_schedule_rule rsv_personnel_skill rsv_resource_bucket
rsv_booking rsv_booking_unit rsv_booking_segment ord_appointment ord_appointment_item
ord_appointment_revision ord_appointment_command""".split()
IND = ['bty_work_order', 'bty_service_task', 'bty_service_submission', 'bty_reception_operation']
T = 'n_trade_full.'
I = 'n_industry.'
TRADE_KEYS = [('ord_industry_order_source','source_subject_no'), ('ord_payment','biz_no'),
                       ('ord_payment_exception_notice','biz_no')] + [(t,'source_no') for t in
                       ['ord_industry_order_source','ord_execution','ord_item_component','ord_price_quote',
                        'ord_fulfillment','ord_refund_obligation']]



def require(predicate, label):
    # Batch mysql must stop on the first error. A failed scalar subquery aborts the transaction.
    return f"SELECT IF(({predicate}) IS TRUE,1,(SELECT 1 UNION SELECT 2)) AS {label};\n"


def fingerprints(tables, scope):
    # Pin the pre-retirement column order so archived data remains verifiable.
    source = Path(__file__).with_name('snapshot-columns.tsv')
    fields = dict(line.split('\t') for line in source.read_text().splitlines())
    sql = "SET time_zone='+00:00'; SET group_concat_max_len=1048576;\n"
    for table in tables:
        cols = fields[table].split(',')
        if not all(re.fullmatch(r'\w+', c) for c in cols):
            raise ValueError(table)
        items = ','.join(f"IFNULL(SHA2(CAST(`{c}` AS BINARY),256),'NULL')" for c in cols)
        where = f' WHERE work_order_no IN ({scope})' if table.startswith(I) else ''
        sql += (f"SELECT '{table}',COUNT(*),IF(COUNT(*)<16000,"
                f"SHA2(IFNULL(GROUP_CONCAT(SHA2(CONCAT_WS('|',{items}),256) ORDER BY id SEPARATOR ','),''),256),"
                f"NULL) FROM {table}{where};\n")
    return sql


def render(names):
    if len(set(names)) != 4 or len(names) != 4 or not all(re.fullmatch(r'BTWO[A-Z0-9]+', n) for n in names):
        raise ValueError('必须指定四个独立工单号')
    scope = ','.join(map(repr, sorted(names)))
    trade = [T + t for t in TABLES]
    industry = [I + t for t in IND]
    selected = f'work_order_no IN ({scope})'
    # Compare business references across both schemas, including all historical revisions.
    checks = f"""USE n_industry;
CREATE TEMPORARY TABLE targets AS
 SELECT w.id,w.work_order_no,w.tenant_no,w.entity_no,w.store_no,w.appointment_no,a.hold_no
 FROM bty_work_order w JOIN n_trade_full.ord_appointment a
 USING(tenant_no,entity_no,store_no,work_order_no,appointment_no)
 WHERE w.{selected} AND w.deleted=0 AND a.deleted=0 AND a.end_at<UTC_TIMESTAMP()
 AND COALESCE(a.deposit_minor,0)=0 AND a.check_no IS NULL;
"""
    checks += require('(SELECT COUNT(*)=4 AND COUNT(DISTINCT work_order_no)=4 AND COUNT(DISTINCT hold_no)=4 FROM targets)','exact_orders')
    def count(table, where, expected=0):
        return require(f'(SELECT COUNT(*) FROM {table} WHERE {where})={expected}', 'check_' + table.split('.')[-1])

    task = f'(SELECT task_no FROM bty_service_task WHERE {selected})'
    sub = f'(SELECT submission_no FROM bty_service_submission WHERE {selected})'
    ap = '(SELECT appointment_no FROM targets)'
    hold = '(SELECT hold_no FROM targets)'
    for table in IND:
        checks += count(table, selected, 4)
        checks += require(f'(SELECT COUNT(DISTINCT work_order_no) FROM {table} WHERE {selected})=4', 'one_per_order')
    checks += count('bty_service_submission', selected + """ AND action='OPEN' AND status='RECEIVED'
 AND deleted=0 AND frozen_command IS NOT NULL AND store_order_no IS NULL AND pay_group_no IS NULL
 AND trade_state IS NULL AND trade_paid_minor IS NULL AND trade_paid_amount IS NULL
 AND next_retry_at IS NULL AND failure_code IS NULL AND quote_no IS NULL AND trade_observed_at IS NULL
 AND fulfilled_at IS NULL AND fulfilled_version IS NULL AND COALESCE(fulfilled_qty,0)=0""", 4)
    checks += count('bty_reception_operation', selected + " AND phase='SUCCEEDED' AND next_retry_at IS NULL AND lease_until IS NULL", 4)
    for table in ['bty_service_execution_fence', 'bty_service_execution_stock_intent']:
        checks += count(table, f'{selected} OR task_no IN {task} OR submission_no IN {sub}')
    for table, where in {
        'bty_source_allocation_guard': f'source_no IN {task} OR source_no IN {sub} OR source_no IN {ap} OR source_no IN ({scope})',
        'bty_service_step': f'task_no IN {task}',
        'bty_service_aftersale': f'{selected} OR task_no IN {task}',
        'bty_trade_binding': f'task_no IN {task} OR submission_no IN {sub}',
        'bty_appointment': f'{selected} OR appointment_no IN {ap}',
        'ind_assignment': f'hold_no IN {hold}',
        'rsv_booking': 'EXISTS (SELECT 1 FROM targets t WHERE t.hold_no=rsv_booking.hold_no OR t.appointment_no=rsv_booking.source_no)',
        'rsv_booking_unit': f'hold_no IN {hold}',
        T+'ord_execution': selected,
        T+'ord_fulfillment_unit': f'{selected} OR task_no IN {task}',
        T+'ord_cart': f'appointment_no IN {ap}',
        T+'ord_visit': f'appointment_no IN {ap}',
        T+'ord_pos_hold': f'hold_no IN {hold}',
    }.items():
        checks += count(table, where)
    checks += f"""CREATE TEMPORARY TABLE refs (ref VARCHAR(128) COLLATE utf8mb4_bin PRIMARY KEY);
INSERT INTO refs SELECT work_order_no FROM targets;
INSERT INTO refs SELECT appointment_no FROM targets;
INSERT INTO refs SELECT hold_no FROM targets;
INSERT INTO refs SELECT task_no FROM bty_service_task WHERE {selected};
INSERT INTO refs SELECT submission_no FROM bty_service_submission WHERE {selected};
"""
    for table, key in TRADE_KEYS:
        checks += count(T+table, f'BINARY {key} IN (SELECT BINARY ref FROM refs)')
    checks += f"""CREATE TEMPORARY TABLE units AS
 SELECT u.id,u.qty,k.id AS bucket_id,u.hold_no FROM n_trade_full.rsv_booking_unit u
 JOIN targets t USING(tenant_no,entity_no,store_no,hold_no)
 JOIN n_trade_full.rsv_resource_bucket k USING(tenant_no,entity_no,resource_no,bucket_no)
 WHERE (k.store_no IS NULL OR k.store_no=u.store_no) AND k.start_at=u.start_at AND k.end_at=u.end_at
 AND u.deleted=0 AND k.deleted=0 AND u.end_at<UTC_TIMESTAMP() AND u.qty=1;
"""
    checks += require('(SELECT COUNT(*)=24 AND COUNT(DISTINCT id)=24 AND COUNT(DISTINCT bucket_id)=24 AND SUM(qty)=24 FROM units)', 'exact_units')
    checks += require('(SELECT COUNT(*) FROM (SELECT hold_no FROM units GROUP BY hold_no HAVING COUNT(*)=6) h)=4', 'six_per_hold')
    checks += count(T+'rsv_booking_unit',f'hold_no IN {hold}',24)
    before = checks
    before += count('bty_work_order',selected+" AND status='OPEN' AND started_at IS NULL AND finished_at IS NULL AND closed_at IS NULL AND scope_frozen=0 AND COALESCE(JSON_LENGTH(goods),0)=0",4)
    before += count('bty_service_task',selected+" AND deleted=0 AND status='PENDING' AND started_at IS NULL AND finished_at IS NULL AND done_qty=0 AND voided_qty=0",4)
    before += count(T+'ord_appointment',selected+" AND status='ARRIVED'",4)
    before += count(T+'rsv_booking',f"EXISTS (SELECT 1 FROM targets t WHERE t.hold_no=rsv_booking.hold_no AND t.appointment_no=rsv_booking.source_no AND t.tenant_no=rsv_booking.tenant_no AND t.entity_no=rsv_booking.entity_no AND t.store_no=rsv_booking.store_no) AND is_current=1 AND status='CONFIRMED' AND execution_started_at IS NULL AND terminated_at IS NULL AND deleted=0",4)
    before += count(T+'rsv_booking_unit',"id IN (SELECT id FROM units) AND status='CONFIRMED' AND consumed_at IS NULL AND released_at IS NULL",24)
    before += count(T+'rsv_resource_bucket',"id IN (SELECT bucket_id FROM units) AND confirmed_qty=1 AND occupied_qty=0 AND cleaning_qty=0 AND held_qty=0",24)
    after = checks
    after += count('bty_work_order',selected+" AND status='VOIDED' AND scope_frozen=1",4)
    after += count('bty_service_task',selected+" AND status='VOIDED' AND voided_qty=qty",4)
    after += count(T+'ord_appointment',selected+" AND status='CANCELLED'",4)
    after += count(T+'rsv_booking',f"hold_no IN {hold} AND status='RELEASED' AND is_current=0",4)
    after += count(T+'rsv_booking_unit',"id IN (SELECT id FROM units) AND status='RELEASED' AND released_at IS NOT NULL",24)
    after += count(T+'rsv_resource_bucket',"id IN (SELECT bucket_id FROM units) AND confirmed_qty=0",24)
    tx = 'SET SESSION innodb_lock_wait_timeout=5; SET TRANSACTION ISOLATION LEVEL SERIALIZABLE; START TRANSACTION;\n'
    apply = tx + '-- compare backup\n' + before + 'SET @at=UTC_TIMESTAMP(3);\n'
    for table, fields, condition, n in [
        ('bty_service_task', "status='VOIDED',voided_qty=qty", selected, 4),
        ('bty_work_order', "status='VOIDED',scope_frozen=1", selected, 4),
        (T+'rsv_resource_bucket', 'confirmed_qty=confirmed_qty-1', 'id IN (SELECT bucket_id FROM units)', 24),
        (T+'rsv_booking_unit', "status='RELEASED',released_at=@at", 'id IN (SELECT id FROM units)', 24),
        (T+'rsv_booking', "status='RELEASED',is_current=0,termination_reason='RELEASED',terminated_at=@at", f'hold_no IN {hold}', 4),
        (T+'ord_appointment', "status='CANCELLED',cancel_reason='WORK_ORDER_VOIDED'", selected, 4),
    ]:
        apply += f"UPDATE {table} SET {fields},version=version+1,updated_at=@at,updated_by='DB_CLEANUP' WHERE {condition};\n"
        apply += require(f'ROW_COUNT()={n}', 'changed')
    apply += after[len(checks):] + 'COMMIT;\n'
    dependencies = 'USE n_trade_full;\n'
    for table, where in {
        'ord_cart': 'appointment_no IN (SELECT appointment_no FROM ord_appointment)',
        'ord_visit': 'appointment_no IN (SELECT appointment_no FROM ord_appointment)',
        'ord_pos_hold': 'hold_no IN (SELECT hold_no FROM rsv_booking)',
        I+'bty_appointment': 'appointment_no IN (SELECT appointment_no FROM ord_appointment)',
        I+'bty_service_submission': 'appointment_no IN (SELECT appointment_no FROM ord_appointment)',
        I+'bty_reception_operation': ("appointment_no IN (SELECT appointment_no FROM ord_appointment) AND "
                                     "(phase<>'SUCCEEDED' OR next_retry_at IS NOT NULL OR lease_until IS NOT NULL)"),
        I+'ind_assignment': 'hold_no IN (SELECT hold_no FROM n_trade_full.rsv_booking)',
        I+'rsv_booking': 'hold_no IN (SELECT hold_no FROM n_trade_full.rsv_booking) OR source_no IN (SELECT appointment_no FROM ord_appointment)',
        'ord_appointment': 'end_at IS NULL OR end_at>=UTC_TIMESTAMP() OR COALESCE(deposit_minor,0)<>0 OR check_no IS NOT NULL',
        'rsv_booking_unit': 'end_at IS NULL OR end_at>=UTC_TIMESTAMP()',
        'rsv_booking_segment': '1=1',
    }.items():
        dependencies += count(table, where)
    for table, key in TRADE_KEYS:
        dependencies += count(table, f'{key} IN (SELECT appointment_no FROM ord_appointment) OR '
                              f'{key} IN (SELECT hold_no FROM rsv_booking)')
    listed = ','.join(map(repr, TABLES))
    for view, schema, name in [
        ('information_schema.key_column_usage', 'table_schema', 'table_name'),
        ('information_schema.table_privileges','table_schema','table_name'),
        ('information_schema.column_privileges','table_schema','table_name'),
    ]:
        fk = ' AND referenced_table_name IS NOT NULL' if view.endswith('key_column_usage') else ''
        dependencies += count(view, f"{schema}='n_trade_full' AND {name} IN ({listed}){fk}")
    dependencies += count('performance_schema.prepared_statements_instances',
                          "sql_text REGEXP 'n_trade_full.*(" + '|'.join(TABLES) + ")'")
    return {'dependencies.sql': dependencies, 'check.sql': tx + before + 'ROLLBACK;\n', 'apply.sql': apply,
            'verify.sql': tx + after + 'ROLLBACK;\n', 'where.txt': selected+'\n',
            'industry.sql': fingerprints(industry, scope), 'trade.sql': fingerprints(trade, scope)}


if __name__ == '__main__':
    dest = Path(sys.argv[2])
    dest.mkdir(mode=0o700)
    for name, content in render(Path(sys.argv[1]).read_text().splitlines()).items():
        (dest/name).write_text(content)
