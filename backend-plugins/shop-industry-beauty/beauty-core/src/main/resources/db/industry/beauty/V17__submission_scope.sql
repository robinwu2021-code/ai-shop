-- 美业送审读模型。在维护窗口内执行并核对回填后再开放相关写入。
ALTER TABLE `bty_service_submission`
  ADD COLUMN `order_store_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '有效工单的门店，未挂单预付仅关联本店工单',
  ADD COLUMN `paid_opened_at` datetime(3) DEFAULT NULL COMMENT '已付复查用，有效工单未冻结且在办时为工单创建时刻',
  ADD COLUMN `prepay_confirmed` tinyint NOT NULL DEFAULT '0' COMMENT '未挂工单的预约是否有效且已确认',
  ADD KEY `idx_bty_submission_paid` (`tenant_no`,`paid_opened_at`,`prepay_confirmed`),
  ADD KEY `idx_bty_submission_work` (`tenant_no`,`entity_no`,`work_order_no`);
ALTER TABLE `bty_trade_binding` ADD KEY `idx_bty_binding_submission` (`tenant_no`,`entity_no`,`submission_no`);

-- 送审行创建和换父时按唯一键锁读，防止与父行变更交错写入旧值。
DELIMITER $$
CREATE TRIGGER bty_submission_scope_bi BEFORE INSERT ON bty_service_submission FOR EACH ROW
BEGIN
  DECLARE shop VARCHAR(32) DEFAULT NULL;
  DECLARE opened DATETIME(3) DEFAULT NULL;
  DECLARE confirmed TINYINT DEFAULT 0;
  DECLARE CONTINUE HANDLER FOR NOT FOUND BEGIN END;
  IF NEW.work_order_no IS NOT NULL THEN
    SELECT store_no,IF(scope_frozen=0 AND status IN ('OPEN','IN_SERVICE'),created_at,NULL)
      INTO shop,opened FROM bty_work_order
      WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND work_order_no=NEW.work_order_no
        AND deleted=0 FOR SHARE;
  ELSEIF NEW.appointment_no IS NOT NULL THEN
    SELECT status='CONFIRMED' INTO confirmed FROM bty_appointment
      WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
        AND deleted=0 FOR SHARE;
    SELECT store_no,IF(scope_frozen=0 AND status IN ('OPEN','IN_SERVICE'),created_at,NULL)
      INTO shop,opened FROM bty_work_order
      WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
        AND store_no=NEW.store_no AND deleted=0 FOR SHARE;
  END IF;
  SET NEW.order_store_no=shop, NEW.paid_opened_at=opened, NEW.prepay_confirmed=confirmed;
END$$

CREATE TRIGGER bty_submission_scope_bu BEFORE UPDATE ON bty_service_submission FOR EACH ROW
BEGIN
  DECLARE shop VARCHAR(32) DEFAULT NULL;
  DECLARE opened DATETIME(3) DEFAULT NULL;
  DECLARE confirmed TINYINT DEFAULT 0;
  DECLARE CONTINUE HANDLER FOR NOT FOUND BEGIN END;
  IF OLD.tenant_no<>NEW.tenant_no OR OLD.entity_no<>NEW.entity_no OR OLD.store_no<>NEW.store_no
    OR NOT (OLD.appointment_no <=> NEW.appointment_no) OR NOT (OLD.work_order_no <=> NEW.work_order_no) THEN
    IF NEW.work_order_no IS NOT NULL THEN
      SELECT store_no,IF(scope_frozen=0 AND status IN ('OPEN','IN_SERVICE'),created_at,NULL)
        INTO shop,opened FROM bty_work_order
        WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND work_order_no=NEW.work_order_no
          AND deleted=0 FOR SHARE;
    ELSEIF NEW.appointment_no IS NOT NULL THEN
      SELECT status='CONFIRMED' INTO confirmed FROM bty_appointment
        WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
          AND deleted=0 FOR SHARE;
      SELECT store_no,IF(scope_frozen=0 AND status IN ('OPEN','IN_SERVICE'),created_at,NULL)
        INTO shop,opened FROM bty_work_order
        WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
          AND store_no=NEW.store_no AND deleted=0 FOR SHARE;
    END IF;
    SET NEW.order_store_no=shop, NEW.paid_opened_at=opened, NEW.prepay_confirmed=confirmed;
  END IF;
END$$

-- 工单与预约的变更只维护派生列，不触碰送审的业务版本、审计时间和交易状态。
CREATE TRIGGER bty_order_submission_ai AFTER INSERT ON bty_work_order FOR EACH ROW
BEGIN
  UPDATE bty_service_submission SET order_store_no=IF(NEW.deleted=0,NEW.store_no,NULL),
    paid_opened_at=IF(NEW.deleted=0 AND NEW.scope_frozen=0 AND NEW.status IN ('OPEN','IN_SERVICE'),NEW.created_at,NULL),
    updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND work_order_no=NEW.work_order_no;
  IF NEW.appointment_no IS NOT NULL THEN
    UPDATE bty_service_submission SET order_store_no=IF(NEW.deleted=0,NEW.store_no,NULL),
      paid_opened_at=IF(NEW.deleted=0 AND NEW.scope_frozen=0 AND NEW.status IN ('OPEN','IN_SERVICE'),NEW.created_at,NULL),
      updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
      AND store_no=NEW.store_no AND work_order_no IS NULL;
  END IF;
END$$

CREATE TRIGGER bty_order_submission_au AFTER UPDATE ON bty_work_order FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR OLD.entity_no<>NEW.entity_no OR NOT (OLD.appointment_no <=> NEW.appointment_no)
    OR OLD.work_order_no<>NEW.work_order_no OR OLD.store_no<>NEW.store_no;
  IF moved THEN
    UPDATE bty_service_submission SET order_store_no=NULL, paid_opened_at=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND work_order_no=OLD.work_order_no;
    IF OLD.appointment_no IS NOT NULL THEN
      UPDATE bty_service_submission SET order_store_no=NULL, paid_opened_at=NULL, updated_at=updated_at
      WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND appointment_no=OLD.appointment_no
        AND store_no=OLD.store_no AND work_order_no IS NULL;
    END IF;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR OLD.scope_frozen<>NEW.scope_frozen OR OLD.created_at<>NEW.created_at
    OR (OLD.status IN ('OPEN','IN_SERVICE'))<>(NEW.status IN ('OPEN','IN_SERVICE')) THEN
    UPDATE bty_service_submission SET order_store_no=IF(NEW.deleted=0,NEW.store_no,NULL),
      paid_opened_at=IF(NEW.deleted=0 AND NEW.scope_frozen=0 AND NEW.status IN ('OPEN','IN_SERVICE'),NEW.created_at,NULL),
      updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND work_order_no=NEW.work_order_no;
    IF NEW.appointment_no IS NOT NULL THEN
      UPDATE bty_service_submission SET order_store_no=IF(NEW.deleted=0,NEW.store_no,NULL),
        paid_opened_at=IF(NEW.deleted=0 AND NEW.scope_frozen=0 AND NEW.status IN ('OPEN','IN_SERVICE'),NEW.created_at,NULL),
        updated_at=updated_at
      WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no
        AND store_no=NEW.store_no AND work_order_no IS NULL;
    END IF;
  END IF;
END$$

CREATE TRIGGER bty_order_submission_ad AFTER DELETE ON bty_work_order FOR EACH ROW
BEGIN
  UPDATE bty_service_submission SET order_store_no=NULL, paid_opened_at=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND work_order_no=OLD.work_order_no;
  IF OLD.appointment_no IS NOT NULL THEN
    UPDATE bty_service_submission SET order_store_no=NULL, paid_opened_at=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND appointment_no=OLD.appointment_no
      AND store_no=OLD.store_no AND work_order_no IS NULL;
  END IF;
END$$

CREATE TRIGGER bty_appt_submission_ai AFTER INSERT ON bty_appointment FOR EACH ROW
BEGIN
  UPDATE bty_service_submission SET prepay_confirmed=(NEW.deleted=0 AND NEW.status='CONFIRMED'), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no AND work_order_no IS NULL;
END$$

CREATE TRIGGER bty_appt_submission_au AFTER UPDATE ON bty_appointment FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR OLD.entity_no<>NEW.entity_no OR NOT (OLD.appointment_no <=> NEW.appointment_no);
  IF moved THEN
    UPDATE bty_service_submission SET prepay_confirmed=0, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND appointment_no=OLD.appointment_no AND work_order_no IS NULL;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR (OLD.status='CONFIRMED')<>(NEW.status='CONFIRMED') THEN
    UPDATE bty_service_submission SET prepay_confirmed=(NEW.deleted=0 AND NEW.status='CONFIRMED'), updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND appointment_no=NEW.appointment_no AND work_order_no IS NULL;
  END IF;
END$$

CREATE TRIGGER bty_appt_submission_ad AFTER DELETE ON bty_appointment FOR EACH ROW
BEGIN
  UPDATE bty_service_submission SET prepay_confirmed=0, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND appointment_no=OLD.appointment_no AND work_order_no IS NULL;
END$$

DELIMITER ;

UPDATE bty_service_submission s LEFT JOIN bty_work_order w ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
  AND w.work_order_no=s.work_order_no AND w.deleted=0
SET s.order_store_no=w.store_no, s.updated_at=s.updated_at,
    s.paid_opened_at=IF(w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'),w.created_at,NULL)
WHERE s.work_order_no IS NOT NULL;

UPDATE bty_service_submission s LEFT JOIN bty_work_order w ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
  AND w.appointment_no=s.appointment_no AND w.store_no=s.store_no AND w.deleted=0
LEFT JOIN bty_appointment a ON a.tenant_no=s.tenant_no AND a.entity_no=s.entity_no
  AND a.appointment_no=s.appointment_no AND a.deleted=0
SET s.order_store_no=w.store_no, s.updated_at=s.updated_at, s.prepay_confirmed=IF(a.status='CONFIRMED',1,0),
    s.paid_opened_at=IF(w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'),w.created_at,NULL)
WHERE s.work_order_no IS NULL AND s.appointment_no IS NOT NULL;
