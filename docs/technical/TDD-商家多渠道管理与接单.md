# Pocket 和 fnb-app 多渠道管理与接单

Pocket 首期已实现，真实 Uber 门店待联调。依据[统一销售渠道接入](../requirements/PRD-统一销售渠道接入.md)、[ADR-042](ADR/ADR-042-统一销售渠道接入与行业来源隔离.md)和[Uber Eats 台湾首接](TDD-多销售渠道与UberEats首接.md)。用户明确客户端为 Pocket 和 fnb-app。当前批次只交付 Pocket，fnb-app 延后。上版 B 端入口撤回。

## §0 验收范围

| PRD | 功能 | 验收 |
|---|---|---|
| AC01、02、15 | 复用当前门店、账号权限、销售渠道和餐饮模块 | 按平台和协议列账号，创建、授权、绑定本店，启停连接和接单策略独立操作 |
| AC07、08 | 接单列表和详情 | 按连接筛选，展示原单菜名、选项、备注、数量及顾客应付与商家应收 |
| AC09、11 | 人工接拒 | 重读版本后确认，拒绝选原因。重复、旧版本、取消、异店、已排队订单不得再次决策 |

## §1 边界

沿用 /biz/x/commerce 和 /biz/store 下的接单策略接口。Pocket 遵循 gateway/biz-noid-aliases.tsv 的固定路径，GET 使用查询参数，POST 在 JSON 请求体中传编号。账号授权属于主体，连接、策略与订单属于当前店。沿用后端属主与门店管理权限。Uber TW 先接餐饮即时配送，授权只打开对应环境的可信链接。排队状态不代表已接单。未获得支付证据的订单由后端保留待处理。原始响应及凭据不存客户端。

合入 main 后沿用 backend-plugins 的装配方式。GET /biz/store/features 和 GET /biz/context 的 businessModules 列出随包交付的行业入口及渠道桥接。这个字段只用于客户端裁剪入口，现有配置开关、服务端授权、功能权益和门店范围继续独立生效。缺少字段的旧服务不开放 F16，原有餐饮、美业页面仍按主线权限处理。

## §2 实施计划

1. 保留前轮服务端补充的连接 channelStoreKey、订单 decisionOperationNo 和冻结菜品、选项、备注字段，旧快照兼容。按前轮独立补丁撤回 B 端和仅服务该入口的扫描器、清单变动。
2. 先测原生客户端的请求路径、权限、订单状态、重复操作、授权链接和金额。实现多平台目录、账号、连接、本店接单策略与订单接口。带当前店头和写请求幂等键。
3. Pocket 接入餐饮外送平台入口，复用 ApiClient、StoreScope 及员工会话。本次不改其他客户端。演示数据隔离，真实模式不回落到演示。
4. 运行 Pocket 餐饮模块测试和 Android 构建，检查界面清单和后端测试结果。只交付本轮增量。

5. 合并主线时验证模块清单与打包范围一致，覆盖缺失桥接、无权益、切店、无属主权限及实际接单请求。保留主线授权恢复流程与签名校验。
6. 在共享契约 BizScope 中将 businessModules 声明为可选字符串数组，兼容未返回模块清单的旧服务。用字段对账测试验证 /biz/context，保持 B 端页面和权限逻辑不变。

## §3 Pocket 入口与交互

餐饮门店 → 餐飲設定 → 外送平台（F16）。使用现有 FNB_KITCHEN 方案入口，另需 food、sales-channel、food-commerce。真实模式检查本机店主身份、登录代次、门店选择和 /biz/context 的 owner、currentStoreNo、perms。过期方案按宿主规则只读。切换员工、店铺或主体后重新创建页面状态。

- 待接單和全部訂單按连接筛选，每页 20 单。全部訂單支持完整外部单号查询。前台列表第一页每 15 秒刷新，进入详情、确认、后台或提交期间暂停。接拒前重新查询原单，版本、连接、金额、修订、平台状态或操作号变化时放弃提交。排队后回全部訂單核对。
- 待核對展示 WAITING_OWNER 通知。核对原始资料后只重试原事件，不能借此跳过授权、映射或支付证据校验。
- 平台管理按后端提供的配送协议和账号展示。Uber Eats 台湾区以门店 UUID 创建账号，由服务端产生授权操作。客户端仅打开对应环境中属于本账号、未过期且包含 state 的 HTTPS 链接。授权后回到原页，检查有效 ORDER 授权，再绑定本店并启用连接。
- 新接单策略仅允许平台代收，手工输入 TWD 单笔上限、未结清总额上限和 180 至 3600 秒占用时间。默认暂停，确认后单独开启。已有策略保留收款方式，启停仅提交 version 和 enabled。暂停连接、暂停本店新订单受理、平台营业状态彼此独立。

