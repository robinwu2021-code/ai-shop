# 06 数据库层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 代码在用的交易域表 279 张：设计表 105、非设计表 174。

| 设计库 | 设计表 | 非设计表 |
|---|---:|---:|
| n_industry | 30 | 0 |
| n_member | 3 | 0 |
| n_platform | 3 | 0 |
| n_trade | 69 | 0 |
| （非设计） | 0 | 174 |

**被最多 Mapper 碰的表**（一表多写，收口对象）

| 表 | Mapper 数 | 方案 |
|---|---:|---|
| `ord_sub_order` | 12 | T1 |
| `ord_after_sale` | 9 | T4 |
| `ord_order` | 9 | T1 |
| `bty_work_order` | 8 |  |
| `ord_item` | 7 | T1 |
| `bty_service_task` | 6 |  |
| `fnb_order_batch` | 6 |  |
| `prd_store_sku` | 6 | P1 |
| `bty_trade_binding` | 5 |  |
| `fnb_return` | 5 |  |
| `mch_booking_hold_unit` | 5 | R5 |
| `mch_booking_owner` | 5 | R5 |

明细：[tables.tsv](tables.tsv)。
