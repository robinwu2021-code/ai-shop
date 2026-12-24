# 发件箱旧格式行的核对与处置

**没有在正式库执行过，执行要用户批准。** 2026-12-24 在本机 MySQL 9.7、正式库结构上试过：没填条数、条数填错都会中止，一行不改；填对就归档；回退能还原。首店换包时用 [`db.sh outbox`](../food-release/README.md) 执行，它调的就是这两份脚本。

统一模式（`SHOP_OUTBOX_PLATFORM_MODE=unified`）启动时，发件箱里只要有一行「没有来源标记、状态是待发或失败」，整个服务就起不来，报 `Outbox source requires reviewed legacy adoption: PLATFORM`。线上单取消、售后退款成功都会写进这种行（D33，原因与代码修复见 [TDD-Outbox统一投递与封装](../../../docs/technical/TDD-Outbox统一投递与封装.md) §8）。

正在跑的服务不受影响，**下一次启动才会挡**。所以 .81 换包或重启之前，先做这里的第 1 步。

## 发件箱在哪个库

`shop.datasource.common` 指的库；平台基础库与基础能力库合并之后是 `n_base`。01 号脚本第 0 步会列出所有有这张表的库。

## 顺序

1. **旧包还在跑时**先跑一次 `01-check-readonly.sql`，看有没有、是哪些类型。为 0 就可以直接换包；旧包停掉后再确认一次。
2. 不为 0：备份 `sys_outbox`、`sys_outbox_operation` 两张表，确认备份里有数据行。
3. 停旧包。旧包不停，还会继续写进新的旧格式行。
4. 再跑一次 01，以这次的条数为准。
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
  JOIN sys_outbox_operation p ON p.event_no = o.event_no AND p.operation = 'ARCHIVE' AND p.actor = 'MIGRATION'
   SET o.status = p.before_status
 WHERE o.status = 'ARCHIVED' AND o.source_system IS NULL;
```

还原之后想再归档，要先删掉这几条留痕，否则 `02` 会因留痕重复而中止（一行不改）。

## 执行记录

（未执行）
