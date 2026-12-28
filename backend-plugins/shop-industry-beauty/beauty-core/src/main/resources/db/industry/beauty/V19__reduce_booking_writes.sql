-- 预约明细与送审回到原始关联。父行创建不再对尚不存在的明细和送审做范围更新。
-- 暂停相关写入再执行。旧应用依赖待清理列，须在同一维护窗口切换。
DROP TRIGGER IF EXISTS bty_submission_scope_bi;
DROP TRIGGER IF EXISTS bty_submission_scope_bu;
DROP TRIGGER IF EXISTS bty_order_submission_ai;
DROP TRIGGER IF EXISTS bty_order_submission_au;
DROP TRIGGER IF EXISTS bty_order_submission_ad;
DROP TRIGGER IF EXISTS bty_appt_submission_ai;
DROP TRIGGER IF EXISTS bty_appt_submission_au;
DROP TRIGGER IF EXISTS bty_appt_submission_ad;
DROP TRIGGER IF EXISTS bty_unit_scope_bi;
DROP TRIGGER IF EXISTS bty_unit_scope_bu;
DROP TRIGGER IF EXISTS bty_booking_segment_ai;
DROP TRIGGER IF EXISTS bty_booking_segment_au;
DROP TRIGGER IF EXISTS bty_booking_segment_ad;
ALTER TABLE bty_service_submission
  DROP INDEX idx_bty_submission_work, DROP INDEX idx_bty_submission_paid, DROP COLUMN order_store_no, DROP COLUMN paid_opened_at,
  DROP COLUMN prepay_confirmed,
  ADD INDEX idx_bty_submission_prepay (tenant_no, work_order_no, action, trade_state, trade_observed_at);
ALTER TABLE rsv_booking_unit DROP COLUMN source_appointment_no;
-- 来源改派和换技师只改主记录，避免交叉持有逾期索引与主键。保留提醒的过滤和排序前缀。
ALTER TABLE rsv_booking_segment DROP INDEX idx_rcs_overdue,
  ADD KEY `idx_rcs_overdue` (`tenant_no`,`deleted`,`actual_end_at`,`expected_end_at` DESC,`id`);

DELIMITER $$
CREATE TRIGGER bty_booking_segment_ai AFTER INSERT ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=IF(NEW.deleted=0 AND NEW.source_type='APPOINTMENT',NEW.source_no,NULL), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND occupation_no=NEW.hold_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_booking_segment_au AFTER UPDATE ON rsv_booking FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.hold_no <=> NEW.hold_no);
  IF moved THEN
    UPDATE rsv_booking_segment SET source_appointment_no=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND occupation_no=OLD.hold_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR OLD.source_type<>NEW.source_type OR OLD.source_no<>NEW.source_no THEN
    UPDATE rsv_booking_segment SET source_appointment_no=IF(NEW.deleted=0 AND NEW.source_type='APPOINTMENT',NEW.source_no,NULL), updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND occupation_no=NEW.hold_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
END$$

CREATE TRIGGER bty_booking_segment_ad AFTER DELETE ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND occupation_no=OLD.hold_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

DELIMITER ;

DELIMITER $$
-- 调用方已有事务时不提交、不回滚。自动提交时先设置下一笔隔离级别。
-- 若外部使用了显式 START TRANSACTION 但未切换自动提交，SET TRANSACTION 返回 1568，此时沿用外部事务。
CREATE PROCEDURE bty_current_binding(IN p_entity VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_store VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin, IN p_order VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin)
READS SQL DATA SQL SECURITY INVOKER
BEGIN
  DECLARE validOrder BOOLEAN;
  DECLARE started BOOLEAN DEFAULT FALSE;
  DECLARE caller_active BOOLEAN DEFAULT FALSE;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    IF started THEN ROLLBACK; END IF;
    RESIGNAL;
  END;
  IF @@autocommit THEN
    BEGIN
      DECLARE CONTINUE HANDLER FOR 1568 SET caller_active=TRUE;
      SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
    END;
    IF NOT caller_active THEN
      START TRANSACTION READ ONLY;
      SET started=TRUE;
    END IF;
  END IF;
  SELECT EXISTS (SELECT 1 FROM bty_work_order WHERE tenant_no='MAIN' AND entity_no=p_entity
             AND store_no=p_store AND work_order_no=p_order AND deleted=0) INTO validOrder;
  IF validOrder THEN
    SELECT /*+ JOIN_FIXED_ORDER() JOIN_INDEX(t idx_bty_service_task_1) JOIN_INDEX(b uk_bty_trade_binding_2) */
           b.* FROM bty_service_task t
    JOIN bty_trade_binding b ON b.tenant_no=t.tenant_no AND b.entity_no=t.entity_no
      AND b.task_no=t.task_no AND b.binding_revision=t.binding_revision AND b.deleted=0
    JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
      AND s.submission_no=b.submission_no AND s.deleted=0 AND s.store_no=p_store
      AND s.work_order_no=t.work_order_no
    WHERE t.tenant_no='MAIN' AND t.entity_no=p_entity AND t.deleted=0 AND t.work_order_no=p_order
    ORDER BY b.source_no,b.source_line_ref,b.task_no,b.binding_no;
  ELSE
    SELECT * FROM bty_trade_binding WHERE FALSE;
  END IF;
  IF started THEN COMMIT; END IF;
END$$
DELIMITER ;

