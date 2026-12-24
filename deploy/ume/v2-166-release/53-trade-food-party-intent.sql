-- 53：餐饮散客单（没有会员号，只有代客方）能写建单记录（清单 T25；审查单-交易库-餐饮散客建单约束-2026-12-22）。
-- 库：n_trade_full。**结构已批准（用户 2026-12-23），执行另批，不得自行执行。**
-- 只放宽 ord_create_intent 的一条 CHECK：多收一种「餐饮、user_no 为空串、有主体与门店」的行；原有几种组合不变。不加列、不改数据。
-- 换 CHECK 只能整表重建：期间可读不可写，所有行业建单都会等，挑低峰执行。等锁超过 5 秒就退出，什么都没改。
-- 可重复执行：已经放宽过就跳过；约束不存在时打印 stop，要先查清楚。最后一行必须是 1 才算成功。
SET NAMES utf8mb4;
SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;
SET @n = (SELECT COUNT(*) FROM information_schema.check_constraints
          WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party');
SET @food = (SELECT COUNT(*) FROM information_schema.check_constraints
             WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party'
               AND check_clause LIKE '%FOOD%');
SET @sql = IF(@n = 1 AND @food = 0, 'ALTER TABLE `ord_create_intent` DROP CHECK `ck_counter_intent_party`, ADD CONSTRAINT `ck_counter_intent_party` CHECK ((((`customer_kind` = _utf8mb4''USER'') and (`user_no` is not null) and (char_length(trim(`user_no`)) > 0) and (length(`user_no`) = length(trim(`user_no`))) and (`guest_no` is null) and (((`identity_revision` is not null) and (`identity_revision` > 0)) or ((`identity_revision` is null) and (`creation_kind` = _utf8mb4''COUNTER'') and (`admission_kind` = _utf8mb4''MANUAL_OFFLINE'') and (`caller` is not null) and (`caller` = _utf8mb4''BEAUTY'') and (`operation_no` is not null) and (`entity_no` is not null) and (`store_no` is not null) and (char_length(trim(`operation_no`)) > 0) and (char_length(trim(`entity_no`)) > 0) and (char_length(trim(`store_no`)) > 0)))) or ((`customer_kind` = _utf8mb4''GUEST'') and (`user_no` is null) and (`guest_no` is not null) and (char_length(trim(`guest_no`)) > 0) and (length(`guest_no`) = length(trim(`guest_no`))) and (`identity_revision` is not null) and (`identity_revision` > 0) and (`creation_kind` = _utf8mb4''COUNTER'') and (`admission_kind` = _utf8mb4''MANUAL_OFFLINE'') and (`caller` is not null) and (`caller` = _utf8mb4''BEAUTY'') and (`operation_no` is not null) and (`entity_no` is not null) and (`store_no` is not null) and (char_length(trim(`operation_no`)) > 0) and (char_length(trim(`entity_no`)) > 0) and (char_length(trim(`store_no`)) > 0))) or ((`customer_kind` = _utf8mb4''USER'') and (`user_no` is not null) and (`user_no` = _utf8mb4'''') and (`guest_no` is null) and (`identity_revision` is not null) and (`identity_revision` > 0) and (`creation_kind` = _utf8mb4''LEGACY'') and (`admission_kind` = _utf8mb4''LEGACY_FUNDED'') and (`caller` is not null) and (`caller` = _utf8mb4''FOOD'') and (`entity_no` is not null) and (`store_no` is not null) and (char_length(trim(`entity_no`)) > 0) and (char_length(trim(`store_no`)) > 0))), ALGORITHM=COPY, LOCK=SHARED',
  IF(@n = 0, 'SELECT ''stop: ck_counter_intent_party missing'' AS result', 'SELECT ''already relaxed, skipped'' AS result'));
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SELECT check_clause LIKE '%FOOD%' AS allows_food_party FROM information_schema.check_constraints
 WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_counter_intent_party';
