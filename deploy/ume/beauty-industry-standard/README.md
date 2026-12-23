# 行业库 n_industry：美业库表第一批

状态：**V3、V4 已在 .61 执行**（2026-12-22 10:25Z，用户批准「核对备份后执行」）；`03-fix-comments.sql` 也已执行（10:42Z，用户批准「执行注释修复」）。创建：2026-12-22。
依据：[TDD-美业库表第一批](../../../docs/technical/TDD-美业库表第一批.md)、[美业任务清单](../../../docs/technical/美业-任务清单.md) 3.20、3.19。

.61 上没有美业的迁移历史表，迁移文件由 root 手工执行（V2 就是这样做的）。这次执行仓库里的原文件，不另抄一份：

| 顺序 | 文件 | 做什么 | SHA-256 |
|---|---|---|---|
| 1 | [`V3__store_pricing.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V3__store_pricing.sql) | 送审表加 7 列、1 个索引 | `7e20743921cd6c6ad7d4d8bdcda513be06b4e3f1f37453dda9e452c1bf1b8b6b` |
| 2 | [`V4__field_standard.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V4__field_standard.sql) | 19 张表按字段标准对齐，送审表加 `trade_paid_amount` | `a7991d48adfb33ecccf3db80567272279e968a6d4f09888b24f0b3c5b117cc4b` |
| 3 | [`03-fix-comments.sql`](03-fix-comments.sql) | 还原 19 张表里存坏的中文注释，只改注释 | `e7e401d9899cb61f82934c4861036bb658a7b36481d0607a0dec631c7e6f1e9e` |
| 回退 | [`02-rollback-v4.sql`](02-rollback-v4.sql) | 改回 V3 之后的结构 | `99e0a6e5a5b9b13a9edbbbd8be6d3cb566996d298cf99aad85e0164fe1c38fd7` |

两份都只加列、只放宽，.81 不用换包、不用重启。要在换新包之前做：新包启动时会核对 V3 的列，缺了起不来。

## 执行前（只读）

1. 导出现场结构，存成 `before.sql`：`mysqldump --no-data --skip-triggers --skip-comments --default-character-set=utf8mb4 n_industry`。
2. 看 V3、V4 的列在不在：

   ```sql
   SELECT column_name FROM information_schema.columns
   WHERE table_schema='n_industry' AND table_name='bty_service_submission'
     AND column_name IN ('quote_no','quote_digest','quote_expires_at','pay_group_no','fulfilled_qty','fulfilled_version','fulfilled_at','trade_paid_amount');
   ```

   0 行才照下面执行。恰好是前 7 列，说明 V3 已执行，只做 V4。其他结果停下来人工看。
3. 看有没有放不进新类型的值，三个数都应为 0：

   ```sql
   SELECT (SELECT COUNT(*) FROM n_industry.bty_appointment WHERE CHAR_LENGTH(currency)>3) currency_too_long,
          (SELECT COUNT(*) FROM n_industry.rsv_resource WHERE tenant_no IS NULL)
        + (SELECT COUNT(*) FROM n_industry.rsv_personnel_skill WHERE tenant_no IS NULL)
        + (SELECT COUNT(*) FROM n_industry.rsv_booking_segment WHERE tenant_no IS NULL) tenant_null,
          (SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_started < NOW() - INTERVAL 5 SECOND) long_trx;
   ```

4. 备份 `n_industry` 全库（结构和数据），确认压缩包能读、里面有 `INSERT`。记下美业各表的行数。

## 执行

V3 文件里没有声明字符集，`mysqlw` 默认是 latin1，前面要补一句，不然注释会存坏：

```bash
{ echo 'SET NAMES utf8mb4;'; cat V3__store_pricing.sql; } | mysqlw n_industry
```

```bash
mysqlw n_industry < V4__field_standard.sql
```

V4 中途失败会停在出错的那张表，前面的表已经改好。不要整份重跑，用第 1 步的方法重新导出结构，再用下面的比对工具生成剩下的语句。

## 执行后

1. 重新导出结构，存成 `after.sql`，跑：

   ```bash
   python3 scripts/ddl-standard.py --alter after.sql --only bty_,rsv_
   ```

   应当没有 `ALTER`。如果剩下的只有注释，那是以前存坏的中文（V2 就没声明字符集），把输出存成文件再执行一次即可。剩下类型或长度的，停下来人工看。
2. 行数与执行前一致，触发器仍是 5 个，`bty_service_submission` 有 V3 的 7 列和 `trade_paid_amount`。
3. .81 健康检查 200，日志没有 `Unknown column`。

执行之后，V3、V4 就算已发布，不能再改。

## 回退

一般不用回退，旧包不受影响。确实要回退时执行 `02-rollback-v4.sql`。已经写入超过旧长度的编号或状态时，它会报错停下，不会截断。

V3 的列没有包在用时才能删；新包上线后不能删。

## 本机演练（2026-12-22，MySQL 9.7）

用迁移 V1、V2 建库，放 5 行数据，连接用 latin1（模仿 `mysqlw`），再执行 V3、V4：

- 比对标准剩 0 条，注释没有乱码，5 行数据逐列不变，触发器 5 个。
- 回退后与 V3 的结构一致，只有接待操作表一条约束里的字符集标记从 latin1 变成 utf8mb4，含义不变。
- 执行前又用 .61 导出的结构演练了一次，也成功。

## 执行记录（2026-12-22）

- **执行前**：现场 22 张美业表的列、索引、约束与迁移文件一致，只有注释不同（11 张表的注释是旧写法，另有中文存坏）。没有 V3、V4 的列，没有超长币种、空租户号和长事务。
- **备份**：`.61:~/backup/beauty-industry-standard-20261222T102507Z/n_industry.sql.gz`，53 张表、38 行，与现场行数一致，压缩包校验通过，没有做过恢复演练。SHA-256 `0f901d6b9dedae1fbf18f802089d1193bce85ed276105705b7e2015d2e455f45`。不要删。
- **执行**：V3 在 10:25:30Z 完成，V4 在 10:25:32Z 完成，两份文件上传后 SHA-256 一致，没有报错。经 root 在 MySQL 容器里执行。
- **执行后**：
  - 结构与演练结果一致，非美业的表没有变化。
  - 53 张表的行数和原有各列的校验值前后一致，触发器 5 个，送审表 8 列、1 个索引都在。
  - .81 没有换包、没有重启，健康检查 200，美业公开读正常；执行后约两分钟的日志里没有错误。登录后的流程没有验证。
- **注释修复**：V4 之后再比对只剩注释，19 张表 287 处，是以前存坏的中文。`03-fix-comments.sql` 先用现场结构演练，再于 10:42:58Z 执行完成。
  - 执行后比对标准剩 0 条，没有乱码；去掉注释后 53 张表的结构与执行前相同，数据校验值一致，.81 健康检查 200，日志没有错误。
  - 执行前的结构另存在同一备份目录的 `schema-before-comments.sql.gz`。
- **V3、V4 从此算已执行，不能再改。** 仍是手工执行，没有 `bty_flyway_history`。以后要让程序接管迁移，基线得记到 4，不能用默认的 1，否则会重跑 V2。
