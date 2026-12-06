# TDD · 台湾 P0 M3：进件状态聚合与旧入口只读（ai-shop 后端侧，S5a/S4a/S4b/A3）

状态：已实现（2026-12-06） · 档位：2（新端点 `GET/POST /biz/entity/onboarding-status[/refresh]`；配置项 `shop.merchant.legacy-apply.read-only`；旧写口改返回 `CLIENT_UPGRADE_REQUIRED` / `CONFLICT`；`EntityVO.review` 语义收窄；送审 `storeNo` 前置必填、`channels` ≤3）

依据（pocket 仓库 `docs/`）：P0 开发文档 §3 S4a/S4b/S4c/S5a、§6.2；接口契约 v4 K4；剩余任务清单 §4；near-pay 实际接口清单（共享笔记 `nearpay-M2-api.md`）。无迁移（V741 未用）。

## §0 需求与落点

| 任务 | 落点 | 验收 |
| --- | --- | --- |
| S5a 旧入驻审核只读 | `BizMerchantOnboardingController.submit`；`OpsPlatformController.acceptApply/auditApply`；`EntityVO.withProfile` | App 送审回 10426（`LEGACY_ONBOARDING_READ_ONLY`），不写 `mch_entity_apply`；运营受理/审核回 10409（`LEGACY_APPLY_READ_ONLY`），队列与检索照常；`review` 不被 `platformReview` 覆盖 |
| S5a × T18 | `StoreOperationalReviewService.submitCreated` → `activatePaid` | 建店送审的待开通门店仍由方案单开通，不经 `mch_entity_apply`、不要求主体已审 |
| S4a 进件状态聚合 | `BizOnboardingStatusController`、`OnboardingStatusAssembler`、`PayStoreOnboardingApi.storeChannelStatus/refreshStoreChannelStatus` | K4 形状；`appState` 按契约表；`canReceiveMoney` = 渠道 `ACTIVE` ∧ 门店 ACTIVE；回查限流 → `TOO_MANY_REQUESTS` + `REFRESH_THROTTLED`/`retryAfterSeconds` |
| S4b 旧收款进件只读 | `BizMerchantController.submitPayment/openStorePayment/refreshPayment` | 越权仍 403；放行后 10426（`LEGACY_PAYMENT_ONBOARDING_READ_ONLY`），不进 `MerchantPaymentService`、不写 `mch_payment_merchant`；每次拒绝记一行调用量日志 |
| A3 对齐 near-pay 实际接口 | `BizEntityProfileController`、`EntityProfileRemoteCalls` | 照片三口与 relink-check 一致无改；送审/追加渠道缺 `storeNo` → 10400 `field=storeNo`；`channels` ≤3；400 仅带原因头时透传 `reason` |

## §1 方案要点

- **S5a 只读开关**：运营两个写口受 `shop.merchant.legacy-apply.read-only` 控制，`application.yml` 缺省 `true`。约 70 个场景用例以 `/ops/merchant/apply/{no}/audit` 作建店脚手架，`application-test.yml` / `application-e2e.yml` 设 `false` 保留写口；S5a 用例在测试里按生产缺省打开验证。App 侧 `/biz/merchant/onboarding` 无条件只读（只有它自己的用例在用）。`OpsService` 内的审核逻辑保留，供历史申请回放与旧用例。
- **T18 核对**：`activatePaid` 只看门店 `PENDING_OPEN`+`PENDING` 与下单时间，不读主体状态与 `mch_entity_apply`；`submitCreated` 也不经入驻审核。S5a 不影响方案单开通（`MerchantPlatformOnboardingFlowTest.planOrderStillOpensSubmittedStoreWithoutLegacyApply`）。
- **S4a 合成**：`profile-draft` 视图给 `entity.*`（`review` ← `platformReview`，缺省 `NONE`）与 `profileVersion`；S4c `store-channel-status` 给 `channels[]`；门店营业态给 `planActive`（新店由方案单开通，门店 ACTIVE 即方案生效）。只拷契约键，列表键缺省空列表。门店须是所选门店（`X-Store-No`）且属该主体，主体须是我能进的（`MerchantEntityService.detail`）。
- **S4b 调用量**：gateway 无 Micrometer，按固定格式日志 `legacy_payment_onboarding_write_rejected endpoint=submit|store|refresh`（logger `ai.neargo.shop.legacy.payment-onboarding`）统计，读口 `GET /biz/merchant/payment` 保留到 P6 上线两个版本后。

