# 行业库 n_industry：顾客的过敏提醒（V13）

状态：未执行。创建：2026-12-24。
依据：[TDD-美业过敏提醒](../../../docs/technical/TDD-美业过敏提醒.md)。

只新增一张空表 `bty_customer_allergy`，不动现有的表；旧包不认识它，照常运行。**要在换新包之前执行**：新包启动时核对这张表，没有就起不来。

不依赖 V9、V10，先于或后于它们都行。可以重跑。.61 没有美业的迁移历史表，由 root 手工执行仓库里的原文件，不另抄：

| 文件 | SHA-256 |
|---|---|
| [`V13__customer_allergy.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V13__customer_allergy.sql) | `36d0db99dc118ef7a6e586815d79bae0b0edb48c2d173e0a6d2fb64eb36a38fd` |

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。

## 执行前（只读）

1. 表还没有，应为 0：

   ```sql
   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_customer_allergy';
   ```
2. .81 的配置里有 `shop.member.guest.credential-key`（散客登记已经在用）。没有的话其他功能不受影响，过敏提醒读写会失败。只确认有没有，不要打印出来。
3. 核对上传后文件的 SHA-256。

## 执行

```bash
mysqlw n_industry < V13__customer_allergy.sql
```

## 执行后

上面的查询应为 1；`SHOW CREATE TABLE n_industry.bty_customer_allergy` 里有唯一键 `uk_bty_customer_allergy_identity`，中文注释没有乱码；行数为 0。

执行之后 V13 就算已发布，不能再改。

## 顺序

执行 V13 → 换后端 → 发 Pocket。Pocket 先发的话，旧后端会让签到页和服务单显示「過敏提醒讀取失敗」。

## 回退

换回旧包时表留着即可。这张表里是顾客的健康资料，确定不再用才删：

```sql
SELECT COUNT(*) FROM n_industry.bty_customer_allergy;  -- 有纪录的先问用户
DROP TABLE n_industry.bty_customer_allergy;
```

从旧备份恢复过这张表的，要把备份之后顾客要求删掉的再删一次。
