# 06 数据库层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 代码在用的交易域表 238 张：设计表 106、非设计表 132。

| 设计库 | 设计表 | 非设计表 |
|---|---:|---:|
| n_base | 3 | 0 |
| n_industry | 40 | 0 |
| n_member-待迁出 | 3 | 0 |
| n_trade | 60 | 0 |
| （非设计） | 0 | 132 |

**被最多 Mapper 碰的表**（一表多写，收口对象）

| 表 | Mapper 数 | 方案 |
|---|---:|---|
| `ord_store_order` | 17 |  |
| `ord_item` | 10 | T1 |
| `ord_after_sale` | 9 | T4 |
| `ord_pay_group` | 9 |  |
| `bty_work_order` | 7 |  |
| `fnb_order_batch` | 7 |  |
| `ord_payment` | 6 | T2 |
| `ord_refund_obligation` | 6 | T4 |
| `bty_service_task` | 5 |  |
| `fnb_return` | 5 |  |
| `ord_after_sale_item` | 5 | T4 |
| `pmt_user_coupon` | 5 | R2f |

明细：[tables.tsv](tables.tsv)。
