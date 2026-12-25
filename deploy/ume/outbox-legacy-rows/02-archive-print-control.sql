-- 把没有来源标记的「打印控制」事件（ORDER_PRINT_CONTROL_CHANGED）归档，让统一模式能启动。**没有执行过；执行要用户批准。**
-- 只动这一种类型，别的类型一行不碰。前提、理由、回退见 README。
-- 用法：把 01 号第 2 步里这个类型的条数之和填进来，再执行；不加 --force：
--     mysql --default-character-set=utf8mb4 <发件箱所在的库> < 02-archive-print-control.sql
-- 条数对不上就报 Check constraint 'outbox_archive_guard' is violated 中止，事务没提交，一行都不改。
-- 可重复执行：做完之后填 0 再跑，什么都不改。按 README 回退之后也能再归档，每次归档各留一份痕。
SET @approved_rows = -1; -- 01 号脚本给出的条数
SET @approval = '';      -- 谁、何时批准

CREATE TEMPORARY TABLE outbox_archive_assertion (
    passed TINYINT NOT NULL,
    CONSTRAINT outbox_archive_guard CHECK (passed = 1)
) ENGINE = InnoDB;

START TRANSACTION;

SELECT COUNT(*) INTO @found FROM sys_outbox
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED') AND event_type = 'ORDER_PRINT_CONTROL_CHANGED'
   FOR UPDATE;
INSERT INTO outbox_archive_assertion SELECT @found = @approved_rows AND @approval <> '';

-- 留痕：每条一行，记原状态。请求号 32 位（列是 32 或 64 位都放得下），带上时刻，回退后再归档不会重号。
-- 不用 MD5()：MySQL 9.7 默认没有这个函数；SHA2() 在 8.0 与 9.7 都有
INSERT INTO sys_outbox_operation (request_id, event_no, handler_id, operation, actor, reason,
                                  original_error, original_attempt_count, before_status, after_status, created_at)
SELECT LEFT(SHA2(CONCAT('ARCHIVE:', event_no, ':', NOW(6)), 256), 32), event_no, '*', 'ARCHIVE', 'MIGRATION',
       CONCAT('D33 legacy print control; approved by ', @approval),
       last_error, retry_count, status, 'ARCHIVED', NOW()
  FROM sys_outbox
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED') AND event_type = 'ORDER_PRINT_CONTROL_CHANGED';

UPDATE sys_outbox SET status = 'ARCHIVED', next_retry_at = NULL
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED') AND event_type = 'ORDER_PRINT_CONTROL_CHANGED';
SET @archived = ROW_COUNT();
INSERT INTO outbox_archive_assertion SELECT @archived = @found;

COMMIT;
DROP TEMPORARY TABLE outbox_archive_assertion;

-- 还有没有别的行会挡启动：没有输出才能启动
SELECT event_type, status, COUNT(*) AS still_blocking FROM sys_outbox
 WHERE source_system IS NULL AND status IN ('PENDING', 'FAILED') GROUP BY event_type, status;
