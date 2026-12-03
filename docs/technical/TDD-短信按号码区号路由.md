# TDD-短信按号码区号路由

状态：草稿（§2 待用户确认后实现）
关联需求：用户 2026-12-03（经商品订单域转达）：「发送短信验证码和短信没关系，发送短信只根据发送手机的前缀或者根据手机号码判断出的地区有关系，根据不同的号码区号，调用不同的渠道」
相关：[TDD-短信按号段走模拟通道](TDD-短信按号段走模拟通道.md)（`shop.sms.mock-prefixes`，本次不动）
创建：2026-12-03

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 能不能发短信（含验证码）只看号码区号或由号码判断出的地区，与「市场」无关 | `SmsAdmissionPort` 新实现：只查路由表；不再调 `MarketPort` / 市场策略 |
| AC2 | 不同区号走不同渠道（例：+886 三竹、+86 阿里） | 配置 `shop.sms.routes` + 路由网关 `RoutingSmsGateway`（所有短信，不只验证码） |
| AC3 | 没配的区号明确拒发 | 路由不到 → `SMS_VERIFICATION_DISABLED`（10515），并在验证码发送前就拒，不扣次数 |
| AC4 | 运营端「市场手机号策略」页与 `validateContact` 一并收口 | §2.4 |

Given 号码 `0912345678`（台湾本地写法）When 发验证码 Then 规范成 `+886912345678`，走三竹。
Given 号码 `13800138000` When 发验证码 Then 规范成 `+8613800138000`，走阿里（与实例市场是 TW 无关，修掉现在的 10515）。
Given 号码 `+6591234567` 且路由表没有 `+65` When 发验证码 Then 10515，不调用任何渠道。

孤立项：无。

## §1 现状与影响面

- **准入**：`OtpChannelPortImpl` → `SmsAdmissionPortImpl` → `MarketPhonePolicyServiceImpl.requireSmsEnabled(phone)`：
  按 `shop.sms.calling-prefixes`（`CN=+86,TW=+886,…`）把号码对到市场 → `MarketPort.find(market)`（市场是否启用）→
  系统设置 `platform.market-phone-policy.<市场>`（`smsVerificationEnabled`）→ `shop.sms.channel-ready-markets`（默认 `CN`）。
  `MarketPort` 唯一实现原在内嵌支付（读 `sys_market`），支付清理后换成固定台湾的 `TaiwanMarketPort`，+86 号码因此 10515。
- **渠道**：shop-notify 的 `AliSmsGateway` / `MitakeSmsGateway` / `StubSmsGateway` 各是一个 `smsGateway` bean，按 `shop.sms.stub` 与 `shop.sms.provider` 三选一；`NotifyLoggingSmsPort`（`@Primary`）包在外面记日志。不按区号分流。
- **同一服务的其他用法**（不是短信）：
  - `validateContact(market, phone)`：运营端商户入驻（`OpsMerchantApplyController`）、自营开店（`SelfOperatedServiceImpl`）校验联系人手机号格式；
  - `instancePolicy().market()`：`BizEntityRecognitionController`、`OpsOnboardingDocumentController` 只在实例市场是 TW 时开放台湾证照识别；`AdmissionManagementServiceImpl`、`OpsMerchantApplyController` 取实例市场；
  - `policy(market).marketEnabled()`：`OpsServiceImpl` 审核开店申请时判断市场是否启用。
- **临时修法**：支付清理分支 `c87c97b21`（V734 给 TW 开短信、`channel-ready-markets` 默认 `CN,TW`），本方案落地后由该分支撤掉，设计不迁就它。
- **不受影响**：测试号段 `shop.sms.mock-prefixes`、运营端「测试手机号」、统一验证码白名单、`shop.sms.stub` 总开关、各渠道自己的凭证配置。

## §2 方案

### 2.1 契约变更

**配置项**
- 新增 `shop.sms.routes`（env `SHOP_SMS_ROUTES`）：`区号=渠道`，逗号分隔，最长前缀优先。渠道取值 `mitake` / `ali` / `stub`。
  例：`+886=mitake,+86=ali`。**不配或为空 = 所有区号拒发**（明确，不猜）。启动校验：区号须 `+` 加 1–4 位数字；渠道须是已知名字；配了的真实渠道（`mitake` / `ali`）缺凭证时启动失败。
- `shop.sms.stub=true`（开发、测试默认）仍是总开关：所有路由到的渠道都换成模拟网关，路由表照常决定能不能发。
- 废弃：`shop.sms.provider`、`shop.sms.calling-prefixes`、`shop.sms.channel-ready-markets`。读到旧键时启动日志警告一次，不再生效。
- 部署值：166 / 81 `SHOP_SMS_ROUTES=+886=mitake`（现在只有三竹的凭证）；要开大陆号码时加 `,+86=ali` 并配阿里凭证。

