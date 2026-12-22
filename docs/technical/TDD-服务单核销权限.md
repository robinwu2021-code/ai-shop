# TDD-服务单核销权限

状态：已实现，在分支 `claude/retail-c3-verify-b4f880`，未合入、未部署；Pocket 没改
关联：[零售-任务清单](零售-任务清单.md) §25 任务 G24；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D29、GO-O21 核销记录；[泛零售-场景清单](../requirements/泛零售-场景清单.md) GS-24
创建：2026-12-22 · 最后更新：2026-12-22

顾客线上买了到店服务，付款后手里有一个 6 位核销码，到店却核不掉：核销只认自提点，服务单没有自提点。这份设计让「能管这张单所属门店、并且在那家店有核销权限的人」可以核销服务单。自提单照旧按自提点判。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | Given 一张已付款、履约中的到店核销单，没有自提点号；When 所属门店里有 `biz:verify` 的店员（或店主）扫码；Then 核销成功，订单转已完成 | `PickupServiceImpl#mayVerify` |
| AC2 | Given 同一张单；When 别的主体的人，或同主体但没被授权到这家店的店员扫码；Then 回 `CODE_NOT_FOUND`、不带单号，与不存在的码回包相同，订单不动 | 同上 |
| AC3 | Given 店员在当前门店没有 `biz:verify`；Then 接口回 `70006`。Given 他在当前门店有、在单子所属门店没有；Then 回 `CODE_NOT_FOUND` | 前半：控制器上已有的 `@PreAuthorize`；后半：`#mayVerify` |
| AC4 | 自提单的判定、原因码、未到货拦截都不变 | `#mayVerify` 的自提分支沿用原判断 |
| AC5 | 服务单核销过再扫，回 `ALREADY_VERIFIED` 并带单号，与自提单相同 | `PickupServiceImpl#complete`（原 `#doVerify` 后半段，状态判断不改） |
| AC6 | 行业自己的服务单（餐饮、美业）仍不能在这里核销，回 `CODE_NOT_FOUND`；混在批量里也不影响其他单 | `FulfillmentQueryPortImpl#toPickupOrder` 只给零售单填 `serviceStoreNo` |
| AC7 | 服务单的核销记录不挂到无关的自提点上；订单时间线写「已核销」，不写「已取货」 | `PickupServiceImpl#log`、`#complete` |

**孤立项**：无。核销之后交给行业去执行是差距 D23（任务 G19），不在这次范围。

## §1 现状与影响面

### 重核结论：D29 属实

2026-12-22 按 v2（`70771fc1c`）读代码核对，又在判定没改的代码上用真实接口走了一遍：本店店员扫自己店已付款的服务单，回 `{"success":false,"reason":"CODE_NOT_FOUND"}`。

- **码怎么来**：`OrderServiceImpl` 支付成功分支对每张门店订单写 `verify_code`（6 位，全表唯一）。只有交给服务执行的单（`SERVICE_EXECUTION`）不写。服务类的单同时转成履约中（`FULFILLING`）。
- **自提点怎么来**：`OrderServiceImpl#resolvePickups` 只给到店自提、社区自提配点。服务单的 `pickup_no` 只有下单请求里显式带了才有值，而且带的值不校验（`#requirePickupServed` 对非自提直接返回）。
- **在哪核销**：`POST /biz/pickup/verify`、`POST /biz/pickup/verify/batch`（`BizPickupController`）→ `PickupServiceImpl#verify`、`#verifyBatch` → `#doVerify`。

**今天谁能核、谁被挡**

| 关卡 | 判什么 | 对服务单的结果 |
|---|---|---|
| 控制器 `@perm.canBiz('biz:verify')` | 当前门店有没有核销权限。店主、店长、店员默认有；理货员、配送员没有 | 过 |
| `PickupServiceImpl#doVerify` 第一个判断（原 151 行） | 订单的 `pickup_no` 在不在本账号的自提点集合里 | **所有人都被挡，包括店主**：`pickup_no` 为空，一律回 `CODE_NOT_FOUND` |

所以缺的不是权限码，是「这张单归谁核」的判断只有自提点一种答案。

反过来还有一个口子：买家下服务单时随手带一个自提点号，那个点所属的店（可以是别的商家）就能把这张单核成已完成，真正提供服务的店反而核不了。改成按门店判后一并关上。

**行业单走另一条路**

- 餐饮、美业的单经行业端口（`IndustryFulfillmentServiceImpl`）核销，凭行业回执完成。
- 美业柜台单付清即完成（`StoreOrderIndustryPolicy#deliveredAtCheckout`），没有核销这一步。
- 行业单也可能有码（后付单接单时写）。`FulfillmentQueryPortImpl#complete` 发现有行业来源就抛 `20004`。放开门店判断时要先把行业单排除，否则单张扫码从「找不到」变成报错；批量里混进一张，会让整批回滚。

