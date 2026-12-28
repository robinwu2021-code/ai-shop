-- 逾期提醒仅维护未结束段。在维护窗口内执行并核对回填后再开放相关写入。
ALTER TABLE `rsv_booking_segment`
  ADD COLUMN `source_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段所属有效预约占用的来源单号',
  ADD COLUMN `resource_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段当前有效资源的技师号，区别于开段快照',
  ADD KEY `idx_rcs_overdue` (`tenant_no`,`deleted`,`actual_end_at`,`expected_end_at` DESC,`id`,`entity_no`,`source_appointment_no`,`resource_personnel_no`,`source_group_ref`);

ALTER TABLE `rsv_booking_unit` ADD COLUMN `source_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未释放未核销单元的预约来源单号，使用时仍校验预约当前占用号';

-- 只有仍在进行的使用段需要维护提醒字段。段结束后清空，重新开放时按当前占用和资源重取。
DELIMITER $$
-- 待开工单元按来源取号。与使用段不同，此处不以占用头的删除标志过滤。
CREATE TRIGGER bty_unit_scope_bi BEFORE INSERT ON rsv_booking_unit FOR EACH ROW
BEGIN
  IF NEW.deleted=0 AND NEW.released_at IS NULL AND NEW.consumed_at IS NULL THEN
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.hold_no AND source_type='APPOINTMENT' FOR SHARE);
  ELSE
    SET NEW.source_appointment_no=NULL;
  END IF;
END$$

CREATE TRIGGER bty_unit_scope_bu BEFORE UPDATE ON rsv_booking_unit FOR EACH ROW
BEGIN
  IF NEW.deleted=1 OR NEW.released_at IS NOT NULL OR NEW.consumed_at IS NOT NULL THEN
    SET NEW.source_appointment_no=NULL;
  ELSEIF OLD.deleted=1 OR OLD.released_at IS NOT NULL OR OLD.consumed_at IS NOT NULL
      OR OLD.tenant_no<>NEW.tenant_no OR NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.hold_no <=> NEW.hold_no) THEN
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.hold_no AND source_type='APPOINTMENT' FOR SHARE);
  END IF;
END$$

CREATE TRIGGER bty_segment_scope_bi BEFORE INSERT ON rsv_booking_segment FOR EACH ROW
BEGIN
  IF NEW.actual_end_at IS NOT NULL OR NEW.deleted=1 THEN
    SET NEW.source_appointment_no=NULL, NEW.resource_personnel_no=NULL;
  ELSE
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.occupation_no AND source_type='APPOINTMENT' AND deleted=0 FOR SHARE);
    SET NEW.resource_personnel_no=(SELECT personnel_no FROM rsv_resource WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no AND deleted=0 FOR SHARE);
  END IF;
END$$

CREATE TRIGGER bty_segment_scope_bu BEFORE UPDATE ON rsv_booking_segment FOR EACH ROW
BEGIN
  IF NEW.actual_end_at IS NOT NULL OR NEW.deleted=1 THEN
    SET NEW.source_appointment_no=NULL, NEW.resource_personnel_no=NULL;
  ELSEIF OLD.actual_end_at IS NOT NULL OR OLD.deleted=1 OR OLD.tenant_no<>NEW.tenant_no
      OR OLD.entity_no<>NEW.entity_no OR OLD.occupation_no<>NEW.occupation_no OR OLD.resource_no<>NEW.resource_no THEN
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.occupation_no AND source_type='APPOINTMENT' AND deleted=0 FOR SHARE);
    SET NEW.resource_personnel_no=(SELECT personnel_no FROM rsv_resource WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no AND deleted=0 FOR SHARE);
  END IF;
END$$

CREATE TRIGGER bty_booking_segment_ai AFTER INSERT ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=IF(NEW.deleted=0 AND NEW.source_type='APPOINTMENT',NEW.source_no,NULL), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND occupation_no=NEW.hold_no
    AND actual_end_at IS NULL AND deleted=0;
  UPDATE rsv_booking_unit SET source_appointment_no=IF(NEW.source_type='APPOINTMENT',NEW.source_no,NULL),
    updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND hold_no=NEW.hold_no
    AND released_at IS NULL AND consumed_at IS NULL AND deleted=0;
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
  IF moved THEN
    UPDATE rsv_booking_unit SET source_appointment_no=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND hold_no=OLD.hold_no
      AND released_at IS NULL AND consumed_at IS NULL AND deleted=0;
  END IF;
  IF moved OR OLD.source_type<>NEW.source_type OR OLD.source_no<>NEW.source_no THEN
    UPDATE rsv_booking_unit SET source_appointment_no=IF(NEW.source_type='APPOINTMENT',NEW.source_no,NULL),
      updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND hold_no=NEW.hold_no
      AND released_at IS NULL AND consumed_at IS NULL AND deleted=0;
  END IF;
END$$

CREATE TRIGGER bty_booking_segment_ad AFTER DELETE ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND occupation_no=OLD.hold_no
    AND actual_end_at IS NULL AND deleted=0;
  UPDATE rsv_booking_unit SET source_appointment_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND hold_no=OLD.hold_no
    AND released_at IS NULL AND consumed_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_resource_segment_ai AFTER INSERT ON rsv_resource FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET resource_personnel_no=IF(NEW.deleted=0,NEW.personnel_no,NULL), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_resource_segment_au AFTER UPDATE ON rsv_resource FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.resource_no <=> NEW.resource_no);
  IF moved THEN
    UPDATE rsv_booking_segment SET resource_personnel_no=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND resource_no=OLD.resource_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR NOT (OLD.personnel_no <=> NEW.personnel_no) THEN
    UPDATE rsv_booking_segment SET resource_personnel_no=IF(NEW.deleted=0,NEW.personnel_no,NULL), updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
END$$

CREATE TRIGGER bty_resource_segment_ad AFTER DELETE ON rsv_resource FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET resource_personnel_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND resource_no=OLD.resource_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

DELIMITER ;

UPDATE rsv_booking_segment s LEFT JOIN rsv_booking b ON b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no
  AND b.hold_no=s.occupation_no AND b.source_type='APPOINTMENT' AND b.deleted=0
LEFT JOIN rsv_resource r ON r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no
  AND r.resource_no=s.resource_no AND r.deleted=0
SET s.source_appointment_no=b.source_no, s.resource_personnel_no=r.personnel_no, s.updated_at=s.updated_at
WHERE s.deleted=0 AND s.actual_end_at IS NULL;

UPDATE rsv_booking_unit u LEFT JOIN rsv_booking b ON b.tenant_no=u.tenant_no AND b.entity_no=u.entity_no
  AND b.hold_no=u.hold_no AND b.source_type='APPOINTMENT'
SET u.source_appointment_no=b.source_no, u.updated_at=u.updated_at
WHERE u.deleted=0 AND u.released_at IS NULL AND u.consumed_at IS NULL;