**行为**
- 所有短信（验证码、支付成功、售后申请、发货通知）都按收件号码路由，不只验证码。
- 号码规范化：台湾本地 `09xxxxxxxx` → `+8869xxxxxxxx`；大陆 11 位 `1[3-9]…` → `+86…`；已带 `+` 的原样；其余视为认不出 → 拒发。
- 错误码：沿用 `SMS_VERIFICATION_DISABLED`（10515），文案不变。

**端点**：运营端 `/ops/market-phone-policies` 的写接口下线（见 2.4）；新增只读 `GET /ops/sms/routes`。
**库表 / 权限码 / i18n**：无新增。系统设置 `platform.market-phone-policy.*` 不再读取（数据留着，不删）。

### 2.2 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base/.../common/PhoneRegions.java` | 号码规范成 E.164、按前缀取区号；纯函数，`Phones` 复用它 |
| 新增 | `shop-base/.../spi/notify/SmsRoutes.java` | 解析 `shop.sms.routes`；`Optional<String> channelOf(phone)` |
| 新增 | `shop-notify/.../port/RoutingSmsGateway.java` | `smsGateway` bean：按 `SmsRoutes` 选渠道转发；路由不到抛 `SmsException("sms_route_missing", false)` |
| 修改 | `AliSmsGateway`、`MitakeSmsGateway`、`StubSmsGateway` | 去掉 `smsGateway` 名与 `provider` 条件，改成按渠道名注册（`sms.ali` / `sms.mitake` / `sms.stub`），各自只在被路由到时要求凭证 |
| 修改 | `shop-core/.../platform/port/SmsAdmissionPortImpl.java` | 只问 `SmsRoutes`：路由不到 → 10515。不再依赖 `MarketPhonePolicyService` |
| 修改 | `MarketPhonePolicyService(Impl)` | 删 `requireSmsEnabled`、`save`、短信相关字段；剩下的见 2.4 |
| 修改 | `PlatformChannelCredentials.smsProvider()` | 健康页按路由表列出用到的每个渠道及其凭证状态 |
| 修改 | `ops-web/app/system/market-phone-policy-card.tsx`（系统设置页里的「市场手机号策略」卡片）及其测试 | 改为只读「短信路由」卡片：区号 → 渠道 → 凭证是否就绪 |
| 测试 | `PhoneRegionsTest`、`SmsRoutesTest`、`RoutingSmsGatewayTest`、`OtpSmsAdmissionFlowTest` | 见 §5 |

### 2.3 关键接口

```java
// shop-base
PhoneRegions.e164("0912345678")          // Optional["+886912345678"]
SmsRoutes routes = SmsRoutes.parse("+886=mitake,+86=ali");
routes.channelOf("13800138000")          // Optional["ali"]
routes.channelOf("+6591234567")          // Optional.empty() → 拒发
```

### 2.4 运营端页面与 `validateContact` 怎么收（请确认）

| 现有 | 建议 | 理由 |
|---|---|---|
| 「市场手机号策略」页的「短信验证码开关」 | **删**，改成只读「短信路由」页 | 能不能发只看路由表；一个和路由表并存的开关会再次出现「表说能发、开关说不能」 |
| 同页的「只登记不校验（recordOnly）」 | **删**：联系人号码一律按号码自身的区号校验格式；认不出区号的按国际格式（`+` 加 3–20 位数字）收 | 这是格式校验，本来就不该挂在市场上 |
| `validateContact(market, phone)`（入驻、自营开店） | 改成 `validateContact(phone)`，按 `PhoneRegions` 校验，不查 `MarketPort` | 同上；也去掉对固定台湾 `MarketPort` 的依赖 |
| `instancePolicy().market() == "TW"`（证照识别两个控制器、入驻取实例市场） | 改读配置 `shop.merchant.default-market`（已存在），不经 `MarketPort` | 这是「这台实例服务哪个市场」，不是短信；保留语义，换掉数据来源 |
| `OpsServiceImpl` 审核时 `policy(market).marketEnabled()` | **不动** | 市场是否启用是开店准入，与短信无关；仍走 `MarketPort` |

## §5 对账三 · 实现 → 需求（实现后填）

| AC | 测试 |
|---|---|
| AC1 | `OtpSmsAdmissionFlowTest#cnNumberIsAdmittedRegardlessOfInstanceMarket`、`#admissionNeverTouchesMarketPort` |
| AC2 | `RoutingSmsGatewayTest#routesByLongestPrefix`、`#allMessageKindsAreRouted` |
| AC3 | `RoutingSmsGatewayTest#unroutedNumberIsRejectedWithoutCallingAnyChannel`、`OtpSmsAdmissionFlowTest#unroutedNumberIsRejectedBeforeQuota` |
| AC4 | `PhoneRegionsTest`、`ContactValidationTest#validatesByNumberRegion` |