## §4 联调边界

演示 APK 通过 Pocket 的 FAKE_BACKEND 提供 Uber Eats 和第二家示例渠道，不会接管真实订单。真实构建需指定已部署销售渠道模块的商家网关，使用 `-PfakeBackend=false -PapiBaseUrl=<商家网关根地址>`。默认脚本里的美业网关没有在本次验证。服务端需提供已核准的 Uber 应用、回调、门店订单管理权限、原始支付证据及有效餐饮映射。未实施远端开关店、菜单发布或履约回传。未连接真机或真实 Uber，未发布。

## §5 验证

2026-12-28，Pocket 仓库 android 目录，JDK 21。餐饮模块 13 个测试类 75 项，应用层选定 5 个测试类 19 项，均无失败、错误或跳过。应用层含 5 条 Robolectric Compose 界面测试。

| AC | 可执行验证 |
|---|---|
| AC01 | ChannelTest.requireOwnerAndStore、exactMinorAndTrustedAuthorization、ChannelScreenTest.newUberAccountRequiresValidStoreUuid |
| AC02 | ChannelTest.demoRunsTwoChannelsAndFullSetup、storePolicyToggleSendsNoFinancialOverrides、ChannelScreenTest.pauseAdmissionPreservesTheOtherChannel |
| AC07 | ChannelTest.requireCurrentOrderGrantAndPreserveEventIdentity、ChannelScreenTest.retryEventIsSeparateFromOrderAcceptance |
| AC08 | ChannelScreenTest.acceptAndRejectAreConfirmedAndIsolated、UberOrdersTest.keepsOriginalItemAndModifierTitlesOutsideTheFinancialHash |
| AC09 | ChannelTest.staleOrDuplicateDecisionNeverPosts、ChannelHttpTest.scopedBearerRetryKeepsKeyAndBlocksChangedSession |
| AC11 | ChannelTest.decisionsNeedCurrentPreparedOrder、UberOrdersTest.cancellationDoesNotProveDenialOrAuthorizeAnotherWrite |
| AC15 | HomeFeatureAccessTest.missingPackageCannotBeOverriddenByCachedStoreRights、ChannelScreenTest.noSessionCannotReadOrders |

```bash
python3 tools/api_catalog.py --check
./gradlew --offline --max-workers=4 --console=plain :feature:dine:testDebugUnitTest :app:testDebugUnitTest --tests '*ChannelScreenTest' --tests '*ApiCatalogCheckTest' --tests '*DineGlueTest' --tests '*HomeFeatureAccessTest' --tests '*AccountSessionsTest' :app:assembleDebug :app:compileReleaseKotlin
```

```text
✓ API 清单与源码一致
BUILD SUCCESSFUL in 22s
784 actionable tasks: 18 executed, 766 up-to-date
feature/dine 13 [75, 0, 0, 0]
app 5 [19, 0, 0, 0]
22 unmatched: []
Verified using v2 scheme (APK Signature Scheme v2): true
```

F16 关联的 22 项请求按方法与路径逐条对照商家控制器，动作名原样匹配。用 MockWebServer 验证真实 ApiClient 发送授权头、固定门店和主体、版本、幂等键、503 重试和会话失效拦截。服务端保留的 9 个 Java 文件与上一轮验证版本一致，该轮 16 个模块 1195 项通过。原工作区撤回 B 端后 vue-tsc 通过。隔离分支复验后端 72 项渠道测试和打包通过，渠道设计四份产物及 347 个界面的清单校验通过。

## §6 交付对账

两个仓库均从 `codex/business-modules-20261228` 建立隔离分支 `codex/pocket-uber-eats-20261228`，基线分别为 ai-shop `39d463c5b8` 和 Pocket `70b5f367`。Pocket 复验 94 项测试、Debug 构建、Release Kotlin 编译及 API 清单均通过。

| 对应步骤 | 从 Pocket 仓库根目录计算的范围 | 文件数 | 新增行 | 删除行 |
|---|---|---:|---:|---:|
| 2 | feature/dine 构建、渠道接口、会话、演示与接口测试 | 6 | 588 | 0 |
| 3 | F16 页面、状态、餐饮子导航、原演示设置移除、应用装配、UI 测试及测试依赖 | 8 | 606 | 39 |
| 4 | 接口目录 JSON、API 清单、F16 页面索引 | 3 | 618 | 17 |

Pocket 合计 17 个文件，新增 1812 行、删除 56 行。步骤 1 在 ai-shop 保留 9 个服务端文件和需求设计文档。连同 Uber Eats 首轮接入，ai-shop 合计 45 个文件，新增 3758 行、删除 56 行。先前 B 端实现、配套基线与脚本已按原始补丁撤回，原有其他工作区变更保留。fnb-app 未动。
