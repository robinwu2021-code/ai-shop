# 发件箱旧格式行的核对与处置

**没有在正式库执行过，执行要用户批准。** 2026-12-24 在本机 MySQL 9.7.4 的临时库上（留痕表请求号取 32 位）整套试过现在这一版：没填条数、条数填错都会中止，一行不改；填对就归档；填 0 重做什么都不改；回退能还原；回退后能再归档，请求号不重。MySQL 8.0 本机没有，没试。首店换包时用 [`db.sh outbox`](../food-release/README.md) 执行，它调的就是这两份脚本。

统一模式（`SHOP_OUTBOX_PLATFORM_MODE=unified`）启动时，发件箱里只要有一行「没有来源标记、状态是待发或失败」，整个服务就起不来，报 `Outbox source requires reviewed legacy adoption: PLATFORM`。线上单取消、售后退款成功都会写进这种行（D33，原因与代码修复见 [TDD-Outbox统一投递与封装](../../../docs/technical/TDD-Outbox统一投递与封装.md) §8）。

正在跑的服务不受影响，**下一次启动才会挡**。所以 .81 换包或重启之前，先做这里的第 1 步。

## 发件箱在哪个库

`shop.datasource.common` 指的库；平台基础库与基础能力库合并之后是 `n_base`。01 号脚本第 0 步会列出所有有这张表的库。

## 顺序

1. **旧包还在跑时**先跑一次 `01-check-readonly.sql`，看有没有、是哪些类型。为 0 就可以直接换包；旧包停掉后再确认一次。
2. 不为 0：备份 `sys_outbox`、`sys_outbox_operation` 两张表，确认备份里有数据行。
3. 停旧包。旧包不停，还会继续写进新的旧格式行。
4. 再跑一次 01，以这次的条数为准。同一个库上再跑一遍自检，输出 `32` 才往下走；报错或不是 32 就停下，不要执行 02：

   ```sql
   SELECT LENGTH(LEFT(SHA2('a', 256), 32)) AS request_id_ok;
   ```

5. 只有 `ORDER_PRINT_CONTROL_CHANGED`：把条数填进 `02-archive-print-control.sql` 执行，最后一句没有输出才算完。
6. 有别的类型：**先停下来报告，不要归档**，见下表。
7. 起新包（要含 D33 的修复，否则下一笔售后又会写进去）。

单纯重启旧包也要走 1–5，而且之后每次重启都要重做，直到换上新包。

## 为什么打印控制事件可以归档

它只做一件事：单子取消或退款后，把还没打出来的拣货单、配送单取消掉。打印机领取任务和下发时都会再查一次订单状态（`PrinterLeaseServiceImpl`、`PrintDispatchServiceImpl` 调 `executionGuard`），已取消、已全额退款的单不会被打出来。所以不补投也不会多打。留下的差别是：这些任务在打印任务列表里可能仍显示为等待，不会自动变成已取消。

## 别的类型

| 事件类型 | 谁写的 | 归档会怎样 |
|---|---|---|
| `APPROVAL_SUBMIT_REQUESTED` | 提交审核（`OpsKitApprovalPort`） | 这张单永远送不到审核服务，**不能归档** |
| 支付权益类事件 | 支付服务推来的（`EntitlementEventReceiverServiceImpl`） | 权益状态不更新，**不能归档** |
| 其他 | 切到统一模式之前留下的 | 逐类型判断 |

这些要改写成现行格式再投递，脚本按实际查到的类型和条数另写。代码里现成的接管入口 `OutboxMigrationService.adopt` 用不上：来源里已经有现行格式的事件时它会拒绝。

## 回退

只改了状态，可以按留痕还原（还原后服务又会起不来，只在归错了行时用）：

```sql
UPDATE sys_outbox o
   SET o.status = (SELECT p.before_status FROM sys_outbox_operation p
                    WHERE p.event_no = o.event_no AND p.operation = 'ARCHIVE' AND p.actor = 'MIGRATION'
                    ORDER BY p.id DESC LIMIT 1)
 WHERE o.status = 'ARCHIVED' AND o.source_system IS NULL
   AND EXISTS (SELECT 1 FROM sys_outbox_operation p
                WHERE p.event_no = o.event_no AND p.operation = 'ARCHIVE' AND p.actor = 'MIGRATION');
```

归档过几次就有几份留痕，按最近一次还原。**留痕不要删**，还原之后可以直接再归档：重跑 01，把新的条数填进 02。

## 请求号的长度（D44）

| 哪里 | `sys_outbox_operation.request_id` |
|---|---|
| 迁移 `V471__outbox_delivery.sql`（以它为准） | 64 位 |
| 设计 DDL `docs/technical/design/schema/ddl/02-n_common.sql` 与 `ddl-target/` | 32 位，与迁移不一致，没有改 |
| 02 号脚本写进去的 | 原来 64 位，只按事件号算；现在 32 位，带归档时刻：`LEFT(SHA2(…, 256), 32)` |

用设计 DDL 建、又没跑过 `../industry-release/04-common-outbox.sql` 的库就是 32 位。01 号脚本第 0b 步会查出实际长度。

不用 `MD5()`（D53）：MySQL 9.7 上调它报 `FUNCTION … does not exist`，归档会在写留痕那一步中止。`SHA2()` 在 8.0 与 9.7 都是内置函数。

## 执行记录

（未执行）
