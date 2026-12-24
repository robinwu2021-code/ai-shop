# 行业库 n_industry：美业工单加商品列（V6）

状态：未执行。创建：2026-12-23。
依据：[TDD-美业随单买商品](../../../docs/technical/TDD-美业随单买商品.md)、[美业任务清单](../../../docs/technical/美业-任务清单.md) 2.22。

只给 `bty_work_order` 加一个可空列 `goods`，不动现有数据；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这一列，没有就起不来。

排在 [V5](../beauty-aftersale-industry/README.md) 之后，两份可以同一次执行。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V6__work_order_goods.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V6__work_order_goods.sql) | `fec7e1f8e1b5c889f562741001d10f0cf85037ebb5e9b29c073e09a8990cc47c` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 确认列还没有，应为 0；顺手记下行数：

   ```sql
   SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_industry' AND table_name='bty_work_order' AND column_name='goods';
   SELECT COUNT(*) FROM n_industry.bty_work_order;
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
{ echo 'SET NAMES utf8mb4;'; cat V6__work_order_goods.sql; } | mysqlw n_industry
```

## 执行后

1. 第一条查询应为 1；`SHOW CREATE TABLE n_industry.bty_work_order` 里 `goods` 是可空 `json`，中文注释没有乱码。
2. 行数不变，`goods` 全为空；.81 健康检查 200。

执行之后 V6 就算已发布，不能再改；以后让程序接管迁移，基线要记 6。

## 回退

新包还没上线，或已换回旧包，且没有工单带商品时才能删：

```sql
SELECT COUNT(*) FROM n_industry.bty_work_order WHERE goods IS NOT NULL;  -- 为 0 才往下
ALTER TABLE n_industry.bty_work_order DROP COLUMN goods;
```

有数据就留着，旧包不受影响。
