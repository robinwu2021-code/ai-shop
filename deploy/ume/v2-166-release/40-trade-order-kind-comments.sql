-- 40：只改注释（订单改造 Q5，2026-12-15）。门店订单 ord_store_order、合并支付单 ord_pay_group 的
--     admission_kind、customer_kind、status 三列注释跟上代码实际写入的值：
--     受理方式补 LEGACY_FUNDED / MANUAL_OFFLINE / STORE_SALE（原注释写的 ORDINARY / MANUAL 代码里没有）；
--     顾客类型补 USER / WALK_IN / CHANNEL（原注释写的 MEMBER 代码里没有）；状态注释改用新名「门店订单」「合并支付单」。
--     注释原文取自设计 DDL 05-n_trade.sql（由 scripts/gen-retail-ddl.py 生成）。**未经用户批准不得在 .61 执行**。
-- 目标库：.61 **n_trade_full**，且 **39 号脚本已执行**（表名已是 ord_store_order / ord_pay_group）。
--     mysql --default-character-set=utf8mb4 n_trade_full < 40-trade-order-kind-comments.sql （不加 --force）
-- 不改类型、可空、默认值、排序规则，不动数据。闸门同 37：第 0 步逐列比对，6 列全对上才改，否则每步只打印 skipped；
--     每条带 ALGORITHM=INSTANT，定义不同直接报错，不会重建表。lock_wait_timeout 5 秒。
-- 可重复执行；与包无关（新旧包都不读注释）。回退：不需要（只是说明文字）。

SET SESSION lock_wait_timeout = 5;

-- 0. 核对：库应为 n_trade_full；下表应有 6 行、每行 matches 都为 1；@ok 为 1 才会改
SELECT DATABASE() AS db;
SELECT c.table_name, c.column_name, c.column_type, c.is_nullable, c.column_default, c.collation_name,
       (c.column_type = e.t AND c.is_nullable = e.n AND c.column_default <=> e.d AND c.collation_name = e.c) AS matches
  FROM information_schema.columns c
  JOIN (SELECT 'ord_pay_group' AS tb, 'admission_kind' AS cn, 'varchar(24)' AS t, 'NO' AS n, 'LEGACY_FUNDED' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_pay_group' AS tb, 'customer_kind' AS cn, 'varchar(8)' AS t, 'NO' AS n, 'USER' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_pay_group' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'admission_kind' AS cn, 'varchar(24)' AS t, 'NO' AS n, 'LEGACY_FUNDED' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'customer_kind' AS cn, 'varchar(8)' AS t, 'NO' AS n, 'USER' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c) e ON e.tb = c.table_name AND e.cn = c.column_name
 WHERE c.table_schema = DATABASE()
 ORDER BY c.table_name, c.column_name;
SET @ok = (SELECT COUNT(*) = 6 FROM information_schema.columns c
  JOIN (SELECT 'ord_pay_group' AS tb, 'admission_kind' AS cn, 'varchar(24)' AS t, 'NO' AS n, 'LEGACY_FUNDED' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_pay_group' AS tb, 'customer_kind' AS cn, 'varchar(8)' AS t, 'NO' AS n, 'USER' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_pay_group' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'admission_kind' AS cn, 'varchar(24)' AS t, 'NO' AS n, 'LEGACY_FUNDED' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'customer_kind' AS cn, 'varchar(8)' AS t, 'NO' AS n, 'USER' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_store_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c) e ON e.tb = c.table_name AND e.cn = c.column_name
 WHERE c.table_schema = DATABASE()
   AND c.column_type = e.t AND c.is_nullable = e.n AND c.column_default <=> e.d AND c.collation_name = e.c);
SELECT @ok AS all_six_match;

-- 1. ord_pay_group.admission_kind
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_pay_group MODIFY COLUMN `admission_kind` varchar(24) NOT NULL DEFAULT ''LEGACY_FUNDED'' COMMENT ''受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_pay_group.admission_kind 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. ord_pay_group.customer_kind
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_pay_group MODIFY COLUMN `customer_kind` varchar(8) NOT NULL DEFAULT ''USER'' COMMENT ''顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_pay_group.customer_kind 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. ord_pay_group.status
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_pay_group MODIFY COLUMN `status` varchar(10) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''合并支付单状态：WAIT_PAY 待付款（旧行可能是同义的 TO_PAY）、TO_POINTS 待积分确认、TO_OFF_PAY 待线下付款、TO_CH_PAY 待渠道付款（预留，暂无写入）、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_pay_group.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. ord_store_order.admission_kind
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_store_order MODIFY COLUMN `admission_kind` varchar(24) NOT NULL DEFAULT ''LEGACY_FUNDED'' COMMENT ''受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_store_order.admission_kind 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. ord_store_order.customer_kind
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_store_order MODIFY COLUMN `customer_kind` varchar(8) NOT NULL DEFAULT ''USER'' COMMENT ''顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_store_order.customer_kind 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. ord_store_order.status
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_store_order MODIFY COLUMN `status` varchar(10) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''门店订单状态：WAIT_PAY 待付款（旧行可能是同义的 TO_PAY）、TO_FULFILL 已付款待履约、FULFILLING 履约中、COMPLETED 已完成（门店销售单付清即完成）、CANCELLED 已取消、CLOSED 售后关闭（旧值，暂无写入）、REFUNDED 已全额退款'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_store_order.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 7. 复核：定义不变、注释已更新
SELECT table_name, column_name, column_type, is_nullable, column_default, collation_name, column_comment
  FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name IN ('ord_store_order','ord_pay_group')
   AND column_name IN ('admission_kind','customer_kind','status')
 ORDER BY table_name, column_name;
