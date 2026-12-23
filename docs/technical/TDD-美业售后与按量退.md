# TDD-美业售后与按量退

状态：已实现，未部署（2026-12-23）
关联：[美业-任务清单](美业-任务清单.md) 2.20；[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q20；[美业-场景清单](美业-场景清单.md) S28；[TDD-美业换人接手与提前结束](TDD-美业换人接手与提前结束.md)；[TDD-美业只退一项作废对应任务](TDD-美业只退一项作废对应任务.md)
创建：2026-12-23 · 最后更新：2026-12-23

客人做到一半走了，或者做完不满意，现在店里只能到零售退款页填一个金额，系统不知道退的是哪一项、为什么退、谁同意的。本文补上：对做过的一项服务提售后，带原因和照片，由能处理售后的人批，批准后自动退款或记「待补做」，并能看到进度。

![售后从申请到退款或补做的进度](./diagrams/beauty-service-aftersale.svg)

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 做完或提前结束的一项能提售后，写原因、附照片 | `POST service-aftersale/create`；照片走现有上传接口 |
| AC2 | 做过一部分的，默认按没做的比例带出金额；做完的默认 0；都能改 | `GET service-aftersale/quote/get` |
| AC3 | 退的钱不超过这一项实付还没退的部分，两人同时提也不会超 | 提交、批准、重试时锁住工单重算上限 |
| AC4 | 有「处理售后」权限的人提交即生效；别人提的等他们批，批的人能改金额 | `biz:aftersale`；`LightApprovalPort` |
| AC5 | 批准即退款，不再另要退款权限；没批的说明原因 | `IndustryOrderRefundPort.refund`；`POST service-aftersale/approve`、`reject` |
| AC6 | 按量退不会让没开工的同款项目被作废，钱也不会退两次 | 做过的按金额退，不动零售的份数；每次退款一个固定请求键 |
| AC7 | 退款中、没退成、已退都看得到；没退成能重试；中途断掉能接着做 | `status`；`POST service-aftersale/retry`；恢复任务 |
| AC8 | 补做只记「待补做」「已补做」，不占时段 | `POST service-aftersale/complete` |
| AC9 | 技师只能给自己做的项目提，只看得到自己提的；看不到别家店的 | `AppointmentAccess`、`ServiceExecutionAccess` |
| AC10 | 做过一部分的单，零售那边也能走到完成 | 任务了结后按整份向零售记履约 |
| AC11 | 同一个请求重发只生效一次；同一项同时只有一张没了结的 | 请求键唯一索引、工单锁 |

**没落点的**：退款后业绩怎么扣归 2.28。顾客自己在 H5 提售后不在本任务。

## §1 现状与影响面

以下都从代码核实。

- 每个任务的 `qty` 恒为 1，提前结束后 `done_qty` 是 0 到 1 的小数，`voided_qty` 是剩下的。零售的 `refunded_qty` 是整数，**按份退表达不了「退 0.4 份」**。
- 零售按份退会把门店订单行的已退份数加一，美业据此把同款里没开工的那份作废（`voidRefundedLines`）。给做过的那份按份退，**会误伤没开工的那份**。按金额退不动份数，没有这个问题。
- 行业退款端口已有按份、按金额两种退法，同一请求键重放回同一次退款。渠道权限在端口里已放行，由行业侧判谁能退（餐饮同样做法）。
- 端口的 `items` 不给金额，算不出一项实付多少。
- 按试算建的单，完工时向零售报 `done_qty`。做了 0.5 份就报 0.5，**零售的订单永远到不了完成**。
- 台币只能退整元；储值付款只能整笔退（`SV_PARTIAL_REFUND`）。
- 轻量审批（`sys_approval`，平台基础库）提交时可以直接批准；申请人不能批自己的。`Approval` 不带审批意见。
- 照片：`/biz/upload/image` 已有私有用途 `AFTERSALE`，返回 `assetKey`，键以「主体/门店/aftersale/」开头；看图要现签地址。

## §2 方案

### 用户决定（2026-12-23）

| # | 问题 | 决定 |
|---|---|---|
| Q1 | 做过一部分默认退多少 | 按没做的比例带出，申请人和审批人都能改，上限是这一项实付还没退的部分；做完但不满意的默认 0，由人填 |
| Q2 | 谁能批 | 有「处理售后」（`biz:aftersale`）的人，店长、客服默认有；走店内轻量审批。自己有权限的提交即生效。批准即同意退款 |
| Q3 | 申请存哪 | 行业库新建一张表 |
| Q4 | 补做怎么安排 | 只记录，由店员点「已补做」；不占时段，没有用时记录 |

### 为什么新建表

目标库 `n_industry`，表 `bty_service_aftersale`，只由美业插件读写。现有的都装不下：

- 零售售后单 `ord_after_sale`：按订单行整份算，只支持顾客本人提；写进去会占住订单（有进行中的售后时不能记履约）、进零售售后列表。
- `bty_service_task` 一行一项服务，而一项可以先后有几张售后，每张有自己的原因、照片和退款进度。
- `sys_approval` 只记谁批的，不放业务内容。审批状态、批准人反过来也不写进新表，读 `LightApprovalPort.latest`。

迁移 `V5__service_aftersale.sql`，只加一张表，不动现有数据；旧包不认识这张表，照跑。验证：`BeautySchemaMigrationIT` 比对迁移与设计稿的列、索引、约束一致。

| 列 | 说明 |
|---|---|
| `aftersale_no` | 售后号，唯一 |
| `store_no`、`work_order_no`、`task_no` | 哪家店、哪张工单、哪一项 |
| `store_order_no` | 退款的门店订单；补做、没付过款的为空 |
| `handling` | `REFUND` 退款、`REDO` 补做 |
| `reason`、`images` | 原因；照片的 `assetKey` 数组 |
| `status` | 见图。`CLOSED` 只表示不再处理，原因看审批单 |
| `currency`、`applied_amount`、`refund_amount`、`refunded_amount` | 申请的、同意退的、实际已退的 |
| `refund_basis`、`refund_attempt`、`refund_no`、`failure_code`、`checked_at` | 按份还是按金额、第几次、零售退款号、没退成的原因、最近一次查看的时刻 |
| `redone_at`、`redone_by` | 补做完成 |
| `request_key_hash`、`payload_hash` | 重发认得出，`(主体, 门店, 键)` 唯一 |

### 契约变更

接口都在 `/biz/x/beauty/service-aftersale` 下，已用 `check-url-naming.py --explain` 核过。

| 接口 | 参数 | 谁能用 |
|---|---|---|
| `GET /quote/get` | `?workOrderNo=&taskNo=` | 能申请的人 |
| `POST /create` | `{workOrderNo, taskNo, handling, amountMinor, reason, images}` + `Idempotency-Key` | 能管预约的、能处理售后的、做这一项的技师 |
| `GET /list` | `?open=&workOrderNo=` | 能看预约或能处理售后的看全店，技师看自己提的 |
| `GET /get` | `?aftersaleNo=` | 同上 |
| `POST /approve` | `{aftersaleNo, expectedRevision, amountMinor}` | `biz:aftersale` |
| `POST /reject` | `{aftersaleNo, expectedRevision, comment}` | `biz:aftersale` |
| `POST /retry` | `{aftersaleNo, expectedRevision}` | `biz:aftersale` |
| `POST /complete` | `{aftersaleNo, expectedRevision}` | 能管预约的、能处理售后的 |

- 错误用现有的 10409，明细：`TASK_UNFINISHED`（还没做完或结束）、`AFTERSALE_OPEN`（这一项已有没了结的）、`REFUND_EXCEEDS`（超过还能退的）、`OWN_APPLICATION`（自己提的不能自己批）。无明细的是版本已变。
- 不加权限码、配置。
- 照片列登记进平台的图片引用（`industry:bty_service_aftersale.images#aftersale_no`），否则图片回收会把照片当没人用的删掉。

宿主改两处，都是通用字段，不带行业字样：

- `IndustryOrderRefundPort.Item` 加 `paidMinor`（这一行实付）、`refundedMinor`（这一行按份已退）。`Command` 的 `lines` 与 `amountMinor` 可以一起给：金额与按份算出的不一致就拒绝，一分不退。实现本来就这样，只改说明。
- `LightApprovalPort.Approval` 加 `comment`，读已有的 `decision_comment` 列。没批的要让申请人看到原因。

### 规则：能不能提、退多少

1. 只有开过工、已经了结的项目能提：`DONE`，或开了工一点没做的 `VOIDED`。还在做的先完工或提前结束；没开工的走撤项或「只退一项」。
2. 一项的实付 = 所在订单行实付 ÷ 份数，向下取到能退的最小单位（台币一元）。
3. 还能退的 = 下面三个里最小的：这一项实付减去它自己的售后已占的钱；这一行实付减去零售按份已退的；整张单已收减已退。没了结的售后也占着额度。
4. 默认金额 = 实付 × `voided_qty` ÷ `qty`，同样向下取整，不超过还能退的。一点没做的默认全额，做完的默认 0。
5. 退款金额要大于 0；台币不是整元的拒绝。补做不带金额。

### 规则：审批

6. 提交先写售后单，再送审。申请人自己有 `biz:aftersale` 的，送审时直接批准，接着退款或转「待补做」。
7. 批准：先批审批单，再把同意的金额写进售后单并转「退款中」，再调零售。中间断掉的，售后单还是「已申请」、审批单已批准，任何能批的人再点一次批准就接着往下走，不会重复批、重复退。
8. 不批：审批单记驳回和原因，售后单转 `CLOSED`。同一项可以再提。

### 规则：退款

9. 做过的（`done_qty` 大于 0）按金额退。开了工一点没做的先按份退一份，零售因此知道这份不会再做；金额与按份算的不一致（审批人改过、有服务费）时改按金额退。
10. 每次退款的请求键是「售后号-第几次」。重发、恢复都用同一个键，零售只退一次。
11. 零售回 `PROCESSING`（要到刷卡机操作、通道没回结果）时停在「退款中」。看详情时，已有退款号的顺便查一次；恢复任务每分钟查一次，先记下查看时刻再去问，一张卡住不挡后面的。
12. 没退成转 `REFUND_FAILED`，记原因。重试先查上一次是不是后来退成了；没有才用新的键退剩下的。没退成的不挡新的申请，重试时会重新核额度。零售按份退是先记份数再退钱，退失败份数也不退回，所以有过退款号的重试一律改按金额。
13. 恢复并进现有任务 `beauty-store-sale-recovery`，不新增任务。

### 规则：向零售记履约

14. 任务 `DONE` 就按整份报，不再报小数：履约已经了结，差的部分用退款解决。一点没做的不报，靠规则 9 的按份退了结。
15. 按试算建的单，一点没做、又只退一部分钱的，零售停在履约中。试算还没有门店启用，记在 §9。

### 影响端

- Pocket：服务单里已了结的项目多「申請售後」，首页「待處理」旁多「售後」入口，新页 B30 售後列表、B31 申請售後、B32 售後詳情；提前結束（B28）之后接着问要不要退款或补做。
- H5、ops-web 不改。

### 计划

| 批 | 内容 |
|---|---|
| 1 | 宿主：退款端口加金额、审批单加意见 |
| 2 | 插件：按整份记履约；V5、实体、申请与上限 |
| 3 | 插件：审批、退款、重试、恢复、补做；接口 |
| 4 | Pocket：申请、列表、详情、审批 |
| 5 | 文档、生成器、检查 |

## §5 对账三 · 实现 → 需求（测试）

没写类名的都在 `ServiceAftersaleIT`（19 条，连本机 MySQL，零售端口用替身）。Pocket 的写明 Pocket。

| AC | 测试 |
|---|---|
| AC1 | `unfinishedServiceIsRefused`、`amountAndImagesAreChecked`；Pocket `redoAfterStopping`、`readsQuoteListAndDetail` |
| AC2 | `defaultAmountFollowsTheUndonePart`、`finishedServiceSuggestsNothing` |
| AC3 | `refundsOfOneServiceNeverExceedWhatWasPaid`。只核了先后两次提，没有做两个线程同时提的测试 |
| AC4 | `handlerApprovesWithAnotherAmountAndMoneyGoesBack`、`handlerRefundsAtOnceAndReplayIsHarmless`、`applicantCannotApproveOwnApplication`；Pocket `refundNeedsApprovalThenHandlerChangesTheAmount` |
| AC5 | `rejectedApplicationIsClosedWithTheReason`；宿主 `LightApprovalFlowTest` |
| AC6 | `untouchedServiceIsRefundedByLineUnlessAmountDiffers`、`partOfAnUntouchedServiceFallsBackToAmount`；宿主 `IndustryServiceOrderMysqlTest` |
| AC7 | `failedRefundIsRetriedWithTheRest`、`lateSuccessIsNotRefundedAgain`、`definiteRefusalIsShownAsFailed`、`lostRefundResponseIsRecoveredWithTheSameKey`、`processingRefundSettlesWhenViewed` |
| AC8 | `redoIsOnlyRecorded`；Pocket `redoAfterStopping` |
| AC9 | `technicianSeesOnlyOwnApplications` |
| AC10 | `partlyDoneServiceIsReportedAsWhole` |
| AC11 | `handlerRefundsAtOnceAndReplayIsHarmless`；Pocket `resendingKeepsTheKey`、`confirmsBeforeRefundingAndReloadsWhenStale` |
| 路径与内容 | `BeautyNoIdPathTest`；Pocket `writesWhatTheContractSays` |
| 照片不被回收 | `BeautyMediaRefAutoConfigurationTest` |

结果（2026-12-23，本机）：

- 宿主：`LightApprovalFlowTest` 2 条、`IndustryServiceOrderMysqlTest` 19 条、`PricingManualAuthorityTest` 11 条全过。
- 美业：售后、按试算结账、迁移对齐、无编号路径、图片登记、架构、装配共 96 条全过。
- Pocket：`feature:beauty` 182 条、`core:common` 77 条全过；`app` 只跑了接口清单与技师任务相关的 2 条，也过。接口清单校验通过，新页面看过截图。
- **没有跑完**：美业整套跑到一半中断，中断前的 17 个类里只有 `ServiceTaskStartGateIT` 有 3 条失败，是以前登记过的旧问题。按开发期只跑基本测试的约定没有再补，留给统一的完整测试。餐饮的退款测试也没重跑。
- **没有验证**：没连真后端与 .81，没在真机或模拟器上走过，没有真的退过一笔钱。

本来就失败的宿主测试，没有修：`CommonTableAccessTest` 1 条（别的文件越界访问）、`FoodPaidOrderRefundTest` 9 条里 6 条（测试用的 H2 不认 `UPDATE … JOIN`）、`IndustryServiceOrderMysqlTest` 在没给 `StoredValueReturnPort` 替身时起不来（本次在这个测试类里补了替身）。

## §6 对账二 · 设计 → 实现

ai-shop `17f435ec4b`（宿主端口）、`50f1c0fefc`（插件）；Pocket `0980053661`。与设计不同或设计没写到的：

| 处 | 设计 | 实现 |
|---|---|---|
| Pocket 页面 | B30 列表、B31 申请与详情 | 申请 B31、详情 B32 分开；提前结束后直接问要不要申请 |
| 图片回收 | 没提 | 照片列登记进平台的图片引用，否则会被回收 |
| 退款失败后重试 | 换新的键再退 | 有过退款号的，重试一律按金额退，因为零售的份数已经记上 |
| 审批信息 | 列表、详情都给 | 只有详情给，列表不逐条去查审批单 |

## §9 遗留

- 按试算建的单，一点没做又只退一部分钱的，零售停在履约中。
- 储值付的单不能只退一部分，会停在「沒退成」，只能整笔退，或标成不再处理（[TDD](TDD-美业业绩归属与售后不再处理.md)）。
- 美业单独部署时没有轻量审批，提售后回 `BEAUTY_DEPENDENCY_UNAVAILABLE`。现在是嵌入部署，不受影响。
- 在零售通用退款页对美业单按份退，仍会作废同款里没开工的那份。做过的要从服务单申请。
- 列表不显示谁提的。技师在 Pocket 没有售后列表入口，只能在提前结束后申请。
- 照片只能从相簿选，不能直接拍；看照片要素材存储给出完整网址（腾讯云存储可以，本机磁盘的相对地址显示不出）。

## §10 上线

1. 先在 .61 执行 [V5](../../deploy/ume/beauty-aftersale-industry/README.md)，新包启动时会核对这张表。审批用的 `sys_approval` 已经有了。
2. 再换后端包。不加配置、不加定时任务。
3. 最后发 Pocket。先发 Pocket 的话，售后页会报错，其他页不受影响。

回退：换回旧包即可，旧包不认识新表。没处理完的售后停在原处，换回新包后接着走。

## §11 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-23 | 建档，四个问题由用户定 | 任务 2.20 |
| 2026-12-23 | 实现，差别见 §6 | 未部署 |
