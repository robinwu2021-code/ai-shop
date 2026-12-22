# TDD-会员营销通用能力（第一批）

状态：已实现（未提交、未上线）· 2026-12-22
关联需求：会员营销-需求清单 A02、C01、C06、D07、E01、E03、E07；任务 代码-02、代码-03、代码-06、接口-04、接口-06（部分）
依据：用户 12-22「优先完善会员营销模块的通用能力，然后再处理业务调用」
档位：1（新增 1 个端点、2 处 JSON 字段、1 个受众类型、2 个来源类型；不建表、不加列）

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | Given 会员有一笔已计入的订单 When 部分退款 Then 累计消费减去退款额，单数不变 | `MemberEventPort#onOrderRefunded` → `MemberService#onOrderRefunded` |
| AC2 | Given 同上 When 整单退完 Then 单数减一、消费减剩余额、分层重算；次日重算结果不变 | 同上；`MemberLevelServiceImpl#countOrders` 扣掉作废的单 |
| AC3 | 同一退款号重复通知只减一次；订单没计入过会员的，退款不动任何数 | 来源台账按退款号判重 |
| AC4 | 触达成单跟着退款走：部分退减金额，整单退撤销成单 | `ReachAttribution#onRefunded` |
| AC5 | 建券的币种取主体所在市场；用券记录的币种与券一致 | `MarketingCurrency`、`CouponTemplateServiceImpl`、`CouponRule`、`CouponUseServiceImpl` |
| AC6 | 发布活动时核对币种与主体市场一致，不符的不能发布 | `ActivityVersionServiceImpl`、`ActivityPresetExecutionPolicy` |
| AC7 | 以前发布的活动都标着 CNY，照旧生效 | `UnifiedOrderActivityPricingServiceImpl#discount` |
| AC8 | 立即发送带防重键重发，不会发第二遍；同键不同内容报冲突 | `ScheduledReachService#sendNow` |
| AC9 | 立即发送逐人提交；限定时间内没发完的，任务继续发，返回里写明还剩几人 | 同上；`ReachResult.pending` |
| AC10 | 受众可以是单个会员：发消息、发券都能用；活动不接受 | `AudienceItem.MEMBER`、`AudienceResolver`、`ActivityServiceImpl` |
| AC11 | 商户能按券、门店、时间查逐笔核销记录，退回的那笔也看得到；看不到别家的 | `GET /biz/coupon/usage/list` |

**孤立项**：没有。**不做**：接付清与退款事件（第二步的业务调用）；品牌券、品牌活动与品牌分摊的币种（三处入参都固定 CNY，品牌券还走支付服务，随券迁移 P5 一起改）；平台券按币种挑商家（12-03 定了默认台湾，全平台一个币种，挑不出差别）；`pmt_apply` 并表；等级规则发布。

## §1 现状与影响面

- 可直接复用：`ScheduledReachServiceImpl` 已有防重键、逐人落名单、逐人短事务、断点续发。立即发送现在另有一套，在一个事务里循环，中途失败会全部回滚，而站内信可能已经出去。**改成走同一条路，删掉那一套。**
- 可直接复用：`mbr_member_source` 已经是「按单号判重」的台账，退款沿用它，不建表。
- 会被改到的：立即发送、建券、改券、用券、线上活动算价、活动发布、每日分层重算、会员详情与运营端会员详情里的来源列表。
- 不受影响：券的占用与退回规则、预约发送、旧活动模型的算价、储值。

## §2 方案

### 契约变更

- **端点**：
  - 新增 `GET /biz/coupon/usage/list`，参数 `couponNo`、`storeNo`、`from`、`to`（毫秒）、`page`、`size`，权限 `biz:campaign`（与发放记录一致）。
  - `POST /biz/member-reach/send` 接受可选请求头 `Idempotency-Key`。不带的照旧能发，只是没有防重；Pocket 更新后再改必填。
- **JSON**：`ReachResult` 加 `pending`（还没发到的人数，通常是 0）；受众项 `type` 加 `MEMBER`，`value` 是会员号。
- **库表**：不建表、不加列。`mbr_member_source.source_type` 多两个取值：`REFUND`（部分退款）、`ORDER_VOID`（整单退完），`ref_no` 是退款号，`occurred_at` 记**原订单的付款时间**，这样近 90 天的单数加减落在同一个窗口里。这两种不是「来源」，两处来源列表都要滤掉。
- **行为变化**：立即发送被跳过的人也留一行结果（没有触达号和发送时刻），与预约发送一致。
- **权限码、i18n、配置**：不变。

### 模块设计

| 动作 | 路径（`backend/` 下） | 说明 |
|---|---|---|
| 修改 | `shop-base/.../spi/member/MemberEventPort.java` | 加 `onOrderRefunded` |
| 修改 | `shop-base/.../spi/member/MemberQueryPort.java` | 受众类型 `MEMBER` |
| 修改 | `shop-base/.../common/StoreMarkets.java` | 加按主体取市场 |
| 修改 | `shop-core/.../member/` 的 `MemberService(Impl)`、`MemberEventPortImpl`、`MbrMemberSource`、`ReachAttribution`、`MemberLevelServiceImpl` | 退款冲减 |
| 修改 | `shop-core/.../member/` 的 `ScheduledReachService(Impl)`、`MemberReachService(Impl)`、`AudienceResolver` | 立即发送走同一条路；单个会员 |
| 新增 | `shop-core/.../promotion/service/impl/MarketingCurrency.java` | 主体 → 币种，只此一处 |
| 修改 | `shop-core/.../promotion/` 的 `CouponTemplateServiceImpl`、`CouponUseServiceImpl`、`CouponRule`、`UnifiedOrderActivityPricingServiceImpl`、`ActivityVersionServiceImpl`、`ActivityPresetExecutionPolicy` | 币种 |
| 修改 | `shop-core/.../promotion/service/impl/ActivityServiceImpl.java` | 活动不接受单个会员 |
| 新增 | `shop-core/.../promotion/service/CouponUsageService.java` 与实现；`EntUsageMapper` 加一条查询 | 核销记录 |
| 修改 | `shop-gateway/.../portal/biz/` 的 `BizMemberController`、`BizCouponController`；`CustomerReportingServiceImpl` | 请求头、端点、滤掉退款行 |

