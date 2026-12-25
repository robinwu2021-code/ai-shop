# 行业库 n_industry：服务单码（V14）

状态：未执行。创建：2026-12-25。
依据：[TDD-美业顾客自助付款与加项确认](../../../docs/technical/TDD-美业顾客自助付款与加项确认.md) §2.5。

只新增一张空表 `bty_work_order_pass`，不动现有的表；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这张表，没有就起不来。同一个新包还要 [V13](../beauty-customer-allergy-industry/README.md)，两份先后都行。

可以重跑。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V14__work_order_pass.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V14__work_order_pass.sql) | `90cb8f30ffbf919296a5550f420de0d49dda8a0f6fa86f0cab67b1bcea970f2f` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 表还没有，应为 0：

   ```sql
   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_work_order_pass';
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
mysqlw n_industry < V14__work_order_pass.sql
```

## 执行后

上面的查询应为 1；`SHOW CREATE TABLE n_industry.bty_work_order_pass` 里有唯一键 `uk_bty_work_order_pass_code`，中文注释没有乱码；行数为 0。

执行之后 V14 就算已发布，不能再改。

## 换包时

门店开关 `CUSTOMER_PAY` 默认关，也管预约线上付：在用线上付的门店，换包后要马上打开，否则预约线上付会停。要退回旧包，先把这个开关关掉。

## 回退

换回旧包时表留着即可。里面只有码的摘要和谁扫过，24 小时后就没有用处，确定不再用可以删：

```sql
DROP TABLE n_industry.bty_work_order_pass;
```