## §2 实施（已完成，每任务一提交）

`e9db2b65a` S5a · `5df128a8a` S4a · `c094a423e` S5a 只读开关 · `6fe72df57` S4b · `0a7e37a34` A3 · `fd9396a5d` R2 · `e5449c4ca` R5 · `eb455bb22` R4（n_platform 迁移 V4→V5）。（rebase 到 v2 后提交号会变。）

## §5 验证（MySQL，`SHOP_TEST_DB=mysql`）

新增/改：`OnboardingStatusAssemblerTest`(3)、`BizOnboardingStatusControllerTest`(4)、`MerchantPlatformOnboardingFlowTest`(2，旧用例换成只读 + T18 开通)、`OnBehalfMerchantFlowTest`(+1 只读，审核用例改走服务)、`MerchantEntryApprovalFlowTest`、`StoreRelinkPrecheckFlowTest`（在审申请改直造）、`EntityProfileAccountFlowTest`（review 不覆盖、storeNo 必填）、`EntityProfileRemoteCallsTest`(+1)、`PayChannelUnavailableFlowTest`（旧提交只读）、`BizFoundationAccessMysqlTest`（放行后 10426）、`BizEndpointPermTest`。

既有失败（与本次无关）：`ArchitectureTest` 2 项、`PlatformSchemaGapTest`、`StoreRelinkPrecheckFlowTest.cleanSnapshot…`、`BizFoundationAccessMysqlTest`、`CommerceMerchantScopeFlowTest`（上下文缺 `CollectingAccountPort` / `MerchantReviewRatingQuery`，起不来）；`OpsMerchantChainFlowTest`(3，404)、`IssuerConfigurationHttpFlowTest`(1，403) —— 均在 0285d5632 上复现。

回归（商户/主体/进件/申请/渠道/换主体/建店/照片/配置/权限/架构等 430 个用例）：除上列既有失败外全部通过。

## §6 与开发文档 / 契约的差异

1. S5a 运营写口靠配置开关只读（缺省 true），不是删除；测试与 E2E 世界关掉。
2. R5 已把其余写口一并只读，同一开关（`LegacyApplyGuard`）：`POST /biz/merchant/apply` → 10426，`POST /mp/merchant/apply`、`/mp/merchant/apply/{applyNo}`、`/ops/merchants/apply-on-behalf` → 10409，`reason=LEGACY_APPLY_READ_ONLY`。
3. 只读错误码用现有数字码：App 侧 10426 `CLIENT_UPGRADE_REQUIRED`（`data.reason`），运营侧 10409 `CONFLICT`；未新增「請更新 App 後申請收款」专用文案，沿用通用升级文案。
4. R2 已按 near-pay 实际 S4c（接口清单 §6、契约 v5 K4）对齐：渠道行透传 `state/appState/onboardingNo/accountState/bound/blockedBy/reasonText/lastError/retryAfter/apiOnboarding`，`accountNoMasked`→`merchantNoMasked`；`canReceiveMoney` = near-pay `canReceiveMoney` ∧ 门店 ACTIVE；`timeline/nextAction/reasonCode/渠道级 supplementFields/submittedAt` 为 null。回查读 `{status, refresh[]}`，可查渠道（非 `SKIPPED`）全 `THROTTLED` 才回 `REFRESH_THROTTLED` + 最小 `retryAfterSeconds`；refresh 另收不带后缀的 `POST /biz/entity/onboarding-status`（v5 写法），`requestNo` ≤48。
5. `MerchantChannelListing` 未改：主体级渠道列表来自 `EntityChannelAccount`，near-pay 没给账户激活进度与按店绑定，无法细分 `PENDING_CREDENTIAL` / `PENDING_BIND`；按店细分只在 K4 新接口里有。
6. `planActive` 取门店 ACTIVE，不另查订阅。
7. S4b 调用量用日志，不是指标。
8. A3：`channels`、`channelMaterials` 由 ≤16 收到 ≤3（随 near-pay）；`storeNo` 在送审/追加渠道由可选改为 ai-shop 前置必填（M2 差异 4 作废）。
