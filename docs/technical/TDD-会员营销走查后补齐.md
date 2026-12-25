# TDD-会员营销走查后补齐

状态：已实现（功能-26、27、15、29、31、30） · 2026-12-24

依据：[会员营销任务清单](会员营销-任务清单.md) §6.3 第五轮。后端 6 件：功能-26、27、15、29、31、30，各一个提交。
Pocket 的页面由另一条线做，字段名双方已约定，改名要两边一起改。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 会员名单能按一个等级筛，也能只看没有等级的；总数、分页按筛后算，门店范围照旧 | `MemberQueries#baseQuery` |
| AC2 | 「某个等级」和「没有等级」同时给，回参数错误 | `BizMemberController#members` |
| AC3 | 查活动冲突给了时间，只列真的会同时生效的；没给照旧全列 | `ActivityPeriod`、`ActivityServiceImpl#conflicts` |
| AC4 | 建团购活动时原来拦的照样拦，日期错开也不放过 | `ActivityServiceImpl#assertNoGroupOverlap` |
| AC5 | 冲突列表带对方的起止时间、门店、触发方式 | `ConflictVO` |
| AC6 | 自动发券出错时看得到是什么时候出的错 | `AutoCouponVO.lastErrorAt` |
| AC7 | 「券发完了」和「这个人领满了」是两个原因码 | `CouponGrantServiceImpl#direct` |
| AC8 | 推送后来店里买过的人不算「没来的人」；买了又整单退掉的仍算没来 | `ReachLogMapper#ABSENT_SQL` |
| AC9 | 推送列表、推送详情的「没来」人数，和点进去看到的名单是同一批人 | `MemberReachServiceImpl`、`MemberQueries#baseQuery` |
| AC10 | 线上单整单退完，活动名额和预算加回；重复通知只退一次，不会变成负数 | `AfterSaleActivityReturnConsumer` |
| AC11 | 只退一部分不退名额；「退款退券」开关关掉就不退 | 同上 |
| AC12 | 几家店一起付的，哪家整单退完先退哪家的名额 | `OrderActivityService#releaseStoreOrder` |
| AC13 | 柜台加的、没有顾客账号的会员能选来结账；付清计入单数和消费，退款减回；不替他建账号 | `PosSaleMemberPort#userOf`、`MemberOrderEventConsumer` |
| AC14 | 这种会员点名的券、要认账号的活动写明原因，零售报价照出，其余优惠照减；新客活动不会误给他 | `StoreOrderBenefitPricing#counter`、`OrderBenefitPort#accountOnly` |
| AC15 | 餐饮后付、美业结账同样能选他、同样计数；拉黑的会员仍不能选 | `StoreOrderServiceImpl#insert`、`MemberMapper#checkoutPerson` |

**不做**：

- 顾客自己领券时，发完和领满仍都回 `COUPON_SOLD_OUT`（走查另有登记）。
- 餐饮先付单按会员报价、美业预约和到店接待登记、美业门店启用「试算」后的结账：这几处要改行业插件的认人规则，仍要求顾客账号。
- 收银机离线会员快照：全量快照只给 `ACTIVE` 会员，不含没有账号的。

## §1 现状与影响面

- 会员名单已有等级列（`mbr_member.grade_code`、`grade_name`），没有按它筛的入参。
- 冲突查询只看「商品相同、活动在进行中」，两场日期错开的活动也报冲突；返回里没有时间，商家判断不了。
  同一个方法还给建团购活动做拦截用，不能一起放宽。
- 自动发券的 `last_error` 与 `scanned_at` 是同一句 UPDATE 写的，时间已经有了，只是没给出来。
  发完和领满都记成 `COUPON_SOLD_OUT`。一轮扫几批时，后一批会把前一批的原因清掉。
- 「没来的人」只看点没点开推送、有没有经推送链接下单。没点开、直接来店里买的人仍算没来，会被再推一次。
- 店员在柜台加的会员，本人没登录过就没有顾客账号，状态是 `LEAD`。收银认人只收 `ACTIVE`，又要换成顾客号，两道都过不去，
  整张报价回 `NOT_FOUND`。
- 柜台单整单退完会退回活动名额（第三批做的）；线上单和走售后退款的门店单只退券，名额一直占着。

**影响面**：会员名单与人群条件、活动冲突提示、自动发券设置页；直接发券的几个入口（奖励、指定顾客发放）领满时的错误码。

## §2 方案

**库表**：不改，不需要迁移。**权限码**：不变。

### 2.1 会员名单按等级筛（功能-26）

`GET /biz/members` 加两个可选参数：

