# TDD pocket 接口规范整理（P2）

状态：**已实现**（2026-12-02）
来源：[pocket接口链路与review](pocket接口链路与review.md) §三「留待」的 §8.1 手写校验、§8.3 重复查询、其他三行
依据：[Java 规范 §8.1–§8.3、§八](../../.claude/skills/ai-shop-dev-standards/references/java.md)
关联：[TDD-pocket接口权限与作用域收口](TDD-pocket接口权限与作用域收口.md)（P1）

---

## 0. 需求 → 设计

规范整理，不改业务结果。三类：

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 请求体与参数的形状校验（非空、长度、取值范围）写在 DTO 注解上，由框架统一回 10400；服务里同一条检查删掉 | 各请求 record 加 `@NotNull` / `@NotBlank` / `@Size` / `@PositiveOrZero`，控制器加 `@Valid` / `@Validated` |
| AC2 | 同一请求里同一事实只查一次：已经拿到的结果往下传，不再按编号重读 | 发票、活动、券、收款、订单、线下收款 |
| AC3 | 异常不伪装成空结果；同一段「提交后同步上传、失败只记日志」只写一份，日志只记事件名、单号和异常类名 | 商品草稿解析、发票同步上传 |
| AC4 | 未授权的买家先拿到 403，不是请求体解析错误 | 商城买家两个控制器先判买家、再解析 |

契约：合法请求的行为与返回不变。非法输入一律回 `BAD_REQUEST`（10400）；原来手写校验抛的如果是别的码，逐条记在 §6。
AC4 让未授权调用方从 10400 变成 403，属于收紧，不影响合法调用。

## 1. 分组与范围

| 组 | 模块 | review 条目 |
|---|---|---|
| 打印与发票 | `shop-print`、`shop-invoice`、`portal/biz` 打印控制器 | A 组 F1、F3、F4、F6、F7、F10、F11（只改字段名，不挪包） |
| 营销、会员标签、商品 | `shop-core` promotion / member / product | B 组 F16、F17、F19、F20、F21、F22、F24 |
| 美业 | `beauty-*` | C 组 F5、F6、F7、F13（只删重复检查） |
| 商家、订单、收款、商城 | `shop-merchant`、`BizStaffController`、`BizMerchantController`、订单、线下收款、商城买家 | C 组 F4、F9、F10、F11、F14、F16、F19、F21、F24 |

不在本期（都要改端点契约，随规则 6 第二期路径迁移一起做）：

- A 组 F5：重试生成时 `reason` 没用上。
- A 组 F9：发票渠道 `revise` 加防重键。
- C 组 F13：去掉 `ServiceDetailQuery.storeNo`。
- C 组 F17：`refreshPayment` 只从上下文取门店。

另外两条：

- C 组 F20：订单取消沿用 `biz:order:create`，保持不变。
- B 组 F13 / F14：参数名已在别名表里改好。

## 2. 模块设计与计划

逐文件改动见 §6（实现后按实际填）。计划：

1. 四组并行改代码；每组同时更新断言了旧手写校验的现有测试，并补「缺字段 → 10400」用例。
2. 统一编译，跑受影响的测试类与 `ArchitectureTest`、`BizEndpointPermTest`、`EndpointSnapshotTest`。
3. 更新 review 文档「留待」表，提交。

## 5. 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | 各组补的缺字段用例（§6 列出）+ 原有用例不变绿 |
| AC2 | 原有用例不变绿（行为不变，只少一次读） |
| AC3 | 商品草稿解析失败不再当成「无草稿」的用例；发票同步上传原有用例 |
| AC4 | 商城买家未授权 + 坏 body → 403 的用例 |

结果：见 §6。

## 6. 实现记录

四组并行改代码，统一编译、统一跑测试。

### 6.1 逐组改动

| 组 | 改动 |
|---|---|
| 打印与发票 | 重印、批量重印、加印、重试生成的请求体加约束，控制器 `@Validated`、`Idempotency-Key` 加 `@NotBlank @Size(max=128)`，删服务里的原因检查；四个打印控制器字段改名（`reprints`、`jobCommands`、`requests`、`facade`、`exports`、`queries`）；发票同步上传收进 `InvoiceTransmissionService.transmitAfterAction`（原来三处各一份，含 `InvoicePortImpl`），日志 `invoice.sync_upload_failed` 只记异常类名；作废 / 折让 / 重开直接返回服务结果，真做了同步上传才重读；重传不再预读，`retry` 自己按门店判 404；时间线只取一行拿 `applicationNo`；`invoiceNo` 路径变量 `@Size(max=64)` |
| 营销、会员标签、商品 | 活动 / 券改状态 `@NotBlank @Pattern`，删服务里的枚举检查；统一活动改状态 `owned()` 三次减为两次（锁内那次保留）；商品草稿解析失败不再当成「无草稿」（回 10500）；门店价、库存 `@PositiveOrZero`，删服务里的负数检查；标签新建 `@NotBlank @Size(max=32)`（校验组只挂新建） |
| 美业 | 四个预约请求 record 的构造器校验改注解；9 个控制器的路径编号、防重键改注解，删 `requireResourceNo` / `requireKey`；内部预约接口补 `@Valid`（构造器没了，内部入口要靠它）；商家取预约按主体 + 门店查，权限只查一次 |
| 商家、订单、收款、商城 | 员工授店、角色名、门店类目、开店结果编号、人员编号改注解；线下收款 `operation` 只查一次；订单 `full()` 复用 `detail()` 已读的子单；`lineNo < 1` 删掉（`@Min(1)` 已管）；商城买家 13 个端点先判买家、再解析请求体 |

