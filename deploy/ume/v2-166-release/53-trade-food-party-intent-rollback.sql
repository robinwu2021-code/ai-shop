-- 53 的回退：把 ord_create_intent 的约束改回原样。库：n_trade_full。结构已批准（用户 2026-12-23），执行另批，不得自行执行。
-- 写进第一张散客单之后就退不回去了：打印 skipped，要停用只能靠代码。
SET NAMES utf8mb4;
SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;
SET @n = (SELECT COUNT(*) FROM information_schema.check_constraints
          WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party');
SET @food = (SELECT COUNT(*) FROM information_schema.check_constraints
             WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party'
               AND check_clause LIKE '%FOOD%');
SET @rows = (SELECT COUNT(*) FROM ord_create_intent WHERE customer_kind = 'USER' AND (user_no IS NULL OR user_no = ''));
SET @sql = IF(@food = 1 AND @rows = 0, 'ALTER TABLE `ord_create_intent` DROP CHECK `ck_counter_intent_party`, ADD CONSTRAINT `ck_counter_intent_party` CHECK ((((`customer_kind` = _utf8mb4''USER'') and (`user_no` is not null) and (char_length(trim(`user_no`)) > 0) and (length(`user_no`) = length(trim(`user_no`))) and (`guest_no` is null) and (((`identity_revision` is not null) and (`identity_revision` > 0)) or ((`identity_revision` is null) and (`creation_kind` = _utf8mb4''COUNTER'') and (`admission_kind` = _utf8mb4''MANUAL_OFFLINE'') and (`caller` is not null) and (`caller` = _utf8mb4''BEAUTY'') and (`operation_no` is not null) and (`entity_no` is not null) and (`store_no` is not null) and (char_length(trim(`operation_no`)) > 0) and (char_length(trim(`entity_no`)) > 0) and (char_length(trim(`store_no`)) > 0)))) or ((`customer_kind` = _utf8mb4''GUEST'') and (`user_no` is null) and (`guest_no` is not null) and (char_length(trim(`guest_no`)) > 0) and (length(`guest_no`) = length(trim(`guest_no`))) and (`identity_revision` is not null) and (`identity_revision` > 0) and (`creation_kind` = _utf8mb4''COUNTER'') and (`admission_kind` = _utf8mb4''MANUAL_OFFLINE'') and (`caller` is not null) and (`caller` = _utf8mb4''BEAUTY'') and (`operation_no` is not null) and (`entity_no` is not null) and (`store_no` is not null) and (char_length(trim(`operation_no`)) > 0) and (char_length(trim(`entity_no`)) > 0) and (char_length(trim(`store_no`)) > 0))))', 'SELECT ''ck_counter_intent_party skipped'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SELECT check_clause LIKE '%FOOD%' AS allows_food_party FROM information_schema.check_constraints
 WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party';
