-- 11：美业预约按交易库设计填值（美业-预约功能 Y1、Y3、Y4、Y5，2026-11-29）。
-- **与新包同时执行**：旧包只认 CHECKED_IN，先改数据会让在跑的旧包把已到店预约当成未知状态。
-- 库：交易句柄当前连的库（.61 为 n_trade_v2；切到 n_trade_full 后搬数时已是新值，不必再跑）。可重复执行。
-- 执行前备份：mysqldumpw n_trade_v2 ord_appointment ord_appointment_item ord_appointment_revision

-- Y1 到店状态：设计取值 ARRIVED（代码原写 CHECKED_IN）
UPDATE ord_appointment SET status='ARRIVED' WHERE tenant_no='MAIN' AND status='CHECKED_IN';

-- Y3 预约类型、Y4 人数：美业预约为 SERVICE、1 人（旧数据为空与 0）
UPDATE ord_appointment SET appointment_kind='SERVICE' WHERE tenant_no='MAIN' AND appointment_kind IS NULL;
UPDATE ord_appointment SET party_size=1 WHERE tenant_no='MAIN' AND party_size=0 AND appointment_kind='SERVICE';
UPDATE ord_appointment_revision r JOIN ord_appointment ap
    ON ap.tenant_no=r.tenant_no AND ap.entity_no=r.entity_no AND ap.appointment_no=r.appointment_no
SET r.party_size=1 WHERE r.tenant_no='MAIN' AND r.party_size=0 AND ap.appointment_kind='SERVICE';

-- Y5 预约内容：行类型 SERVICE；状态按「是否属于预约当前生效版、预约是否已取消或爽约」
UPDATE ord_appointment_item SET item_kind='SERVICE' WHERE tenant_no='MAIN' AND item_kind IS NULL;
UPDATE ord_appointment_item i
JOIN ord_appointment ap ON ap.tenant_no=i.tenant_no AND ap.entity_no=i.entity_no AND ap.appointment_no=i.appointment_no
LEFT JOIN (
    SELECT r.tenant_no, r.entity_no, r.appointment_no, j.appointment_item_no
    FROM ord_appointment ap2
    JOIN ord_appointment_revision r ON r.tenant_no=ap2.tenant_no AND r.entity_no=ap2.entity_no
      AND r.appointment_no=ap2.appointment_no AND r.arrangement_revision=ap2.current_revision AND r.deleted=0,
    JSON_TABLE(r.snapshot, '$.items[*]' COLUMNS (appointment_item_no VARCHAR(32) PATH '$.appointmentItemNo')) j
) cur ON cur.tenant_no=i.tenant_no AND cur.entity_no=i.entity_no AND cur.appointment_no=i.appointment_no
     AND cur.appointment_item_no=i.appointment_item_no
-- 修订模型之前建的预约没有当前修订号（.61 现有 10 条都是）：内容按预约是否取消或爽约判断
SET i.status = CASE WHEN ap.status IN ('CANCELLED','NO_SHOW') THEN 'CANCELLED'
                    WHEN ap.current_revision IS NULL OR ap.current_revision=0 THEN 'CONFIRMED'
                    WHEN cur.appointment_item_no IS NULL THEN 'CANCELLED'
                    ELSE 'CONFIRMED' END
WHERE i.tenant_no='MAIN' AND i.status IS NULL;