DELIMITER $$
-- 未挂单预付与已挂单候选互斥。每批最多 100 个键，按时间与主键续取。
-- 先按父记录筛选，再从本批键检查任务版本，最后只读入选送审的完整行。
CREATE PROCEDURE bty_due(IN p_before DATETIME(6), IN p_open DATETIME(6), IN p_up DATETIME(6), IN p_limit INT)
READS SQL DATA SQL SECURITY INVOKER
BEGIN
  DECLARE started BOOLEAN DEFAULT FALSE;
  DECLARE caller_active BOOLEAN DEFAULT FALSE;
  DECLARE candidates JSON;
  DECLARE valid_ids JSON DEFAULT JSON_ARRAY();
  DECLARE page_ids JSON;
  DECLARE stamp DATETIME(3);
  DECLARE next_stamp DATETIME(3);
  DECLARE last_id BIGINT UNSIGNED DEFAULT 0;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    IF started THEN ROLLBACK; END IF;
    RESIGNAL;
  END;
  IF @@autocommit THEN
    BEGIN
      DECLARE CONTINUE HANDLER FOR 1568 SET caller_active=TRUE;
      SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
    END;
    IF NOT caller_active THEN
      START TRANSACTION READ ONLY;
      SET started=TRUE;
    END IF;
  END IF;
  IF p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 100 THEN SET p_limit=0; END IF;
  scan_page: WHILE JSON_LENGTH(valid_ids)<p_limit DO
    SELECT JSON_ARRAYAGG(JSON_ARRAY(d.id,d.entity_no,d.submission_no,d.work_order_no)),MAX(d.trade_observed_at)
      INTO candidates,next_stamp
    FROM (
      SELECT s.id,s.entity_no,s.submission_no,s.work_order_no,s.trade_observed_at
      FROM bty_work_order w JOIN bty_service_submission s ON s.tenant_no=w.tenant_no
        AND s.entity_no=w.entity_no AND s.work_order_no=w.work_order_no
      WHERE w.tenant_no='MAIN' AND w.deleted=0 AND w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE')
        AND w.created_at>=p_open AND s.deleted=0 AND s.trade_state='PAID' AND s.trade_observed_at<=p_before
        AND s.action IN ('APPOINTMENT_PREPAY','STORE_SALE')
        AND (stamp IS NULL OR (s.trade_observed_at,s.id)>(stamp,last_id))
      UNION ALL
      SELECT s.id,s.entity_no,s.submission_no,s.work_order_no,s.trade_observed_at
      FROM bty_service_submission s
      WHERE s.tenant_no='MAIN' AND s.deleted=0 AND s.work_order_no IS NULL
        AND s.action='APPOINTMENT_PREPAY' AND s.trade_state='PAID' AND s.trade_observed_at<=p_before
        AND (stamp IS NULL OR (s.trade_observed_at,s.id)>(stamp,last_id))
        AND (EXISTS (SELECT 1 FROM bty_work_order w WHERE w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
             AND w.appointment_no=s.appointment_no AND w.store_no=s.store_no AND w.deleted=0
             AND w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'))
          OR (s.trade_observed_at<=p_up AND EXISTS (SELECT 1 FROM bty_appointment a WHERE a.tenant_no=s.tenant_no
             AND a.entity_no=s.entity_no AND a.appointment_no=s.appointment_no AND a.deleted=0 AND a.status='CONFIRMED')))
      ORDER BY trade_observed_at,id LIMIT 100
    ) d;
    IF candidates IS NULL THEN LEAVE scan_page; END IF;

    SELECT JSON_ARRAYAGG(c.id) INTO page_ids
    FROM JSON_TABLE(candidates,'$[*]' COLUMNS (
      id BIGINT UNSIGNED PATH '$[0]', entity_no VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[1]',
      submission_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[2]',
      work_order_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[3]')) c
    WHERE c.work_order_no IS NULL OR EXISTS (
      SELECT 1 FROM bty_trade_binding b JOIN bty_service_task t ON t.tenant_no=b.tenant_no
        AND t.entity_no=b.entity_no AND t.task_no=b.task_no AND t.binding_revision=b.binding_revision AND t.deleted=0
      WHERE b.tenant_no='MAIN' AND b.entity_no=c.entity_no AND b.submission_no=c.submission_no
        AND b.deleted=0 AND t.work_order_no=c.work_order_no AND t.status='PENDING');
    IF page_ids IS NOT NULL THEN SET valid_ids=JSON_MERGE_PRESERVE(valid_ids,page_ids); END IF;
    IF JSON_LENGTH(candidates)<100 OR JSON_LENGTH(valid_ids)>=p_limit THEN LEAVE scan_page; END IF;
    SET stamp=next_stamp;
    SELECT MAX(s.id) INTO last_id FROM bty_service_submission s
      JOIN JSON_TABLE(candidates,'$[*]' COLUMNS (id BIGINT UNSIGNED PATH '$[0]')) c ON c.id=s.id
      WHERE s.trade_observed_at=stamp;
  END WHILE;
  SELECT s.* FROM bty_service_submission s JOIN JSON_TABLE(valid_ids,'$[*]' COLUMNS (
    id BIGINT UNSIGNED PATH '$')) v ON s.id=v.id
  WHERE s.tenant_no='MAIN' ORDER BY s.trade_observed_at,s.id LIMIT p_limit;
  IF started THEN COMMIT; END IF;
END$$
DELIMITER ;