| 参数 | 类型 | 说明 |
|---|---|---|
| `gradeCode` | string，1–32 位 | 等级编码，与名单返回的 `gradeCode` 相同 |
| `ungraded` | boolean，默认 false | true = 只要没有等级的 |

两个同时给回 `BAD_REQUEST`（10400）。

- 「没有等级」= `grade_code` 为空。停用等级会清空这一列，发布新规则会全量重算，所以不必再对照现行规则。
- 等级按主体定，不分门店；带 `storeNo` 时先按门店范围筛人，再按等级筛。
- 人群条件是同一个 `MemberQuery`，也带上这两项。没用到时不写进 JSON，已存人群的内容不变。

### 2.2 活动冲突带时间（功能-27）

`POST /biz/activity-conflicts` 入参：

| 字段 | 说明 |
|---|---|
| `goodsNos` | 不变 |
| `startAt`、`endAt` | 可选，毫秒。空 = 那一头不限 |
| `scheduleRule` | 可选，每周几、几点到几点。与建活动的同名字段同一格式：`{"weekdays":[1,3],"from":"10:00","to":"14:00"}` |

三项都空 = 不看时间。结束不晚于开始回 `BAD_REQUEST`。

「会同时生效」的判断（`ActivityPeriod#overlaps`）：

- 从现在往后，存在一刻两边都生效才算；已经过去的重叠不算，一场结束正好另一场开始也不算。
- 每周几、几点按市场时区算。每周规则七天一轮，从起始那天看到下周同一天就够。
- 对方不是每周活动（`schedule_type` 不是 `RECURRING`）时，它身上残留的 `schedule_rule` 不看。

返回 `ConflictVO` 加四个字段：

| 字段 | 说明 |
|---|---|
| `startAt`、`endAt` | 对方的起止，毫秒；空 = 不限 |
| `storeNos` | 对方在哪几家店；**空列表 = 全部门店** |
| `triggerType` | 对方的触发方式，取值同活动 |

建团购活动的拦截继续用不带时间的那个方法。

### 2.3 自动发券的出错时间与原因（功能-15）

`AutoCouponVO` 加 `lastErrorAt`（毫秒，正常为空），取 `scanned_at`；`lastError` 为空时它也为空。

`lastError` 是**最近一轮里最后一次**发不出去的原因，这一轮后面发得出去也留着；下一轮全部正常才清空，重新保存设置也清空。取值：

| 原因码 | 意思 | 这一轮怎么办 |
|---|---|---|
| `COUPON_NOT_ACTIVE` | 券停发或过期 | 停下，下一轮再试 |
| `COUPON_SOLD_OUT` | 券发完了 | 跳过这个人 |
| `COUPON_USER_LIMIT`（新，40051） | 这个人已领满 | 跳过这个人 |
| `COUPON_BUDGET_EXCEEDED` | 券的预算不够 | 跳过这个人 |
| `NOT_FOUND` | 券不存在了 | 跳过这个人 |
| `CONFLICT` | 同时有人在改，或门店正在办归属变更 | 跳过这个人 |

- 两样都占时报 `COUPON_SOLD_OUT`：商家补库存才有用。
- 规则自己的 `totalLimit` 发够了不算出错，看 `issuedCount`。
- `COUPON_USER_LIMIT` 四语词条齐全。奖励发券、指定顾客发券同走这一处，领满时也回这个码。

### 2.4 「没来的人」排除来店买过的（功能-29）

一次推送里，下面四条都满足才算「没来」：

1. 推送发出去了（`mbr_reach_log.outcome = SENT`）。
2. 没点开（`opened_at` 为空）。
3. 没有经推送下单（`ordered_at` 为空）。
4. 从发给这个人的那一刻（`sent_at`）到这次推送的统计截止（`mbr_reach_task.stats_until`，两头都含），没有在这个主体买过。

第 4 条用 `mbr_member_source`：会员每付清一单记一行 `ORDER`，时间是付款时间；整单退完再记一行 `ORDER_VOID`，时间记原单的付款时间。
所以这段时间里「`ORDER` 行数减 `ORDER_VOID` 行数大于 0」就是买过。

- 线上、柜台、餐饮、美业的单都算，不分门店。只退一部分的算买过，整单退完的算没买。
- 过了统计截止再来买，不改变结果，这样旧推送的数字不会一直变。截止后把窗口内的单整单退掉的除外，那个人会回到「没来」。
- 条件只写一处（`ABSENT_SQL`），列表人数、详情人数、会员筛选都用它。走现有索引 `(member_no, occurred_at)`，不改库。
- 字段不变。**含义变了**：「点开的」加「没来的」不再一定等于「发出的」，差的是没点开、但自己来买过的人。
- 没有顾客账号的会员收不到推送，不在这里；功能-30 做好之前他们的消费也没有记。

