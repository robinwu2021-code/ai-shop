# TDD-顾客端预约按门店时区

状态：已实现（未部署）
档位：1（接口返回加一个可选字段、加词条；端点、库表、权限码、配置项都不动）
关联：[TDD-线下支付与预约排期](./TDD-线下支付与预约排期.md)、[TDD-汇总切日不随时区变](./TDD-汇总切日不随时区变.md) §2.1
创建：2026-12-26 · 最后更新：2026-12-26

用户口径：「按门店时区：各端都按门店所在市场的时间显示，出国查看也一致。」「接口补门店时区，顾客端按门店时间预约；渠道先不动，不部署。」

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 手机在纽约，门店在台北或迪拜，确认订单选 9 点，提交的时刻在门店当地就是 9 点，已选时间也显示 09:00 | `hoursAhead` + `order-confirm` |
| AC2 | 商品详情选某天 09:00，带到确认订单的时刻在门店当地就是那天 09:00 | `goods` |
| AC3 | 「今天」和已过时段按门店时区判断，跨日也对 | 同上两处 |
| AC4 | 订单列表、订单详情里的预约时间按这一单门店的时区显示 | `appointmentTime` |
| AC5 | 拿不到门店时区时不能选时段、不能提交，并说明原因、可以重试；不按手机时区猜 | `order-confirm`、`goods` |
| AC6 | 一次结算有多家店：时区相同就用它；不同就不能提交，提示分开下单 | `commonOffset` |
| AC7 | 商品详情、试算、订单的门店信息带 `timeZone`，与 `/biz/stores/mine` 同一来源、同一含义 | `GoodsVO.StoreBriefVO`、`OrderVO.StoreBrief` |

孤立项：无。

## §1 现状与影响面

- `order-confirm` 用 `new Date()` + `setHours` 按手机时区生成时段，再按「App 市场」显示；`goods` 用 `new Date("…T09:00:00")` 按手机时区换算。手机不在 +8 时，选 9 点提交成别的钟点。
- 后端 `appointmentAt` 是毫秒时间戳，本身没错。
- 可直接复用：`packages/core/src/datetime.ts` 的 `offsetOfZone`、`timeOnDayAt`、`timestampOf`、`dateTimeAt`；`c-app/src/shared/stored-value-time.ts` 的按时区显示；后端 `StoreCalendars`（主体 → 市场 → 时区）。
- 三个返回里本来就有门店（`store.storeNo` / `storeName`），时区加在那里，一组一家店，不新开接口。
- 不受影响：下单校验、落库、`appointmentAt` 的含义；商家端；Pocket（不调 `/mp/**`，共用的 `OrderVO` 只多一个可空字段，它的解析忽略未知字段）。

## §2 方案

### 契约变更

- 返回字段（都是新增、可空）：
  - `GET /mp/goods/{goodsNo}` → `store.timeZone`（列表不给，恒空）
  - `POST /mp/order/preview` → `subOrders[].store.timeZone`
  - `GET /mp/order`、`GET /mp/order/{orderNo}` → `store.timeZone`；用主单号打开时在 `subOrders[].store.timeZone`
