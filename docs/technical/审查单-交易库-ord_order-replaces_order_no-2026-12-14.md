# 审查单 · 交易库 `ord_order` 加 `replaces_order_no` 与索引

状态：**待独立审查、待用户批准**（设计 DDL、测试库、生成实体已在分支 `claude/merge-card-auth-1214` 上改好；**不在 .61 执行**，`deploy/ume/v2-166-release/34-trade-order-replaces.sql` 执行另需用户批准）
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
旧实体 `trade.entity.OrdOrder` **不加字段**：写读都用显式列名（建单时 `UPDATE … SET replaces_order_no`、回查 `replaces_order_no=?`），没加列的库只要不传 `replacesOrderNo` 就不受影响。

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
