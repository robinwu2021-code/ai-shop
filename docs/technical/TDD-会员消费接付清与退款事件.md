# TDD-会员消费接付清与退款事件

状态：已实现（未提交，未部署） · 2026-12-22

依据：[会员营销任务清单](会员营销-任务清单.md) 接口-02、代码-01；[需求清单](../requirements/会员营销-需求清单.md) A02、M02；
用户 12-22「开工」。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 会员在柜台付清一单，单数加一、消费加上实付，门店那份同样加；餐饮结帐单、美业单、线上单也一样 | `MemberOrderEventConsumer` 收 `STORE_ORDER_PAID` |
| AC2 | 柜台按会员号建的单，付清和退款事件带顾客号、币种、付款时间；散客单顾客号为空 | `StoreOrderSettlementServiceImpl` |
| AC3 | 部分退款只减金额；退完那次单数减一。门店退款和线上售后退款都算 | 同一个消费者收 `STORE_ORDER_REFUNDED`、`AFTER_SALE_REFUNDED` |
| AC4 | 同一事件重复投递只算一次 | 付清按订单号、退款按退款单号，`mbr_member_source` 已有 |
| AC5 | 退款事件比付清事件先处理，最后的数一样 | 退款事件带付清信息，先补计付清再冲减 |
| AC6 | 散客、没绑手机号的顾客不入会，事件正常消费完，不反复重试 | `MemberOrderEventConsumer` |
| AC7 | 线上付款不再直接写会员库，会员只有这一个入口 | `OrderServiceImpl` 去掉直接调用，`MemberEventPort` 去掉两个订单方法 |
| AC8 | 事件晚到时，最近下单时间不会往回退；两单同时到，不丢一单 | `MemberServiceImpl` |

**不做**：邀请改成付款后达成（代码-12，等定）；历史订单补算；Pocket 页面。

## §1 现状与影响面

- 会员的单数、消费、分层和触达成单，只有 `OrderServiceImpl` 付款后直接调用会员模块时才更新。柜台、餐饮结帐、美业柜台单
  付清后没有人写会员库。
- 冲减能力第一批已经做好（`MemberService#onOrderRefunded`），没有人调。
- 线上售后退款发 `AFTER_SALE_REFUNDED`，门店退款发 `STORE_ORDER_REFUNDED`。同一笔钱只走其中一种，不会重复减。
  前者没有主体、门店，也看不出是不是退完了。
- 门店订单建单时，会员号已经换成顾客号；会员没有账号时建单直接报「找不到」。所以带会员号的单一定有顾客号，
  按顾客号找人就够，不用在事件里另带会员号。**任务清单原来写「要按会员号认人」，核对后不需要。**
- 在线直接调用失败时只记日志，不重试，那一单就漏了。接到事件上之后失败会重投。

**影响面**：线上付款、门店订单付清与退款、线上售后退款、会员列表与分层、触达效果、付款后入会的时间
（原来付款提交后马上写，现在经发件箱，正常情况下是秒级）。

**已有数据**：不补算。上线前在柜台付过的单，会员那边仍然没有；上线后这些单如果退款，会先补计付清再减，净额是对的。
上线前已经计过的线上单，订单号已在来源表里，不会再计。

## §2 方案

### 契约变更

- **端点、库表、权限码、词条、配置**：不变。
- **事件字段**（只加不改；旧消费者按名字读，不受影响）：

| 事件 | 加的字段 |
|---|---|
| `STORE_ORDER_PAID` | `userNo`、`currency`、`paidAt` |
| `STORE_ORDER_REFUNDED` | `userNo`、`currency`、`payAmount`、`paidAt` |
| `AFTER_SALE_REFUNDED` | `entityNo`、`storeNo`、`currency`、`payAmount`、`paidAt`、`full` |

- **`ORDER_PAID`、`SUB_ORDER_PAID` 的顾客号仍为空**（柜台单）。通知模块收到 `ORDER_PAID` 会给顾客发「备货后凭取货码自提」，
  柜台买的人不该收到。会员只看 `STORE_ORDER_PAID`。

### 设计