### 关键规则

- **退款**：调用方给退款号、原订单号、主体号、退款额、是否整单退完。先锁会员行再判重，两个退款同时到也只各减一次。最近下单时间不回退：他确实来过。
- **币种**：按主体市场换算；主体没写市场的按部署默认市场，与发货等处同一口径，平台券也按它。12-03 定了「暂不考虑市场，默认台湾」（`TaiwanMarketPort` 对任何市场都答台湾），所以**现在取出来一律是 TWD**。
- **存量不改数据**：老券的快照里没有币种，按主体市场取。以前建的券模板仍标 CNY，改一次之后变成 TWD；这个标签不影响能不能用、减多少。此前只有标 CNY 的活动才能发布，库里已发布的都是 CNY，算价时按标签拦会让它们全部停掉，所以币种只在发布时核对。柜台收款仍按收款币种核对，与原来一样。
- **立即发送**：建任务与落名单在一个事务里，受众有错整体不留痕。随后在请求里最多发 10 秒，没发完由现有的分钟任务接着发。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 |
|---|---|
| AC1、AC3 | `MemberRefundFlowTest#partialRefundReducesSpendOnce`、`#unknownOrderIsIgnoredAndRefundIsNotASource` |
| AC2 | `MemberRefundFlowTest#fullRefundDropsTheOrderAndSurvivesNightlyRecompute` |
| AC4 | `MemberRefundFlowTest#reachResultFollowsRefund` |
| AC5 | `CouponMarketAndUsageFlowTest#couponFollowsMerchantMarket`、`#couponIssuedBeforeCurrencyWasRecordedStillWorks` |
| AC6、AC7 | `UnifiedOrderActivityTransactionTest#currencyIsCheckedWhenPublishingAndActivitiesPublishedWithTheOldLabelKeepWorking` |
| AC8 | `MemberReachFlowTest#resendingWithSameKeyDeliversOnce` |
| AC9 | `MemberReachFlowTest#unfinishedSendIsResumedByTheMinuteJob` |
| AC10 | `MemberReachFlowTest#singleMemberAudience`、`MemberAudienceFlowTest#activityRejectsNamedMember` |
| AC11 | `CouponMarketAndUsageFlowTest#merchantSeesEveryRedemption`、`BizEndpointPermTest`（权限码） |

在 MySQL 9.7.4 上（`SHOP_TEST_DB=mysql`，`MerchantCouponTemplateFlowTest` 的会员营销库按目标 DDL 建）：

```
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 MemberRefundFlowTest
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 CouponMarketAndUsageFlowTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0 MemberReachFlowTest
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0 ReachEffectFlowTest
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 MemberLevelRecomputeTest
Tests run: 15, Failures: 0, Errors: 0, Skipped: 0 MerchantCouponTemplateFlowTest
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 StoreCodeRedeemTest
```

H2 上另跑了券、会员、活动、品牌、触达、架构相关的 103 个测试类。剩下 5 条失败，在没改动的提交 `da40bdc4e` 上同样失败：`ArchitectureTest` 两条（`paybridge` 三个类、`OnlinePaymentService` 的位置与命名）、`MemberBrandHttpFlowTest`、`MemberCodeHttpFlowTest`、`MpEndpointAuthTest` 各一条。

没有覆盖到：发券给单个会员只验了受众解析（发券与发消息共用），没有单独走一遍发券；核销记录没有走 HTTP；没有在测试环境实测。

## §6 对账二 · 设计 → 实现

文件与 §2 一致，另有：

| 文件 | 为什么动 |
|---|---|
| `MemberRows` | 「不是来源」的条件给手写 SQL 用，放在会员模块一处 |
| `ShopStoreMemberRoutes` | 新端点要登记，否则门店身份进不来 |
| `packages/shared` 的 `member.ts`、`b-app` 的模拟数据 | `ReachResult` 加了字段 |
| `known-fully-qualified-refs.txt` | `MemberReachServiceImpl` 的 2 处已清掉，基线减一行 |
| `docs/api/网关接口清单*.md`、B 端功能点表 | 生成器重出，多一个端点 |

**偏差**：

- 原来打算平台券只抵同币种商家、线上算价也核对币种。实现时查到 12-03 已定默认台湾，前者没有意义，后者会让存量活动停掉，都去掉了。
- 旧测试改了三处断言或夹具：每日上限被拒的人从「没有行」改为「有行、带原因」；两个活动用例的币种从 CNY 改为 TWD。

**没有重出**：`docs/technical/API清单/`。它要同时读 Pocket 的目录，在工作树里读不到，重出会把页面对应列清空；合并后在主目录跑 `python3 backend/scripts/gen-api-db-map.py` 和 `gen-api-catalog.py`。