### 6.2 非法输入的返回码变化（合法请求不变）

| 场景 | 原来 | 现在 |
|---|---|---|
| 重印 / 加印缺原因或超 60 字 | `PRINT_BLOCKED` | 10400 |
| 重印 / 加印 / 重试生成缺 `expectedRevision` | `PRINT_CONFLICT` | 10400（真正的版本冲突仍是 `PRINT_CONFLICT`） |
| 打印写接口防重键为空或超长 | `PRINT_BLOCKED` | 10400 |
| 活动改状态传非法值（已结束 / 不存在的活动） | `ACTIVITY_ENDED_IMMUTABLE` / `NOT_FOUND` | 10400（先校验入参） |
| 商品草稿 JSON 损坏 | 成功，`data: null` | 10500 |
| 员工授店缺 `storeNo` | 10404 | 10400 |
| 门店类目项缺编号 / `items` 里有 null | `CATEGORY_NOT_FOUND` / 10500 | 10400 |
| 美业商家取别的门店的预约 | 10403 | 10404（与不存在一致，不泄露存在性） |
| 美业路径编号或防重键不合法 | 先判门店范围（可能 10403） | 10400 |
| 商城买家未授权且请求体坏 | `INVALID_REQUEST` | 403 |

### 6.3 偏差与保留

| 项 | 实际 | 为什么 |
|---|---|---|
| C 组 F10 线下收款入参 | **不改**，保留控制器把 `OfflineReceiptReq` 构造器异常翻成 400 | 子代理先把规则抄进了请求体注解，同一套规则就有了两份（违反「同一事实不重复检查」，且会漂移），已撤回；规则只留在领域构造器一处。补的三条 10400 用例保留 |
| B 组 F20 券发放前置检查 | 保留，加注释 | 要在事务外解析受众、按人数预留单号之前挡掉重放和未生效的券 |
| B 组 F24 标签改名 | 服务里的检查保留 | 编辑接口与新建共用请求体，可只传 `enabled` |
| 美业 `OpenAppointmentWorkOrderReq` | 构造器保留 | 内部入口包在通用 `InternalCall<>` 里，注解校验进不去 |
| 门店类目 `requireSelectable`、人员 `identity()`、角色名长度 | 保留 | 是建店路径或上下文值的唯一防线，或业务长度规则，不是请求形状 |

### 6.4 测试

- 编译：backend（含测试代码）、美业插件均通过。
- 美业插件全量（本机）：
  - 5 个模块全部通过，只有 1 条跳过。
  - 新增用例：`BeautyBm04IngressTest` 52/52、`AppointmentBusinessIT` 21/21。
- backend 全量（MySQL，4 进程）：
  - 除 shop-app 外各模块全过。shop-app 有 74 个类失败。
  - 拿到 P1 之前的提交 `b50daebfa` 上，用同一环境重跑这 74 个类：72 个照样失败，属于原有问题，多为 MySQL 方言、上下文装配、booking 越界这类与本期无关的问题。
  - 只在 HEAD 失败的 2 个（`ConsumerStoredValueFlowTest`、`MediaScanFlowTest`）单独重跑都通过，是 4 进程并行下的偶发失败。
  - 74 个里真正由本轮引入的只有一处：`ArchitectureTest` 抓到 P0 在 `BizOfflineSaleController` 写了全限定的 `@Validated`，已改为 import，重跑 27/27。
- 新增用例：
  - `PrintOrderSoftwareFlowTest#reprintAndGenerationRetryRejectMissingRequiredFieldsWithBadRequest`
  - `InvoiceServiceMysqlTest`（跨店重传 404）
  - `BizDashboardAndReviewFlowTest`（改状态非法值）
  - `StorePriceFlowTest`（负数）
  - `BizMemberSessionFlowTest`（标签名）
  - `M9bBizGoodsFlowTest`（损坏草稿）
  - `StoreAndStaffFlowTest`、`StoreCategoryFlowTest`、`OfflineReceiptFlowTest`
  - `BuyerMallHttpContractTest#unauthorizedBuyerWithBadBodyIsForbiddenBeforeParsing`
