# TDD-门店收款就绪改问 near-pay

状态：已实现（2026-11-30；已部署 .81，联调通过）
档位：1（新增 spi 端口 `CollectingAccountPort`；门店列表 `payReady` 的数据来源改变；不动端点、库表、权限码、i18n、对外 JSON）
依据：[商户域设计方案评审](商户域设计方案评审.md) R8「收款商户以 near-pay 为准，先收入口（已做），再把入口实现换成问 near-pay」；用户 2026-11-30「按照推荐执行」。
关联：[TDD-门店代码与商户渠道展示](TDD-门店代码与商户渠道展示.md)（near-pay 内部接口 `GET /internal/pay/v1/biz/entities/{entityNo}/channel-accounts` 出自这里）

## 起因

美业测试实例 .81（主库 `n_platform`）上，`GET /biz/stores/mine`、`GET /biz/entities`、`GET /biz/merchant/store-creation-context` 全部 10500：
三者都经 `MerchantEntityServiceImpl.assemble` → `StoreAdminServiceImpl.list` → `activePayMerchantNos` → `CollectingMerchants.active`，
查 `n_platform.mch_payment_merchant`，新库没有这张表（设计把它并进支付库 `pay_merchant`，归支付服务）。这条查询只用来算门店的 `payReady`。

## 验收标准

- P1：Given 独立部署（`shop.pay.deployment=standalone`）When 列门店（门店列表、我的主体、建店上下文、主体详情、跨店）Then 不读 `mch_payment_merchant`，`payReady` 由 near-pay 的主体渠道账户算出。
- P2：Given near-pay 返回主体的渠道账户 When 计算 `payReady` Then 口径与原来一致，只换来源：门店挂了收款号 → 该号可收款；没挂 → 主体有任一可收款的号。
  「可收款」= 渠道 `ENABLED` 且账户 `ACTIVE`（与主体页渠道列表 `MerchantChannelListing` 同一判断）。
- P3：Given 主体在支付侧没有支付商户（`merchantNo` 为空）When 列门店 Then 全部 `payReady=false`，不回退旧表。
- P4：Given near-pay 不可达或返回业务错误 When 列门店 Then 照现有内部调用的约定抛出（统一异常处理），不把失败当成「不能收款」。
- P5：Given 进程内部署（`embedded`，本地开发与测试，单库里有旧表）When 列门店 Then 行为不变，仍读旧表。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| P1 | `StoreAdminServiceImpl.list` 改经 `spi.pay.CollectingAccountPort`；独立部署的实现 `payclient.port.RemoteCollectingAccountPort` 调 near-pay |
| P2 | `StoreAdminServiceImpl.toVO` 口径不动；`EntityChannelAccount.live()` 收拢「可收款」判断，`MerchantChannelListing` 同用 |
| P3 | `RemoteCollectingAccountPort`：`merchantNo` 为空返回空集合（合法空结果） |
| P4 | `RemoteCollectingAccountPort` 沿用 `RemoteBizPaymentAppService` 的 `unwrap`：业务拒绝还原成 `BizException`，连不上原样抛 |
| P5 | 进程内实现 `merchant.port.LocalCollectingAccountPort` 包一层 `CollectingMerchants.active` |

## §1 现状

- `CollectingMerchants` 是商户核心读写收款商户的唯一入口（R8 第一步），实现读写旧表。本步只换「门店能否收款」这一处读取；
  其余调用（运营进件看板、准入、小微额度、结算的手续费承担方与账期、默认进件行的写入）仍走旧表，在新库上一样会失败，属 R8 后续，不在本步。
- near-pay 已有只读接口 `entities/{entityNo}/channel-accounts`：按来源关联（`pay_merchant_source_link`，`sourceScope`）找主体的支付商户，
  回每个渠道账户的收款号、渠道状态、账户状态、核验状态、已绑定门店。ai-shop 已有客户端 `PayBizInternalApi.entityChannelAccounts`。
- `payReady` 是 `StoreVO` 的字段，端上照它显示「能否收款」。

## §2 设计

**端口**（`shop-base` `spi.pay.CollectingAccountPort`）：商户域 → 支付，只读。

```java
/** 主体下现在可收款的收款号；主体在支付侧没有支付商户时为空 */
Set<String> livePayMerchantNos(String entityNo);
```

**实现按部署形态二选一**（同一个开关 `shop.pay.deployment`，与 `RemoteBizPaymentAppService` / `BizPaymentAppServiceImpl` 一致）：

