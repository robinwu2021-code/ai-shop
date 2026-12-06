# TDD · 台湾 P0 M2：进件送审（ai-shop 后端侧，S5b/S5c/S6a/S6b/S7b/S9b）

状态：已实现（2026-12-06） · 档位：2（新端点 `/biz/pay/v2/channel-catalog`、`/biz/store/photos`、`/biz/store/photo/preview`；请求字段 `storeNo`/`storePhotos`；库列 `mch_entity.pay_merchant_no`；预检原因码 `STORE_HAS_CHANNELS`/`CHANNEL_STATE_UNKNOWN`）

依据（pocket 仓库 `docs/`）：P0 开发文档 §3 S5b–S9b、§6.2、§7；接口契约 v4 K1、K3；技术方案 v3 §3.10。
near-pay 对应部分在其分支 `claude/tw-p0-m1-75059c`，接口以契约为准。

## §0 需求与落点

| 任务 | 落点 | 验收 |
| --- | --- | --- |
| S5b 建支付商户只留一处 | `PayServiceApplicationService.existing`；`PayServiceApplicationServiceImpl.apply`、`BizPayServiceController.apply` 先查 | 主体已有 near-pay 商户 → 原样返回、不送申请、不冻结版本；查询不可达 → 依赖不可用 |
| S5c 商户号落库与驳回/补件回写 | `n_platform/V5__mch_entity_pay_merchant_no.sql`；`EntityRegistrationProjection.reviewed/recordMerchant`；`EntityRegistrationProjectionCoordinator` | `REJECTED`/`SUPPLEMENT_REQUIRED` → `pay_onboarding_state=REJECTED/NEED_MORE`（只改仍在等这次提交的）；`merchantNo` → `pay_merchant_no`，一对一，异号冲突不覆盖 |
| S6a 读目录（ai-shop 处） | `BizEntityProfileController.Command` | 去掉 `NEWEBPAY|LINEPAY|JKOPAY`，只限 `[A-Z0-9_]{1,32}`、≤16 个，目录外由 near-pay 拒 |
| S6b App 读渠道目录 | `BizChannelCatalogController`、`PayStoreOnboardingApi.channelCatalog` | `GET /biz/pay/v2/channel-catalog?market&legalForm` 转发 `/internal/pay/v2/channel-catalog`；`MARKET_UNSUPPORTED`/`INVALID_LEGAL_FORM`；去 rate/fee 键 |
| S7b 门店照片 | `BizStorePhotoController`、`PayStoreOnboardingApi` 三个照片方法；`Command.storeNo/storePhotos` | 只认所选门店；jpeg/png、≤5MB、读后清零；`previewUrl` 同源代理、no-store；送审带的门店须属该主体 |
| S9b 门店换主体 | `PaySourceLinkApi.StoreRelinkCheck.channelBound/onboardingInFlight`、`StoreRelinkPrecheck` | 有绑定或在途进件 → `STORE_HAS_CHANNELS`；near-pay 未报 → `CHANNEL_STATE_UNKNOWN` |

## §1 方案要点

- **`mch_entity` 迁移目录：`db/n_platform`，不是 `db/migration`。** `MchEntityMapper extends PlatformTableMapper`，经 `ModuleMapperScanConfig` 绑平台库会话工厂（n_platform）；应用默认 Flyway 位置 `db/migration` 是已停用的旧主库（application.yml「旧库配置已删除」）。n_platform 迁移序列在 `shop-app/src/main/resources/db/n_platform`（V1、V2 在测试资源，V3 在 main），故新增迁移，按 V3 同样手工在 n_platform 执行。**编号为 V5**：原用 V4，与 origin/v2-1 的 `V4__store_end_grant_revision` 撞号，R4（2026-12-06）改为 V5；执行顺序在其 V4 之后，两者互不依赖。V741 未使用；V742/V743 留给 ops-web 会话。
- `pay_merchant_no` 与已有 `pay_onboarding_state` 等支付副本列同一做法：只经 JDBC 读写，不进 `MchEntity`（`PlatformSchemaGapTest` 只认设计 DDL 的建表列，加实体字段会让差异清单变长）。
- S9b 执行仍以 near-pay `store-claims/prepare` 的预留为准：near-pay 拒（400/403/409）即 `PAY_REJECTED` 中止；有绑定时的拒绝与换主体后补绑（S7d）在 near-pay 侧。

## §2 实施（已完成，每任务一提交）

`e368a15e0` S5b · `28256a07a` S5c · `6e8f0b4a5` S6a · `cf7a09a66` S6b · `784e2ca5a` S7b · `bf7ddcb8c` S9b。

## §5 验证（MySQL，`SHOP_TEST_DB=mysql`）

通过：`PayServiceApplicationServiceTest`(10，含 S5b 2 个新用例；顺带补了测试表缺的营业态列)、`OpsPayServiceControllerTest`(5)、`EntityProfileAccountFlowTest`(17，含 S5c、S6a、S7b 新/改用例)、`EntityRegistrationProjectionTimerWiringTest`(4)、`BizChannelCatalogControllerTest`(3)、`BizStorePhotoControllerTest`(3)、`BizEndpointPermTest`(12)、`BizEntityRecognitionControllerTest`(7)、`StoreRelinkChannelPrecheckTest`(3)、`PlatformTableAccessTest`、M1 的 `MallSetupStoreReadinessTest`/`ShopMallRecoveryJobTest`/`StoreOpeningContactTest`。

既有失败（与本次无关，HEAD 上同样失败）：`ArchitectureTest` 2 项（FoodReportConfiguration / LegacyCouponSourceFenceServiceImpl 全限定名、marketing→promotion 依赖）；`PlatformSchemaGapTest`（`mch_store` 营业态 5 列）；`StoreRelinkPrecheckFlowTest.cleanSnapshot…`（本地策略不再报 `INVENTORY_HISTORY_UNKNOWN`）。

## §6 与开发文档 / 契约的差异

1. S5c 迁移放 `db/n_platform/V5`（R4 由 V4 让号），不是文档写的 `FW/V740`；`MchEntity` 不加字段（见 §1）。
2. S5b 主体还没有商户时，两个旧 `apply` 仍照旧送申请（兼容旧 App，直到 M3 S4b 旧入口只读）；同一主体在 near-pay 按来源映射只有一个商户。
3. 契约里的字符串错误码（`MARKET_UNSUPPORTED`、`INVALID_LEGAL_FORM`）以 `code=10400` + `data.reason` 返回（本仓库 code 为数字）；照片校验同样 `reason=SIZE/TYPE`。
4. `storeNo` 在 ai-shop 对 `review-submissions`/`channel-requests` 仍是可选，必填由 near-pay 校验（避免旧 App 在 Pocket P5 前被挡）；ai-shop 只校验门店属该主体。
5. 照片预览代理多一个可选 `storeNo` 参数（默认所选门店）；near-pay 照片内容口暂定 `GET /internal/pay/v2/store-photos/content?sourceScope&storeNo&photoNo`，需与 near-pay S7b 对齐。
6. S9b 需要 near-pay `relink-check` 响应新增 `channelBound`、`onboardingInFlight` 两个布尔字段；未上线前预检一律 `CHANNEL_STATE_UNKNOWN`（换主体本就受 `shop.merchant.store-claim.enabled` 控制）。
