# 06 数据库层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 代码在用的交易域表 235 张：设计表 108、非设计表 127。

| 设计库 | 设计表 | 非设计表 |
|---|---:|---:|
| n_base | 3 | 0 |
| n_industry | 41 | 0 |
| n_member-待迁出 | 1 | 0 |
| n_trade | 63 | 0 |
| （非设计） | 0 | 127 |

**被最多 Mapper 碰的表**（一表多写，收口对象）

| 表 | Mapper 数 | 方案 |
|---|---:|---|
| `ord_store_order` | 17 |  |
| `ord_item` | 10 | T1 |
| `ord_payment` | 9 | T2 |
| `bty_work_order` | 8 |  |
| `ord_after_sale` | 8 | T4 |
| `ord_pay_group` | 8 |  |
| `fnb_order_batch` | 7 |  |
| `ord_refund_obligation` | 7 | T4 |
| `bty_service_task` | 6 |  |
| `bty_appointment` | 5 |  |
| `fnb_return` | 5 |  |
| `bty_appointment_item` | 4 |  |

明细：[tables.tsv](tables.tsv)。
