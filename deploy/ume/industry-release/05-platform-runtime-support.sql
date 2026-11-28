-- Run against n_platform with application writers paused and a verified backup.
-- The legacy schema is a migration source only. The application never receives its credentials.
-- Do not use mysql --force. MySQL DDL is committed per statement and must be inspected if interrupted.
CREATE TEMPORARY TABLE platform_runtime_assertion (
    passed TINYINT NOT NULL CHECK (passed = 1)
) ENGINE = InnoDB;

INSERT INTO platform_runtime_assertion
SELECT COUNT(*) = 5
FROM information_schema.tables
WHERE table_schema = 'ai_shop_ume' AND engine = 'InnoDB'
    AND table_name IN (
        'mkt_coupon', 'sys_idempotent', 'sys_event_consumed',
        'payment_collection_source', 'payment_collection_receipt'
    );

INSERT INTO platform_runtime_assertion
SELECT COUNT(*) = 0
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN (
    'mkt_coupon', 'sys_idempotent', 'sys_event_consumed',
    'payment_collection_source', 'payment_collection_receipt'
);

INSERT INTO platform_runtime_assertion
SELECT NOT EXISTS (SELECT 1 FROM ai_shop_ume.mkt_coupon)
   AND NOT EXISTS (
       SELECT 1 FROM information_schema.triggers
       WHERE event_object_schema = 'ai_shop_ume' AND event_object_table IN (
           'mkt_coupon', 'sys_idempotent', 'sys_event_consumed',
           'payment_collection_source', 'payment_collection_receipt'
       )
   )
   AND NOT EXISTS (
       SELECT 1 FROM information_schema.referential_constraints
       WHERE constraint_schema = 'ai_shop_ume' AND table_name IN (
           'mkt_coupon', 'sys_idempotent', 'sys_event_consumed',
           'payment_collection_source', 'payment_collection_receipt'
       )
   );

CREATE TABLE mkt_coupon LIKE ai_shop_ume.mkt_coupon;
CREATE TABLE sys_idempotent LIKE ai_shop_ume.sys_idempotent;
CREATE TABLE sys_event_consumed LIKE ai_shop_ume.sys_event_consumed;
CREATE TABLE payment_collection_source LIKE ai_shop_ume.payment_collection_source;
CREATE TABLE payment_collection_receipt LIKE ai_shop_ume.payment_collection_receipt;

START TRANSACTION;
INSERT INTO sys_idempotent SELECT * FROM ai_shop_ume.sys_idempotent;
INSERT INTO sys_event_consumed SELECT * FROM ai_shop_ume.sys_event_consumed;
INSERT INTO payment_collection_source SELECT * FROM ai_shop_ume.payment_collection_source;
INSERT INTO payment_collection_receipt SELECT * FROM ai_shop_ume.payment_collection_receipt;

INSERT INTO platform_runtime_assertion
SELECT (SELECT COUNT(*) FROM sys_idempotent) = (SELECT COUNT(*) FROM ai_shop_ume.sys_idempotent)
   AND (SELECT COUNT(*) FROM sys_event_consumed) = (SELECT COUNT(*) FROM ai_shop_ume.sys_event_consumed)
   AND (SELECT COUNT(*) FROM payment_collection_source) = (SELECT COUNT(*) FROM ai_shop_ume.payment_collection_source)
   AND (SELECT COUNT(*) FROM payment_collection_receipt) = (SELECT COUNT(*) FROM ai_shop_ume.payment_collection_receipt);
COMMIT;
