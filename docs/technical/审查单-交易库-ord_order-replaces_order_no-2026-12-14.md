# 审查单 · 交易库 `ord_order` 加 `replaces_order_no` 与索引

状态：**独立审查有条件通过（2026-12-14），条件已按下方 §6 补齐；待用户批准执行**。目标库 .61 `n_trade_full`；脚本 `deploy/ume/v2-166-release/34-trade-order-replaces.sql`，执行须用户在会话里逐项批准
关联：[TDD-门店销售单指定终端收款 §2.3](./TDD-门店销售单指定终端收款.md) · Pocket `04-执行计划/22-刷卡与权限-合并前完整方案-2026-12-14.md` §4.3 第 8–9 条
创建：2026-12-14

## 1 改什么

```sql
  `replaces_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '这张门店销售单替代的原单号（OD）：…',
  KEY `idx_order_replaces` (`tenant_no`, `store_no`, `replaces_order_no`)
```

只加可空列（INSTANT）与一个普通索引（INPLACE、LOCK=NONE），不改已有列、不加唯一约束。

落点：`scripts/gen-retail-ddl.py`（ADD_COLUMNS / NAMED_INDEX）→ `05-n_trade.sql`（基础 DDL 不在本仓库，按生成器的位置手工同步：加列在 `deleted` 之后、索引在键表末尾）、美业测试库 `V1__trade_design.sql`；
`schema-test-extra.sql` → `gen-mysql-test-schema.py` → `schema-mysql-test.sql`；`gen-trade-design-test-schema.py` → `schema-trade-design-mysql-test.sql`；`gen-trade-entities.py` → `store.entity.OrdOrder`。
旧实体 `trade.entity.OrdOrder` 不加字段，但生成实体 `store.entity.OrdOrder` 已含这一列，`OrderPlacementPortImpl` 的 `selectOne` 会展开它，`StoreTerminalPaymentServiceImpl#replaced` 也会查它。所以**新包连到没加列的库时，下单、刷卡入账都会报 `Unknown column`**：必须先执行脚本再换新包；回退时先回旧包，再 DROP。

## 2 为什么需要

22 号 D2：NearPay 返回需核对、收银端「保留原單，另開新單」后，原单若之后才付成功，钱会记到原单、新单又收一笔，顾客被扣两次而两端都发现不了。新单记下它替代的原单，原单那笔付成功时 ai-shop 才能判为异常 `DUPLICATE_AFTER_REORDER`，交给 B5 退回。
没有现成列可用：`ord_order` 的 `client_order_no` / `operation_no` 各有用途，挪用会破坏幂等。

## 3 读写口

| 位置 | 用法 |
|---|---|
| `StoreOrderServiceImpl#create` | 请求带 `replacesOrderNo`：先按本店门店销售单校验存在（否则 10404），建单事务内写入新单 |
| `StoreTerminalPaymentServiceImpl#settle` | 原单收款付成功、子单仍待付款时，按 `(tenant_no, store_no, replaces_order_no)` 查有没有未取消 / 未关闭的新单；有就判异常 |

## 4 审查要点（请审查人逐项核对）

1. 列宽 32 与 `order_no` 一致；`utf8mb4_bin` 与其它单号列一致。
2. 索引列序：查询条件是 tenant + store + replaces，等值匹配。
3. 不加唯一键：同一原单理论上可以被重开多次（第一张新单又结果不明时）。
4. 回退：无数据时可 DROP。

## 6 独立审查（2026-12-14）

结论：有条件通过。脚本安全、可重复执行；字符集与单号列一致；索引的三列正是 `replaced()` 的等值条件。条件与处理：

| 条件 | 处理 |
|---|---|
| 原文「没加列的库不受影响」与代码不符 | 已改正 §1：先脚本后新包，回退先回旧包 |
| 未写明目标库 | 脚本头与本单写明 `n_trade_full`，命令行带库名；脚本第 0 步打印 `DATABASE()`；README 补 34 |
| INSTANT 加列的前提 | 脚本头列出执行前只读核对：MySQL ≥ 8.0.29、`TOTAL_ROW_VERSIONS` < 64、`deleted` 列存在、无长事务 |
| 元数据锁排队 | 脚本开头 `SET SESSION lock_wait_timeout = 5` |
| 回退 | 先回旧包，确认 `replaces_order_no IS NOT NULL` 为 0 行再 DROP |

测试库 `schema-mysql-test.sql`、`schema-test-extra.sql` 的列没写 `COLLATE utf8mb4_bin`、也没建索引，只影响测试，不挡发布，后续顺手补。

