# 美业服务执行：.61 `n_industry` 变更

依据 [TDD-美业服务执行开工完工](../../../docs/technical/TDD-美业服务执行开工完工.md) §2.4；清单 P1-4 的其余行业库 DDL（`tenant_no` NOT NULL、`rsv_booking_unit` 索引等）定稿后也放这里，编号接着排。

**状态：未执行，待用户批准。**

| 文件 | 改什么 | 前提 |
|---|---|---|
| `01-action-columns.sql` | `bty_service_task`、`bty_work_order` 各加可空两列 `action_key_hash`、`action_hash`；两表 `status` 注释改成真实取值 | 两列都不存在 |

**顺序**：先执行本目录脚本，再换带开工完工的新包。新包的实体带这两列，MyBatis-Plus 生成的查询会把列名写出来；库里没有时连现有的工单读取都报 `Unknown column`。

## 执行前核对（只读）

```sql
SELECT table_name, column_name FROM information_schema.columns
WHERE table_schema='n_industry' AND table_name IN ('bty_service_task','bty_work_order')
  AND column_name IN ('action_key_hash','action_hash');
-- 期望 0 行才执行 01；4 行说明已执行过，跳过；1–3 行是半截，停下来人工看。
SELECT COUNT(*) FROM n_industry.bty_service_task; SELECT COUNT(*) FROM n_industry.bty_work_order;
```

备份：执行前导出两张表（`mysqldump n_industry bty_service_task bty_work_order`），确认备份里有 `INSERT` 行（表非空时）。

## 执行后核对

同一条 `information_schema` 查询应返回 4 行；两表行数与执行前一致。
