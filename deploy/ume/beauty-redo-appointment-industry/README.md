# 行业库 n_industry：美业售后记下补做排的预约（V12）

状态：未执行。创建：2026-12-23。
依据：[TDD-美业核心流程补齐-第二批](../../../docs/technical/TDD-美业核心流程补齐-第二批.md) 5.29。

只给 `bty_service_aftersale` 加一个可空列 `redo_appointment_no` 和它的唯一键，不动现有数据；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这一列，没有就起不来。

只要求 V5（建这张表，已执行）在前，不依赖 V8–V11，可以与它们同一次按顺序执行，也可以单独先做。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V12__redo_appointment.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V12__redo_appointment.sql) | `a0c9f6f5fe5392c3ac85ea0ee339e414c2a325842851b18ad2a6bcf15b4e76ee` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 列还没有，应为 0；顺手记下行数：

   ```sql
   SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_industry' AND table_name='bty_service_aftersale' AND column_name='redo_appointment_no';
   SELECT COUNT(*) FROM n_industry.bty_service_aftersale;
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
mysqlw n_industry < V12__redo_appointment.sql
```

## 执行后

1. 第一条查询应为 1；`SHOW CREATE TABLE n_industry.bty_service_aftersale` 里有唯一键 `uk_bty_service_aftersale_redo`，中文注释没有乱码。
2. 行数不变，`redo_appointment_no` 全为空。

执行之后 V12 就算已发布，不能再改；V8–V12 全部执行完，以后让程序接管迁移，基线记 12。

## 回退

新包还没上线，或已换回旧包，且没有排过补做时才能删：

```sql
SELECT COUNT(*) FROM n_industry.bty_service_aftersale WHERE redo_appointment_no IS NOT NULL;  -- 为 0 才往下
ALTER TABLE n_industry.bty_service_aftersale DROP KEY uk_bty_service_aftersale_redo, DROP COLUMN redo_appointment_no;
```

排过补做的不要退回旧包：旧包把那笔预约当成没付款的，开不了工。
