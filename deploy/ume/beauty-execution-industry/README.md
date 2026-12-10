# 美业服务执行：.61 `n_industry` 变更

依据 [TDD-美业服务执行开工完工](../../../docs/technical/TDD-美业服务执行开工完工.md) §2.4（01）、[TDD-美业预约收口行业库](../../../docs/technical/TDD-美业预约收口行业库.md) §2.11（02）。

**状态：2026-12-10 已在 .61 `n_industry` 执行 01、02（用户批准「先核对再执行」，约 18:15 服务器时间）。**
执行前核对：01 的四列都不存在；只有旧唯一键；7 张表无空租户；`rsv_booking` 无重复当前行；现场列定义（类型、排序规则、可空）与脚本一致。
备份：.61 `~/backup/beauty-execution-industry-20261210/before.sql`（9 张表结构 + 数据；`bty_service_task` 4、`bty_work_order` 4、`rsv_schedule_rule` 1 条 INSERT，与现场行数一致）。
执行后核对：四列可空、`utf8mb4_bin`；`rsv_booking` 只剩 `uk_rsv_booking_current`，`rsv_booking_unit` 有 `idx_rsv_booking_unit_resource_start`；7 张表 `tenant_no` NOT NULL 默认 `MAIN`；行数不变。
回退：结构回退需手写反向 ALTER（删四列、恢复旧唯一键、删索引、租户改回可空）；数据以备份为准。

| 文件 | 改什么 | 前提 |
|---|---|---|
| `01-action-columns.sql` | `bty_service_task`、`bty_work_order` 各加可空两列 `action_key_hash`、`action_hash`；两表 `status` 注释改成真实取值 | 两列都不存在 |
| `02-booking-tenant-index.sql` | 美业自有 7 张表（`bty_appointment*`、`rsv_resource_bucket`、`rsv_booking`、`rsv_booking_unit`、`rsv_schedule_rule`）存量空租户补 `MAIN`，`tenant_no` 改 `NOT NULL DEFAULT 'MAIN'`；`rsv_booking` 当前占用唯一键换成带租户的 `uk_rsv_booking_current`；`rsv_booking_unit` 加 `idx_rsv_booking_unit_resource_start`；桶的两列计数改注释 | 旧唯一键还在、新唯一键与新索引都不存在 |

**顺序**：01 → 02 → 换新包。01 必须先于新包；02 与新包没有硬依赖（新包写入都带租户），同一次部署一起做。新包的实体带这两列，MyBatis-Plus 生成的查询会把列名写出来；库里没有时连现有的工单读取都报 `Unknown column`。

## 执行前核对（只读）

```sql
SELECT table_name, column_name FROM information_schema.columns
WHERE table_schema='n_industry' AND table_name IN ('bty_service_task','bty_work_order')
  AND column_name IN ('action_key_hash','action_hash');
-- 期望 0 行才执行 01；4 行说明已执行过，跳过；1–3 行是半截，停下来人工看。
SELECT COUNT(*) FROM n_industry.bty_service_task; SELECT COUNT(*) FROM n_industry.bty_work_order;
```

备份：执行前导出两张表（`mysqldump n_industry bty_service_task bty_work_order`），确认备份里有 `INSERT` 行（表非空时）。

02 执行前：

```sql
SELECT table_name, index_name FROM information_schema.statistics
WHERE table_schema='n_industry' AND index_name IN ('uk_rsv_booking_entity_no_store_no_source_type_current_k','uk_rsv_booking_current','idx_rsv_booking_unit_resource_start')
GROUP BY table_name, index_name;
-- 期望只有旧唯一键 1 行才执行 02；只有两个新名字说明已执行（或按新结构建的库），跳过。
SELECT 'bty_appointment', COUNT(*) FROM n_industry.bty_appointment WHERE tenant_no IS NULL
UNION ALL SELECT 'rsv_schedule_rule', COUNT(*) FROM n_industry.rsv_schedule_rule WHERE tenant_no IS NULL;
-- 其余 5 张表同样查一遍；有 NULL 的行会被 02 第一段补成 MAIN，先导出这些表备份（确认有 INSERT 行）。
-- rsv_booking 换唯一键前，确认没有同一 (tenant_no, entity_no, store_no, source_type, current_key) 重复的当前行（旧键已保证，只是核一下）。
```

2026-12-10 本机演练：按 HEAD 的旧结构建库、放一行空租户的班表 → 执行 02 → 7 张表 `SHOW CREATE TABLE` 与新设计逐字相同，空租户行变 `MAIN`。

## 执行后核对

01：同一条 `information_schema` 查询应返回 4 行；两表行数与执行前一致。
02：索引查询只剩两个新名字；7 张表 `tenant_no IS NULL` 都为 0；行数与执行前一致。
