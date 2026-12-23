# 行业库 n_industry：美业服务售后（V5）

状态：未执行。创建：2026-12-23。
依据：[TDD-美业售后与按量退](../../../docs/technical/TDD-美业售后与按量退.md)、[美业任务清单](../../../docs/technical/美业-任务清单.md) 2.20。

只新建一张空表 `bty_service_aftersale`，不动现有的表和数据；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这张表，没有就起不来。

.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V5__service_aftersale.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V5__service_aftersale.sql) | `2c66d5821bbf4d93ddae14693a1569f1fb10b1f9696a73388caad26fe99b8f4a` |

`mysqlw` 的用法与备份方法见[上一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 确认表还没有，应为 0：

   ```sql
   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_service_aftersale';
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
{ echo 'SET NAMES utf8mb4;'; cat V5__service_aftersale.sql; } | mysqlw n_industry
```

## 执行后

1. 再跑一次上面的查询，应为 1；`SHOW CREATE TABLE n_industry.bty_service_aftersale` 与文件一致，中文注释没有乱码。
2. 其他表的行数不变；.81 健康检查 200。

执行之后 V5 就算已发布，不能再改；以后让程序接管迁移，基线要记 5。

## 回退

新包还没上线，或已换回旧包，且表里没有数据时才能删：

```sql
SELECT COUNT(*) FROM n_industry.bty_service_aftersale;  -- 为 0 才往下
DROP TABLE n_industry.bty_service_aftersale;
```

有数据就留着，旧包不受影响。