### 2.5 线上单整单退款退回活动名额（功能-31）

这条改掉 [第三批](TDD-会员营销通用能力-第三批.md) 原来「两种不退名额」的规则。

| 情形 | 退不退名额 |
|---|---|
| 整单退完，门店订单已是「已退款」 | 退 |
| 只退一部分 | 不退 |
| 「退款退券」开关（`refund.return-coupon`）关着 | 不退，与柜台一样 |
| 钱退完了，订单状态却没转成「已退款」 | 不退，留给人工核对 |
| 本次上线前已经退完的老单 | 不补退 |

- 新消费者 `AfterSaleActivityReturnConsumer`（`after-sale-activity-return`）收 `AFTER_SALE_REFUNDED`。
  柜台那个消费者收的是 `STORE_ORDER_REFUNDED`，同一笔退款只会发其中一种。券仍由售后退款自己退，这里不碰。
- 几家店一起付：按使用记录上的门店单号（`ent_usage.sub_order_no`）只退这一家。
  旧算价方式下的单没记门店单号，分不清是哪家，等一起付的几张单都退完或取消了才退。
- 不多退：每次占用只能从「已占」变成「已退」一次，计数的更新带着「够减才减」的条件。
- 名额用完自动结束的活动，名额退回来也不会重新开始，与柜台一样。
- 退掉名额以后，订单详情仍列出当时用的活动（`appliedOf` 改为连已退回的一起读）。

### 2.6 没有顾客账号的会员结账（功能-30）

**各处按什么认人**

| 环节 | 原来 | 现在 |
|---|---|---|
| 零售报价、建单 | 会员号换顾客号，换不到就拒绝 | 换不到留空，会员号记在报价事实里 |
| 断网补传 | 同上，整张单进不来 | 单照收、不挂会员，会员号写进备注（用户 12-25 定，见[离线补传](零售-离线补传遇到没有顾客账号的会员.md) §7）；所以这类单不计入他的单数和消费 |
| 餐饮后付、美业结账（没启用试算） | 插件原样传会员号，零售建单时换 | 同上，插件不用改 |
| 餐饮先付 | 报价的顾客必须就是下单人 | 不变，改回 `MEMBER_ACCOUNT_REQUIRED` |
| 付清、退款事件 | 只有顾客号 | 没有顾客号时另带会员号 |
| 会员计数 | 顾客号 → 人档 | 没有顾客号时，会员号 → 人档 |
| 储值 | 人档号，只收 `ACTIVE` | 不变 |

**会员号存哪**：`ord_price_quote.facts_snapshot.memberNo`，本来就有，**不改库**。原来只有走报价的单才记；
现在没走报价的单，只要会员没有账号也补一份。订单的 `user_no` 留空。

**能用什么**

| 优惠 | 没有账号的会员 |
|---|---|
| 不限人的活动、整单优惠 | 能用 |
| 会员价 | 能用，按会员号取等级（用户 2026-12-25 定：照给） |
| 券、限定人群的活动、按人记次数的活动（新模型） | 不能用 |
| 次卡 | 不能买，回 `MEMBER_ACCOUNT_REQUIRED` |
| 储值 | 不能用，照旧 |

限定人群的活动一律不给：受众按账号认人，会把他当成「不是会员」，新客价就给了老会员。

**契约**

- 零售报价 `unavailable[].reason` 加取值 `MEMBER_ACCOUNT_REQUIRED`：店员点名的券、活动用不上，报价照出。自动带出时直接跳过，不列。
- 行业建单和试算沿用「点名的用不上就整笔拒绝」。错误码不变（`COUPON_NOT_APPLICABLE`、`ACTIVITY_CHOICE_UNAVAILABLE`），
  `data.reason` 带 `MEMBER_ACCOUNT_REQUIRED`。
- 错误码用零售已有的 `MEMBER_ACCOUNT_REQUIRED`（40050），见[店员代客的先付单](零售-店员代客先付单用会员优惠.md) §7。
- `STORE_ORDER_PAID`、`STORE_ORDER_REFUNDED`、`AFTER_SALE_REFUNDED` 末尾加 `memberNo`，只在选了会员而他没有账号时有值。
  旧消费者按名字读，不受影响。

