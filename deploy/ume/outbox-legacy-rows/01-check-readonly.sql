-- 发件箱里没有来源标记的旧格式行：只读核对，只有 SELECT。连发件箱所在的库（见 README）执行。
SET SESSION TRANSACTION READ ONLY;

-- 0. 连对了没有：应只有一行，就是当前库
SELECT DATABASE() AS current_db, table_schema, table_rows AS rows_estimate
  FROM information_schema.tables WHERE table_name = 'sys_outbox' ORDER BY table_schema;

-- 0b. 留痕表的请求号有多长：02 号脚本写 32 位，request_id_length 要不小于 32（迁移 V471 是 64，设计 DDL 是 32）；没有输出 = 没有留痕表，不能归档
SELECT character_maximum_length AS request_id_length
  FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'sys_outbox_operation' AND column_name = 'request_id';

-- 1. 会不会挡住启动：统一模式下 blocking_rows 不为 0，服务就起不来；unified_rows 不为 0 说明早已切到统一模式
SELECT SUM(source_system IS NULL AND status IN ('PENDING', 'FAILED')) AS blocking_rows,
       SUM(source_system IS NULL AND status NOT IN ('PENDING', 'FAILED')) AS legacy_finished_rows,
       SUM(source_system IS NOT NULL) AS unified_rows,
       MIN(CASE WHEN source_system IS NOT NULL THEN created_at END) AS first_unified_at
  FROM sys_outbox;

-- 2. 挡住启动的行：哪些事件类型、什么状态、各多少条、最早最晚。02 号脚本要填的数是 ORDER_PRINT_CONTROL_CHANGED 各状态之和
SELECT event_type, status, COUNT(*) AS rows_n, MIN(created_at) AS first_at, MAX(created_at) AS last_at,
       MAX(retry_count) AS max_retry
  FROM sys_outbox
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED')
 GROUP BY event_type, status ORDER BY event_type, status;

-- 3. 逐条明细（不含事件内容），留底用
SELECT id, event_no, event_type, aggregate_type, aggregate_id, status, retry_count, created_at
  FROM sys_outbox
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED')
 ORDER BY id LIMIT 500;