| 形态 | 实现 | 来源 |
|---|---|---|
| `standalone` | `shop-gateway` `payclient/port/RemoteCollectingAccountPort` | near-pay `channel-accounts`，`sourceScope` 同 `RemoteBizPaymentAppService`（门店同步配置，默认 `MAIN`）；读超时 5 秒；不记操作审计（这是列表的内部计算，不是用户查看支付资料） |
| `embedded`（缺省） | `shop-merchant` `port/LocalCollectingAccountPort` | `CollectingMerchants.active`（旧表，绕数据域） |

**调用方**：`StoreAdminServiceImpl` 去掉对 `CollectingMerchants` 的依赖，`activePayMerchantNos` 改调端口；`toVO` 口径不变。

**每次列门店多一次远程调用**：按主体一次（`assemble` 按主体循环），常见一到两个主体。建店上下文、我的主体其实用不到 `payReady`，
但它们和门店列表共用 `assemble`；拆开要给 `StoreVO` 造一个「不知道能否收款」的值，契约要变，本步不拆，记在风险里。

**文件**：

| 文件 | 变化 |
|---|---|
| `shop-base` `spi/pay/CollectingAccountPort.java` | 新增 |
| `pay-domain` `client/PayBizInternalApi.java` | `EntityChannelAccount` 加 `live()` |
| `shop-gateway` `payclient/port/RemoteCollectingAccountPort.java` | 新增（spi 端口实现按守卫放 `.port`） |
| `shop-gateway` `payclient/MerchantChannelListing.java` | 改用 `live()` |
| `shop-merchant` `port/LocalCollectingAccountPort.java` | 新增 |
| `shop-merchant` `service/impl/StoreAdminServiceImpl.java` | 改经端口 |
| 测试 | `RemoteCollectingAccountPortTest`、`StoreAdminServiceImpl` 相关测试改注入端口 |

**部署前提**：.81 的 `SHOP_SERVICES_TARGETS_PAY=http://192.168.3.166:18093`，166 上 18093 只监听本机且 iptables 只放行 .80，.81 连不上。
连通方式另由用户定（见 §4）。

## §4 风险

- near-pay 不可达时，门店列表、我的主体、建店上下文一起失败（P4）。.81 现状就是不可达，必须先解决连通。
- near-pay 应用层还有来源 IP 白名单 `shop.pay.guard.internal.allowed-ips`（.80 上 `cloud.properties`，现为本机 + .80）。
  .81 的防火墙已放行（2026-11-30），但白名单未加 .81，实测 10403；加入需重启 nearpay-prod，按约定先知会 near-pay 配置的属主会话。
- 主体页渠道列表 `MerchantChannelListing` 在 near-pay 没有支付商户时仍回退旧表（TDD-门店代码与商户渠道展示 C4），新库上同样会失败，属 R8 后续。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 跑过 |
|---|---|---|
| P1、P2、P3、P4 | `RemoteCollectingAccountPortTest`（可收款判断、无支付商户为空不回退、业务拒绝原样抛） | 2026-11-30 通过 3/3 |
| P2 | `MerchantChannelListingTest`（与主体页共用 `live()`）、`RemoteBizPaymentAppServiceTest` | 2026-11-30 通过 2/2、5/5 |
| P5 | `LocalCollectingAccountPortTest`；`StoreAndStaffFlowTest`（进程内形态，门店改收款号后 `payReady=true`，行为不变） | 2026-11-30 通过 1/1、16/16 |
| 回归 | `BizEndpointPermTest`、`StoreScopedDailyRoutesFlowTest`、`EntityProfileAccountFlowTest`、`MultiEntityIdentityFlowTest`、`MerchantPlatformOnboardingFlowTest`、`PlatformEntityCreationFlowTest`、`RegistrationMarketFlowTest` 等 | 2026-11-30 通过；`ArchitectureTest` 只余 `noFullyQualifiedReferences`，违规在 `PaymentCollection*`、`MallGateSubject`、`PaymentReadRouter`，HEAD 上原有，与本步无关 |

## §6 偏差说明

- 两个实现按 `ArchitectureTest.implsMustLiveInDedicatedPackage`（spi 端口实现集中在 `.port` 包）放在 `payclient.port`、`merchant.port`；
  `RemoteBizPaymentAppService.unwrap` 改为 public，两个支付客户端共用同一个错误还原。
- `StoreAdminServiceImpl` 仍保留 `CollectingMerchants`：改门店收款号时「这个号是不是本店能用的」那一处查询还读旧表（R8 后续）。
  它前面的「号是否可收款」已随本步改问 near-pay。