- 含义：门店所属主体的市场在 `sys_market` 里的时区名，如 `Asia/Taipei`。主体没有市场、或市场查不到时为空，**不用平台业务时区顶替**，与 `/biz/stores/mine` 一致。
- 词条：`confirm.whyNoStoreTime`、`confirm.whyStoreTimeMixed`、`goods.whyNoStoreTime`，三语。
- 端点、库表、权限码、配置项：不动。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-core/…/trade/support/StoreCalendars.java` | 加 `timeZoneOf(entityNo)`，没有给 null |
| 修改 | `backend/shop-core/…/trade/dto/OrderVO.java`、`…/product/dto/GoodsVO.java` | 门店信息加 `timeZone`，保留两参构造 |
| 修改 | `…/trade/service/impl/OrderServiceImpl.java` | 试算、详情、列表填上；列表按主体去重查，不逐单查 |
| 修改 | `…/product/service/impl/GoodsServiceImpl.java` | 买家详情填上 |
| 修改 | `packages/core/src/datetime.ts` | `hoursAhead`（接下来几天的整点）、`commonOffset`（几家店共同的偏移） |
| 修改 | `packages/shared/src/types/{trade,product}.ts` | 类型 |
| 新增 | `c-app/src/shared/appointment-time.ts` | 预约时间的显示：按时区名；没有时区时标注偏移 |
| 修改 | `c-app/src/pages/{order-confirm,goods,order,orders}/index.vue` | 用上面几个函数 |
| 修改 | c-app mock 与 `packages/shared/src/mock/db.ts` | mock 门店带时区 |

### 行为约定

1. **多家店用哪家的时区。** 一次结算只提交一个 `appointmentAt`，写到每张子单上。所有门店偏移相同就用它（台北与上海同为 +8，算相同）；不同时，同一个时刻不可能在两家店都是 9 点，所以不让提交，提示分开下单。不取第一家：那样另一家会静默拿到错的钟点。
2. **没有时区。** 旧后端不带字段、试算失败、时区名不认识，三种都算「没有」：不列时段，不能提交，卡片上说明原因，点一下重新试算。从商品详情带过来的时刻留着，拿到时区后照常显示。**因此上线顺序必须是先后端、后小程序**，反过来预约单会暂时下不了。
3. **小程序没有 Intl。** 时区名经 `offsetOfZone` 换成固定偏移，表里是 `sys_market` 现有的市场（中国、台湾、香港、新加坡、阿联酋、沙特），全年不变。
4. **夏令时地区。** 现在没有。将来开这类市场时 `offsetOfZone` 给 null，按第 2 条处理：暂时不能预约，而不是差一小时。要支持得先给公共件加带时区数据的换算。
5. **已有订单没有时区。** 只影响显示：按 App 市场显示并标注偏移，如 `2027-01-01 09:00 (UTC+08:00)`，时刻不会被误读。
6. **`appointmentSlotNo` 新路。** 时刻由后端按时段给，提交不受时区影响，只需显示按门店时区；订单列表与详情这次已一起改。但顾客端目前没有接这条路（见 §8）。
7. **可选日期范围。** 确认订单是门店时区的今天起 `appointmentWindowDays` 天；商品详情用后端给的日期，按门店时区去掉已过的时段与日期。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `c-app/tests/appointment-store-time.test.ts`「确认订单」台北、迪拜两例；`packages/core/tests/datetime.test.ts`「预约时段按门店时区」 |
| AC2 | 同上「商品详情」台北、迪拜两例 |
| AC3 | 「从门店的今天开始」「已过的日期与时段按门店时区去掉」；`hoursAhead` 正好到点的边界 |
| AC4 | 「订单里的预约时间」：子单、主单号打开的单店单、列表、没有时区标注偏移 |
| AC5 | 确认订单：旧后端没给、不认识的时区、试算失败；商品详情：没有门店时区 |
| AC6 | 「两家店时区相同照常；不同就不能提交」；`commonOffset` |
| AC7 | `StoreCalendarsTest`、`GoodsDetailStoreNameTest`（含主体没有市场给空）、`StoreSplitOrderFlowTest`（试算、支付页、详情、列表） |

前端用例都把手机时区固定为纽约（`TZ=America/New_York`）。另用无头 Chrome 模拟纽约时区走过 mock 页面：
商品详情 → 确认订单 → 改选 → 提交 → 订单详情，门店分别是上海与迪拜，选 9 点存下的都是门店当地 9 点。
没有在微信开发者工具或真机上看过，只验证了小程序能构建。

## §6 偏差与对账二

改动文件与 §2 模块设计一致，另有三类跟随改动：

- 生成物：`docs/api/`（B 端、C 端规格与详情）、`glossary.json`、`中英文对照-词条.md`、`ui-lib.json`、`docs/technical/README.md`。
- `packages/shared/tests/ops-ui-discipline.test.ts`：按设备时区取时间的登记数改小（商品详情 5 → 4，确认订单 4 → 2），剩下的是别的时间。
- 测试夹具 `OnlineCheckout.java`：补 `storeCalendars`。

## §8 发现但没改

第 1–3 条已由 [TDD-顾客端按门店时段预约](./TDD-顾客端按门店时段预约.md) 处理。

1. 后端商品详情从不下发 `slots`，商品详情又要求先选时段，所以接真后端时预约类商品在详情页既不能立即购买也不能加购；从列表页加进购物车的，可以在确认订单里选时段。
2. 顾客端没有接 `appointmentSlotNo`。门店一旦开了排期时段，顾客端只传 `appointmentAt` 的单会被拒（`APPOINTMENT_SLOT_UNAVAILABLE`）。
3. 确认订单的时段弹层只列前 12 档，约两天半，不是 `appointmentWindowDays` 的 7 天。原来就这样。
4. 未登录时试算失败，拿不到时区，要登录后才能选时段。
5. 其他顾客端时间仍按 App 市场显示：下单时间与时间线、券有效期、集单截单、「xx 前可取消」、物流轨迹。