- **一个消费者**：`member/service/impl/MemberOrderEventConsumer`，收上面三种事件，放在会员模块里。交易模块只发事件，不认识会员。
- **先付后退不靠投递顺序**。线上退款事件的聚合是售后单，和付清不在一条处理线上；付清投递失败重试时，退款也会先到。
  所以退款事件自带付清信息，消费者先按付清计一次（已计过就跳过），再冲减。
- **顾客号为空、找不到人档**：直接结束，不抛错。
- **升级时还在排队的旧事件**没有新字段，按缺字段跳过。线上那几单旧代码已经直接计过。
- **并发**：会员行更新原来不看有没有改到。改成没改到就抛 `CONFLICT`，由发件箱重投，和退款冲减同一做法。
- **最近下单时间**取较晚的，首单时间取较早的，会员和门店两份都这样。

### 改哪些文件

| 文件 | 改什么 |
|---|---|
| `shop-base/.../spi/trade/OrderEvents.java` | 三个事件加字段 |
| `shop-base/.../spi/member/MemberEventPort.java` | 去掉付清、退款两个方法，只留绑定手机号 |
| `shop-core/.../member/service/impl/MemberOrderEventConsumer.java` | 新增 |
| `shop-core/.../member/port/MemberEventPortImpl.java`、`member/service/impl/MemberServiceImpl.java` | 去掉转发；并发与时间 |
| `shop-core/.../trade/service/impl/OrderServiceImpl.java` | 去掉直接调用，事件补字段 |
| `shop-core/.../trade/service/impl/StoreOrderSettlementServiceImpl.java`、`AfterSaleServiceImpl.java`、`trade/order/refund/service/impl/RefundResultServiceImpl.java` | 事件补字段 |

## §5 对账三 · 验证

| AC | 测试 |
|---|---|
| AC1、AC3、AC4、AC5、AC6、AC8 | `MemberOrderEventFlowTest`（事件经发件箱投递到真实会员库表） |
| AC2 | `StoreOrderMysqlTest`、`IndustryServiceOrderMysqlTest`（真 MySQL，事件载荷） |
| AC5、AC6 与旧事件 | `MemberOrderEventConsumerTest` |
| AC7 | `MemberOrderEventFlowTest` 走线上真实下单付款 |

**跑出来的结果（12-22）**

| 环境 | 范围 | 结果 |
|---|---|---|
| 真 MySQL 9.7，会员营销库单独一个库 | `StoreOrderMysqlTest` 121、`IndustryServiceOrderMysqlTest` 19、`MemberOrderEventFlowTest` 7、`MemberRefundFlowTest` 4、`MemberMarketingMysqlDualDatabaseTest` 5、`FoodPrepayCounterCollectionTest` 5 | 全过，没有跳过 |
| H2 | 订单、售后、退款、会员、通知、发件箱、架构测试共 794 条 | 21 条失败：20 条改动前就有，1 条是完整类名的基线没跟着改小，已改并重跑通过 |

闸门：18 道里 `sql-port`、`app-backend-orphan` 两道红，改动前就红，这次没有新增。没在现场点过。

## §6 对账二 · 设计 → 实现

§2 列的文件都改了，没有多改生产代码。随之改动的：

- `backend/known-fully-qualified-refs.txt`：`OrderServiceImpl` 从 95 处降到 89 处。
- 测试：新增 `MemberOrderEventFlowTest`、`MemberOrderEventConsumerTest`；`MemberMarketingWithoutLegacyTablesTest` 加一条柜台真实开单、
  收款、退款；事件载荷断言加进 `StoreOrderMysqlTest`、`IndustryServiceOrderMysqlTest`；五个测试按新字段改了构造。

**和设计不同的一处**：新字段一律用包装类型（`Long`、`Boolean`）。写成原始类型时，升级前排队的旧事件缺这些字段，
别的消费者按类型解析可能直接失败。

**上线时要知道的**

- `.81` 用的是每个消费者单独投递（`SHOP_OUTBOX_PLATFORM_MODE=unified`），会员失败只重试会员自己。默认的旧模式里，
  同一事件的消费者共用一次投递，一个失败会带着别的一起重试；会员这边按单号防重，不会多计。
- 合并 v2 时，v2 新增的退券（`StoreOrderSettlementServiceImpl#returnCoupon`）和第三批的 `StoreOrderBenefitReturnConsumer` 做同一件事，
  两边都幂等，但要定留哪一个。