**可直接复用**

- `biz:verify`（`BizPerms.VERIFY`）：注释就是「交付确认，等于签收，要面对顾客」，角色默认配置也合适。
- `BizContext#hasStoreAccess`：这家店我能不能管。店主是主体下全部门店，店员是被授权的那几家。
- `BizContext#withStore(门店).can(权限码)`：在指定门店有没有某个权限。`BizEntitlementUseController`、`BizMessageController` 都这么用。

**会被改到的**：`POST /biz/pickup/verify` 与 `/verify/batch` 对到店核销单的结果。

**明确不受影响的**

- 自提单（到店自提、社区自提）的核销、到货登记、分拣、短少上报。
- 团长核销（`GroupServiceImpl#verifyGroupPickup`）：按团号判，不走这段。
- 上门预约（`APPOINTMENT`）：顾客端不显示核销码，由商家点「送达」完成，仍按原判断。
- 退款、结算、行业履约。

## §2 方案

### 契约变更

- 端点：不加、不改路径，不改请求体和响应体。
- 库表 / 迁移：无。
- 权限码：不加，沿用 `biz:verify`，不需要新功能点。
- 错误码与原因码：不加。沿用 `70006`（当前门店没有核销权限）、`CODE_NOT_FOUND`、`ALREADY_VERIFIED`、`REFUNDED`、`NOT_PAID`。
- i18n 词条、配置项：无。

### 判定

一张单由谁核，看东西在哪交付：

| 单子 | 在哪交付 | 谁能核 |
|---|---|---|
| 零售的到店核销单（`STORE_VERIFY`） | 卖它的门店 | 能管这家店，且在这家店有 `biz:verify` |
| 其他（自提单等） | 自提点 | 订单的自提点在本账号的自提点集合里（原规则） |

**自提点场景还成立吗**：成立，而且不能并进门店规则。社区自提点会承接别家商家的货，货在点上，卖货的店手里没有货；按「所属门店」判会让卖家远程把没交出去的货核成已取货，承接点反而核不了。所以两条规则按履约方式二选一，不是「满足一条就行」。

**服务单带了自提点号时**只看门店，不看那个点。那个号是买家请求里带来的、没校验过，不能用来授权。

**权限按单子所属的门店判**，不按当前门店。店员在 A 店是店长、在 B 店只是理货员，站在 A 店扫 B 店的服务码，应当核不了。控制器只看得到当前门店，所属门店要查到单才知道，所以第二次判断放在服务里。

**跨店怎么拒**：回 `CODE_NOT_FOUND`，不带单号。与「别的自提点的码」同一口径：说「不是你的店」等于告诉试码的人这个码是活的。连续失败 20 次锁定照旧生效。