**边界**：会员在付清前被删掉的，这一单不计数，也不报错重试。他后来绑定了账号，之前的单照样在他名下，退款照样减。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `MemberGradeFlowTest#listFiltersByGrade` |
| AC2 | `BizMemberSessionFlowTest`（同时给两个条件） |
| AC3 | `ActivityPeriodTest`、`ActivityGroupBuyTest`、`BizMemberSessionFlowTest`（冲突时间） |
| AC4 | `ActivityGroupBuyTest` |
| AC5 | `ActivityGroupBuyTest` |
| AC6、AC7 | `AutoCouponFlowTest#userLimitAndSoldOutAreDifferentReasons`、`MerchantCouponTemplateFlowTest` |
| AC8、AC9 | `ReachEffectFlowTest#whoeverBoughtAfterwardsIsNotAbsent` |
| AC10 | `MemberMarketingWithoutLegacyTablesTest#onlineRefundReturnsTheCoupon` |
| AC11 | `AfterSaleActivityReturnConsumerTest` |
| AC12 | `ActivityOrderQuotaTest#returningOneStoreOrderLeavesTheOthersPaidTogether`、`AfterSaleActivityReturnConsumerTest` |
| AC13 | `MemberMarketingWithoutLegacyTablesTest#memberWithoutAccountCanCheckOut`、`MemberOrderEventConsumerTest#memberWithoutAccountIsFoundByNumber` |
| AC14 | `MemberMarketingWithoutLegacyTablesTest#accountOnlyBenefitsAreExplained` |
| AC15 | `IndustryBenefitOrderScenarioTest#memberWithoutAccountIsCounted`（餐饮）、`StoreOrderServiceImplIndustryCallerTest#memberWithoutAccountIsKeptInTheQuoteFacts`（美业）、`StoreOrderMysqlTest#memberWithoutAccountTravelsWithTheEvents`、`MemberScopeRowsTest` |

真实输出：

```text
H2     11 个类 Tests run: 81, Failures: 0, Errors: 0, Skipped: 0
       （ActivityPeriodTest 4、ActivityGroupBuyTest 7、MemberGradeFlowTest 8、MemberGradeOnMemberTest 3、
        MemberEnrollFlowTest 13、BizMemberSessionFlowTest 8、AutoCouponFlowTest 7、
        MerchantCouponTemplateFlowTest 15、FissionRewardFlowTest 8、RetailMemberIdleRuleFlowTest 1、
        BackendI18nParityTest 7）
MySQL  MemberGradeFlowTest 8、AutoCouponFlowTest 7、ActivityGroupBuyTest 7，全部通过

功能-29
H2     ReachEffectFlowTest 10、MemberReachFlowTest 14、ReachSnapshotCacheTest 3、MemberScopeFlowTest 5，全部通过
MySQL  ReachEffectFlowTest 10，全部通过

功能-31
H2     AfterSaleActivityReturnConsumerTest 4、ActivityOrderQuotaTest 5、MemberMarketingWithoutLegacyTablesTest 8、
       ActivityQuotaOrderFlowTest 1、OrderBenefitPortTest 22，全部通过；ArchitectureTest 36（跳过 1）
MySQL  MemberMarketingSplitDatabaseMysqlTest（按正式迁移建库，含 onlineRefundReturnsTheCoupon）通过

功能-30
H2     43 个类全部通过，其中 MemberMarketingWithoutLegacyTablesTest 10、IndustryBenefitOrderScenarioTest 8、
       MemberOrderEventConsumerTest 4、CounterQuoteServiceTest 30、StoreOrderOneQuoteTest 92、
       MemberScopeRowsTest 12；ArchitectureTest 36（跳过 1）
MySQL  MemberMarketingSplitDatabaseMysqlTest 11、StoreOrderMysqlTest 163、IndustryServiceOrderMysqlTest 32、
       MemberOrderEventFlowTest 7，全部通过
       MemberScopeRowsTest 12 条里 1 条不过：它等的是 H2 对检查约束报的异常类型，MySQL 报的是另一种，与本次改动无关
```

## §6 对账二 · 设计 → 实现

| 设计 | 实际 |
|---|---|
| 功能-30 没写会员的消费记录怎么列 | 12-25 走查发现：没有账号的会员清单是空的。`MemberPurchasePort.purchases` 加了 `orderNos`，单号取自 `mbr_member_source`（最近 500 张），与账号取并集；接口返回不变 |
| 功能-15 的消息文案跟请求语言 | 定时任务里没有请求。改用 `StoreMarkets.localeOfEntity`，按商家市场定语言 |
| 功能-31 只加退名额 | 多改了 `appliedOf`：它原来只读没退回的记录，名额一退，订单详情就看不到用过哪个活动了 |
| 功能-30 按任务描述，是没有顾客账号被拒 | 还有一道：柜台加的会员状态是 `LEAD`，收银认人的 SQL 只收 `ACTIVE`。结账另用一条 SQL 放开，储值仍用原来那条 |
