-- 43：门店订单、合并支付单的状态列放宽到 varchar(24)（订单改造 D3，2026-12-15）。
--     新包只写长名 WAIT_FULFILL / WAIT_OFFLINE_PAY / POINTS_PENDING（旧包写短写 TO_FULFILL / TO_OFF_PAY / TO_POINTS，
--     varchar(10) 放不下长名）；放宽后把旧行的短写一次改成长名（TO_PAY、TO_FULFILL、TO_OFF_PAY、TO_POINTS）。
--     **未经用户批准不得在 .61 执行**。
-- 目标库：.61 **n_trade_full**，且 **39 号脚本已执行**（40 号改过注释也行，本脚本连注释一起写定）。
--     mysql --default-character-set=utf8mb4 n_trade_full < 43-trade-order-status-widen.sql （不加 --force）
-- 顺序：**先跑本脚本再上新包**（新包往这两列写长名，列还是 10 时会写失败）。
-- 闸门：两列当前都是 varchar(10) NOT NULL DEFAULT 'WAIT_PAY' utf8mb4_0900_ai_ci 才改，否则每步只打印 skipped；
--     已是 24 的重跑也打印 skipped。utf8mb4 下 10→24 都在 1 字节长度前缀以内，ALGORITHM=INPLACE、LOCK=NONE 只改元数据，
--     不重建表；做不到会直接报错。lock_wait_timeout 5 秒。
-- 回退（先回旧包；旧包两种写法都认，一般不必回退）：长名放不回 10，要先改回短写再改列：
--     UPDATE ord_pay_group SET status = CASE status WHEN 'WAIT_OFFLINE_PAY' THEN 'TO_OFF_PAY' WHEN 'POINTS_PENDING' THEN 'TO_POINTS' END,
--       updated_at = updated_at WHERE status IN ('WAIT_OFFLINE_PAY','POINTS_PENDING');
--     UPDATE ord_store_order SET status = 'TO_FULFILL', updated_at = updated_at WHERE status = 'WAIT_FULFILL';
--     然后两张表 MODIFY COLUMN `status` varchar(10) …（定义取 v2 的设计 DDL）。

SET SESSION lock_wait_timeout = 5;

-- 0. 核对：库应为 n_trade_full；下表两行 matches 都为 1 才改
SELECT DATABASE() AS db;
SELECT c.table_name, c.column_type, c.is_nullable, c.column_default, c.collation_name,
       (c.column_type = 'varchar(10)' AND c.is_nullable = 'NO' AND c.column_default = 'WAIT_PAY'
        AND c.collation_name = 'utf8mb4_0900_ai_ci') AS matches
  FROM information_schema.columns c JOIN (SELECT 'ord_pay_group' AS tb UNION ALL SELECT 'ord_store_order') e ON e.tb = c.table_name
 WHERE c.table_schema = DATABASE() AND c.column_name = 'status';
SET @ok = (SELECT COUNT(*) = 2 FROM information_schema.columns c JOIN (SELECT 'ord_pay_group' AS tb UNION ALL SELECT 'ord_store_order') e ON e.tb = c.table_name
 WHERE c.table_schema = DATABASE() AND c.column_name = 'status' AND c.column_type = 'varchar(10)'
   AND c.is_nullable = 'NO' AND c.column_default = 'WAIT_PAY' AND c.collation_name = 'utf8mb4_0900_ai_ci');
SELECT @ok AS both_match;

-- 1. ord_pay_group.status
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_pay_group MODIFY COLUMN `status` varchar(24) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''合并支付单状态：WAIT_PAY 待付款、POINTS_PENDING 待积分确认、WAIT_OFFLINE_PAY 待线下付款、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）；旧行可能是同义的短写 TO_PAY、TO_POINTS、TO_OFF_PAY，TO_CH_PAY 预留未写'', ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''列定义与预期不符，ord_pay_group.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. ord_store_order.status
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_store_order MODIFY COLUMN `status` varchar(24) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''门店订单状态：WAIT_PAY 待付款、WAIT_FULFILL 已付款待履约、FULFILLING 履约中、COMPLETED 已完成（门店销售单付清即完成）、CANCELLED 已取消、CLOSED 售后关闭（旧值，暂无写入）、REFUNDED 已全额退款；旧行可能是同义的短写 TO_PAY、TO_FULFILL'', ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''列定义与预期不符，ord_store_order.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. 旧行的短写改成长名（状态机 D8：库里只留长名）。两列都已是 varchar(24) 才做；不动 version、updated_at。
--    旧包读两种写法都认；旧包正拿着短写做条件写的那一笔会冲突一次（报 CONFLICT，重试即可），所以放在停写窗口或低峰跑
SET @wide = (SELECT COUNT(*) = 2 FROM information_schema.columns WHERE table_schema = DATABASE()
  AND table_name IN ('ord_pay_group','ord_store_order') AND column_name = 'status' AND column_type = 'varchar(24)');
SELECT @wide AS both_wide;
SET @ddl = IF(@wide = 1, 'UPDATE ord_pay_group SET status = CASE status WHEN ''TO_PAY'' THEN ''WAIT_PAY'' WHEN ''TO_OFF_PAY'' THEN ''WAIT_OFFLINE_PAY'' WHEN ''TO_POINTS'' THEN ''POINTS_PENDING'' END, updated_at = updated_at WHERE status IN (''TO_PAY'',''TO_OFF_PAY'',''TO_POINTS'')',
  'SELECT ''状态列还不是 24，ord_pay_group 短写未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF(@wide = 1, 'UPDATE ord_store_order SET status = CASE status WHEN ''TO_PAY'' THEN ''WAIT_PAY'' WHEN ''TO_FULFILL'' THEN ''WAIT_FULFILL'' END, updated_at = updated_at WHERE status IN (''TO_PAY'',''TO_FULFILL'')',
  'SELECT ''状态列还不是 24，ord_store_order 短写未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 核对：两列已是 varchar(24)；各状态的行数（不应再有 TO_ 开头的）
SELECT table_name, column_type FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name IN ('ord_pay_group','ord_store_order') AND column_name = 'status';
SELECT 'ord_pay_group' AS tb, status, COUNT(*) AS n FROM ord_pay_group GROUP BY status
UNION ALL SELECT 'ord_store_order', status, COUNT(*) FROM ord_store_order GROUP BY status ORDER BY 1, 2;
