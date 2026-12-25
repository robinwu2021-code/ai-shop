# 行业库 n_industry：待确认的加项（V15）

状态：未执行。创建：2026-12-25。
依据：[TDD-美业顾客自助付款与加项确认](../../../docs/technical/TDD-美业顾客自助付款与加项确认.md) §2.6。

只新增一张空表 `bty_item_proposal`，不动现有的表；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这张表，没有就起不来。同一个新包还要 [V13](../beauty-customer-allergy-industry/README.md)、[V14](../beauty-work-order-pass-industry/README.md)，三份先后都行。

可以重跑。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V15__item_proposal.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V15__item_proposal.sql) | `974757539266a257d7985f9bbf127dd8d8be16330eace014fcc22b813f578d9a` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 表还没有，应为 0：

   ```sql
   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_item_proposal';
   ```
2. 核对上传后文件的 SHA-256。

## 执行

```bash
mysqlw n_industry < V15__item_proposal.sql
```

## 执行后

上面的查询应为 1；`SHOW CREATE TABLE n_industry.bty_item_proposal` 里有唯一键 `uk_bty_item_proposal_open` 和三个 `ck_bty_item_proposal_*`，中文注释没有乱码；行数为 0。

执行之后 V15 就算已发布，不能再改。

## 换包时

门店开关 `ITEM_CONFIRM` 默认关，加项与现在一样。门店的 Pocket 升级之后才能开，否则旧版加不了项。要退回旧包，先把这个开关关掉。

## 回退

换回旧包时表留着即可。里面有谁同意、什么时候、看到的价格，是加项的凭据，不要随手删；确定没人用过（行数为 0）才可以删：

```sql
DROP TABLE n_industry.bty_item_proposal;
```
