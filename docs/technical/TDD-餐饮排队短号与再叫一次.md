# TDD-餐饮排队短号与再叫一次

状态：已实现（代码与自动化测试；没部署，`11` 没在任何共享库执行，Pocket 还没接）
关联：[餐饮-接口网址对照](餐饮-接口网址对照.md) · [餐饮表脚本](../../deploy/ume/food-tables/README.md)
创建：2026-12-23

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 取号后有一个好念的短号，同店同营业日内不重复 | `fnb_queue_ticket.display_no`，唯一键兜底 |
| AC2 | 多人同时取号不撞号，也不报错 | 在门店锁里取下一个流水 |
| AC3 | 换营业日从头开始；各店各算各的 | 流水按门店加营业日 |
| AC4 | 同一个取号请求重发，拿回同一个号，不多占流水 | 沿用取号的防重键 |
| AC5 | 已叫过的号可以再叫，次数与最近时间有记录，每次是谁叫的可查 | `call_count`、`last_called_at`；明细在 `fnb_operation_receipt` |
| AC6 | 再叫不改排队次序，不改状态；过号、入座、取消的号不能再叫 | 只接受「已叫号」 |
| AC7 | 再叫的请求重发只算一次；版本不对被拒 | 与叫号同一套防重与版本检查 |
| AC8 | 再叫不通知顾客 | 不写 `fnb_queue_notice` |

**不做**：通知顾客（渠道未定）；店家自己改前缀；过号后恢复排队。

## §1 现状与影响面

- 行业库的 `fnb_queue_ticket` 早有 `display_no`（「叫号显示号，如 A023」），代码从没读写过，值都是空的。短号用这一列，**不另加列**。
  单库开发环境由旧迁移 `V10` 建表，没有这一列，由 `V44` 补上。
- `called_at` 只记第一次叫号；没有次数。叫号、过号、取消每次都写 `fnb_operation_receipt`（谁、什么时候、哪个动作）。
- 取号、叫下一个已经锁同一行门店规则（`anchor`），同店串行。取流水放在这把锁里就不会撞。
- 叫号的调用方只有 Pocket；返回里只加字段，不改已有字段。
- 与外带取餐号无关，那是另一套号。

## §2 方案

### 短号

一个字母加至少两位流水，例如 `A01`、`B12`、`A100`。字母按人数：

| 字母 | 人数 |
|---|---|
| A | 1–2 |
| B | 3–4 |
| C | 5–8 |
| D | 9 以上 |

- 流水按门店、营业日、字母各自从 1 开始。取消、过号的号不回收。
- 字母只为了好认，叫下一个仍按取号先后，不按字母分队。
- 上线前取的号没有短号，返回里为空，端上照旧显示人数。

### 再叫一次

`POST /biz/x/food/queue-ticket/call/retry`，权限码 `BizPerms.VERIFY`（与叫号相同），要带 `Idempotency-Key`。
操作记录的动作是 `QUEUE_CALL_AGAIN`。不叫 `recall`：Pocket 里那个词是「撤回整批」。

| 字段 | 说明 |
|---|---|
| `ticketNo` | 必填 |
| `version` | 必填，当前版本 |
| `reason` | 可不填，最长 255 |

成功后状态仍是「已叫号」，次数加 1，最近叫号时间更新，版本加 1，叫号屏收到刷新。`called_at` 仍是第一次叫号的时间。
不是「已叫号」、或版本不对，回 `CONFLICT`；号不存在或是别家门店的，回 `NOT_FOUND`。

### 返回新增的字段

取号、列表、详情、叫号的返回都加三个：`displayNo`、`callCount`（没叫过是 0）、`lastCalledAt`。

### 表结构

| 列 / 键 | 说明 |
|---|---|
| `call_count` INT NOT NULL DEFAULT 0 | 叫过几次，含第一次 |
| `last_called_at` DATETIME(3) NULL | 最近一次叫号时间 |
| 唯一键 `uk_queue_ticket_display`（`entity_no`,`store_no`,`business_date`,`display_no`） | 防撞号；空值不受限 |

已叫过的旧数据补成次数 1、最近时间等于 `called_at`。
迁移 `V44`；行业库用 `deploy/ume/food-tables/11-n_industry-queue-short-no.sql`，**换包之前执行**，旧代码照样能写。
回退删这两列与唯一键，`display_no` 本来就有，不动；次数可以从 `fnb_operation_receipt` 数回来。

### 模块设计（计划改动）

| 文件 | 改什么 |
|---|---|
| `food-core` `policy/QueueNumberPolicy` | 新增：人数对应字母、下一个号 |
| `food-core` `QueueServiceImpl`、`FnbQueueTicket` | 取号写短号；叫号记次数；再叫 |
| `food-api` `QueueContracts` | 返回加三个字段；再叫的请求 |
| `food-web` `BizQueueController` | 新接口 |
| `food-core` `FoodSchemaValidator`、`V44` | 启动时核对新列与唯一键 |

## §5 对账二 · 验收 → 测试

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `QueueNumberPolicyTest`；`CatalogOperationsAcceptanceTest#shortNumbersRunPerPrefixReplayTheSameAndRestartOnAnotherDay` | 通过 |
| AC2 | `FoodQueueNumberNativeIT#parallelTicketsGetConsecutiveNumbersAndRestartOnAnotherDay`：真实接口与 MySQL，10 个线程同时取 40 个号，都成功、连号、不重复 | 通过 |
| AC3 | 上面两条都把票改到前一个营业日再取号，从 `A01` 开始。各店分开没有单独的用例，由查询条件与唯一键保证 | 通过 |
| AC4 | `CatalogOperationsAcceptanceTest#shortNumbers…` | 通过 |
| AC5、AC6、AC8 | `CatalogOperationsAcceptanceTest#callingAgainCountsAndKeepsStatusOrderAndNoticesUnchanged` | 通过 |
| AC7 与拒绝 | `FoodQueueNumberNativeIT#callingAgainThroughTheRealEndpoint`：重发、旧版本、缺编号、别家门店、过号 | 通过 |
| 改表脚本 | `FoodQueueNumberNativeIT#deployScriptRollsBackAndRunsAgain`：执行 `11` 的回退与正向脚本 | 通过 |
| 迁移与启动校验 | `FoodQueueNumberNativeIT` 的启动用例，`V44` 执行后校验通过 | 通过 |

2026-12-23 在本机跑，MySQL 9.7 一次性库。

没跑的：`FoodPrimaryDatabaseTest`、`FoodServerPrimaryDatabaseTest`、`DiningQueuePrimaryDatabaseTest` 等只在 MySQL 上跑的用例已跟着改（版本号、建表脚本），能编译，但没执行。它们自己建的库不叫 `food_host_smoke_…`，不在这次允许的库名里。

## §6 对账三 · 设计 → 实现

实际改动与 §2 一致。另外：

- `BizQueueController` 用现有的 `QueueService.change`，动作 `CALL_AGAIN`；独立部署的内部接口不用改。
- 测试用的行业库脚本加 `db/n_industry/V8__queue_short_no.sql`，与 `11` 同一段。
- 重出了 `60-API到数据库` 与 `API清单`。

**上线顺序**：先执行 `11`，再换包。没执行就换包，启动校验会拦住，餐饮起不来。