**停业的店**：可以核。停业不改变管理权限（`BizIdentityResolverImpl` 对 `storeNos` 的说明），顾客付过钱的服务要能收尾。自提点仍只算营业中的门店，不变。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-base/…/spi/trade/FulfillmentQueryPort.java` | `PickupOrder` 加 `serviceStoreNo`：零售到店核销单的所属门店，其他为空 |
| 修改 | `backend/shop-core/…/trade/port/FulfillmentQueryPortImpl.java` | `toPickupOrder` 填这个字段；行业单不填 |
| 修改 | `backend/shop-core/…/fulfillment/service/impl/PickupServiceImpl.java` | 判定收到 `mayVerify` 一处；核销记录与时间线文案 |
| 修改 | `backend/shop-gateway/…/portal/biz/BizPickupController.java` | 只改类注释：服务单按门店判 |
| 修改 | `backend/shop-core/src/test/…/PickupVerifyEnumerationGuardTest.java` | 构造参数多一个，断言不动 |
| 修改 | `backend/shop-core/src/test/…/trade/GenericIndustryFulfillmentGuardTest.java` | 加一条：只有零售到店核销单给门店号 |
| 新增 | `backend/shop-core/src/test/…/fulfillment/service/impl/ServiceOrderVerifyScopeTest.java` | 判定的各种组合 |
| 新增 | `backend/shop-app/src/test/…/scenario/ServiceOrderVerifyFlowTest.java` | 从下单到核销走真实接口 |

### 计划

1. 写两个测试类，看它们因为「核不了」而红。
2. 加 `serviceStoreNo`，改判定。
3. 跑相关测试类，与未改动的 v2 逐条对比。
4. 出文档索引，过闸门，回填 §5、§6。

## §4 给 Pocket 的对接说明

接口、请求体、返回体都没变，不改也能用。

- 能直接用的：工作台「自提核銷」（`WorkInbox.kt` 的 `PickupVerification`）是自由输码，输服务单的码就能核。
- 建议改的：那一页的标题「自提核銷」、输入框「取貨碼」、失败提示「請確認取貨碼及到貨狀態」只说自提，服务单的店员会看不懂。
- 现在看不到服务单的：线上订单列表（`RemoteOnlineOrders`）的履约方式清单里没有 `STORE_VERIFY`；团购取货清单取自 `/biz/pickup/orders`，只有自提单。店员要靠顾客报码。

## §5 对账三 · 实现 → 需求（测试）

2026-12-22 在本机实跑。场景测试用 H2，这次没有动 SQL。

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1、AC5、AC7 | `ServiceOrderVerifyFlowTest#clerkOfTheSellingStoreVerifies`：建服务、下单不带自提点、付款、店员扫码、再扫一次；查时间线与核销记录 | 通过 |
| AC2 | `ServiceOrderVerifyFlowTest#othersCannotTellTheCodeIsAlive`：分店店员、别的商家与不存在的码回包相同，订单不动；店主站在分店能核总店的单 | 通过 |
| AC3 | `ServiceOrderVerifyFlowTest#verifyPermissionIsJudgedAtTheSellingStore`：本店理货员回 `70006`；总店理货员兼分店店员站在分店，回 `CODE_NOT_FOUND` | 通过 |
| AC1–AC4、AC7 | `ServiceOrderVerifyScopeTest`（7 条）：所属门店、权限跟着单子的门店走、外人、服务单带自提点号、自提单照旧、没有归属的单不抛错、核销记录 | 通过 |
| AC4 | `M4FulfillmentFlowTest`（22 条）、`PickupVerifyEnumerationGuardTest`（4 条）：断言一行没改 | 通过 |
| AC6 | `GenericIndustryFulfillmentGuardTest#onlyRetailStoreVerifyOrdersNameTheirServiceStore`；没有门店号也没有自提点号的单回「找不到」由 `ServiceOrderVerifyScopeTest#orderWithoutAnyPlaceIsNotFound` 守 | 通过 |

判定没改之前，这些新测试跑过一遍：`ServiceOrderVerifyScopeTest` 7 条红 6 条，`ServiceOrderVerifyFlowTest` 3 条红 2 条。没红的两条一条守自提单照旧，一条守没有权限的人核不了，本来就该过。`GenericIndustryFulfillmentGuardTest` 新增的一条是实现之后加的，没有单独的红。

**与未改动的 v2（`70771fc1c`）对比**：同一组测试类，基线 192 条、红 3 条；改后 203 条（多出的 11 条是新加的）、红 3 条，三条的失败内容逐字相同：
`ArchitectureTest#implsMustLiveInDedicatedPackage`、`ArchitectureTest#serviceMustBeInterface`、`FunctionPointPermAlignmentTest#everyRegisteredPointHasAnEndpointOrNativePaymentPage`。

**没验证的**

- 没起服务、没在 Pocket 上点过。
- 没连 MySQL 跑（没有动 SQL）。
- 行业插件的测试没跑。`FulfillmentQueryPort.PickupOrder` 多了一个构造参数，本仓库只有 `FulfillmentQueryPortImpl` 和一个测试在构造它。
- 批量里混进行业单只由上面两条单元用例拼起来证明，没有造真实的行业单走一遍批量接口。

## §6 对账二 · 设计 → 实现

改动文件与 §2 模块设计一致，另有生成物 `docs/technical/README.md`。

### 偏差与遗留

- 原 `#doVerify` 拆成 `#mayVerify`（归不归我核）和 `#complete`（什么状态能核）。记日志挪进 `#guardedVerify`，单张与批量少一处重复。
- **行为有一处收紧**：服务单带了自提点号时，那个点的店员以前能核，现在不能（§2「判定」）。
- 遗留，都没做：
  - 核销台的待办数、订单列表、按码搜索（`/overview`、`/orders`、`/verify/search`）仍只有自提单。扫码或输全码能核，报后几位搜不到服务单。
  - 经营台待办的「待核销」数（`MerchantOrderServiceImpl#todo`）也只数自提单。
  - 自提单只看点归不归我，不看我在那个点所属的门店有没有核销权限：在 A 店是店员、在 B 店是理货员的人，站在 A 店能核 B 店自提点的单。原有行为，这次没动。
  - 有未结售后的单核销会抛 `10409`；在批量里会让整批回滚。原有行为，服务单现在也会碰到。
