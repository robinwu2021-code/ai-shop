# 行业库 n_industry：美业售后加「不再处理」原因列（V7）

状态：未执行。创建：2026-12-23。
依据：[TDD-美业业绩归属与售后不再处理](../../../docs/technical/TDD-美业业绩归属与售后不再处理.md)、[美业任务清单](../../../docs/technical/美业-任务清单.md) 2.42。

只给 `bty_service_aftersale` 加一个可空列 `close_reason`，不动现有数据；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这一列，没有就起不来。

排在 [V5](../beauty-aftersale-industry/README.md)（建这张表）、[V6](../beauty-goods-industry/README.md) 之后，三份可以同一次按顺序执行。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V7__service_aftersale_close.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V7__service_aftersale_close.sql) | `8aaccc10967a3ea965ba9c6ece94b9e392c2901ef0edc8505a955de3d2d208e1` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 表已经建好，应为 1；列还没有，应为 0；顺手记下行数：

   ```sql
   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_service_aftersale';
   SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_industry' AND table_name='bty_service_aftersale' AND column_name='close_reason';
   SELECT COUNT(*) FROM n_industry.bty_service_aftersale;
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
{ echo 'SET NAMES utf8mb4;'; cat V7__service_aftersale_close.sql; } | mysqlw n_industry
```

## 执行后

1. 第二条查询应为 1；`SHOW CREATE TABLE n_industry.bty_service_aftersale` 里 `close_reason` 是可空 `varchar(200)`，中文注释没有乱码。
2. 行数不变，`close_reason` 全为空；.81 健康检查 200。

执行之后 V7 就算已发布，不能再改；以后让程序接管迁移，基线要记 7。

## 回退

新包还没上线，或已换回旧包，且没有标过不再处理的售后时才能删：

```sql
SELECT COUNT(*) FROM n_industry.bty_service_aftersale WHERE close_reason IS NOT NULL;  -- 为 0 才往下
ALTER TABLE n_industry.bty_service_aftersale DROP COLUMN close_reason;
```

有数据就留着，旧包不受影响。
