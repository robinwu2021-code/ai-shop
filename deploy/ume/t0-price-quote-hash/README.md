# T0-a：交易库 `ord_price_quote` 补两列（.61 `n_trade_full`）

依据：[TDD-T0报价接主干开单](../../../docs/technical/TDD-T0报价接主干开单.md) §2.2。**执行前须用户批准**（应用账号无 DDL 权限，由 root 执行）。

不执行的后果：拆库部署上报价引擎写报价时报「列不存在」，任何经引擎的报价（零售结账、柜台、餐饮购物车、美业 BM04）都失败。

```sql
-- 先确认还没有这两列（有则跳过）
SELECT column_name FROM information_schema.columns
 WHERE table_schema='n_trade_full' AND table_name='ord_price_quote' AND column_name IN ('facts_hash','request_hash');

ALTER TABLE n_trade_full.ord_price_quote
  ADD COLUMN facts_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '计价输入事实摘要：复核报价时与重算结果比对' AFTER confirmed_by,
  ADD COLUMN request_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '报价请求（来源 + 意图）摘要：复核报价时与重算结果比对' AFTER facts_hash;
```

只加可空列，不改已有数据；回滚即 `DROP COLUMN` 两列。主库（未拆库）的状态取值改动由应用迁移 `V746__price_quote_design_status.sql` 随发版执行。
