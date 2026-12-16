# ai-shop 与 platstore 门店商城对接方案

2026-12-03 · v2-1 分支实现；2026-12-14 移植到 main，见 §2.3。首批交易采用已有线下核款路线。两种模式指同一套门店采购体验的两种后端执行方式。§2.1 保留设计时的工作分解，§2.2 列出对应的实际类、调用关系和交付文件。

## §0 需求、现状与边界

| PRD 验收项 | 设计位置 | 验收证据 |
|---|---|---|
| AC1、AC7 | §1、§4 | 同一测试店切换前后请求轨迹、原单回放、任务归属 |
| AC2、AC3 | §3 步骤 1–3 | 两模式契约对比、报价及原单快照 |
| AC4 | §3 步骤 4–5 | 待审单、审批记录、到账流水 |
| AC5、AC6 | §3 步骤 6–8 | 权益来源、排期、实际准入、物流及退款记录 |

ai-shop 的 B App 已通过 MallApi 走店铺商品、订阅版本、报价、下单、转账凭证及申报接口。网关另有行业 Plan、功能矩阵、门店权益与端会话。运营已有 claims、order drawer 和退款处理，后端核款入口支持审批闸门。门店商业权益与消费者卡券、主体额度属不同模型。

相邻 platstore 工程从 ai-shop commerce 提取。其独立服务设计记录了运营目录 UAT；独立进程源码的签名查单要求 OPERATOR、门店、主体及读取权限，返回报表行。商户原单详情还需要组件、付款和履约信息。starter 内存在交易控制器，只能证明有可迁移实现。相邻 ai-shop-platstore-ops 工作区已有运营目录与预览页面工作，实施前应逐项比对可复用改动和真实适配器。

## §1 开关与统一调用接口

服务端配置 `shop.commerce.mall.provider=embedded|platstore`，缺省 embedded；沿用 commerce.enabled、商城/收款/退款功能开关。总开关关闭时继续使用已有关闭语义。provider 表示目标执行方；有历史交易的门店经 §4 交接后生效。试点采用受控门店覆盖，优先于环境默认值。例如新店 S001 可设 `shop.commerce.mall.store-providers[S001]=platstore`。门店一旦建立归属，切换使用 §7 的交接命令。单店交接记录操作者、门店、epoch 和变更时间；环境默认值随部署配置管理。非法值拒绝加载，远端不可用返回可重试状态。

公共 HTTP 继续由 ai-shop 承接；在服务端入口按业务能力选择实现，保留现有 DTO、错误码、分页、金额结构及业务幂等键。内部复用 StorefrontFacade、MallFacade、OfflinePurchaseFacade 等契约，补齐远程客户端和宿主适配。下表 B = /biz/stores/{storeNo}，O = /ops/biz-mall/offline。路径均相对于对应前缀。

| 调用者与能力 | 对客户端的主要契约 | 双模式实现要求 |
|---|---|---|
| App 比较与选购 | GET /biz/business-types/{typeCode}/plans、同级 feature-matrix；GET B/context、B/mall/products | 网关组合宿主门店与所选商城的已发布目录；可售性、币种、SKU 版本与实际报价一致 |
| App 报价与下单 | POST B/mall/offline/quotes、upgrade-quotes（同前缀）；POST B/mall/orders | 两适配器接收相同报价行和成交参数；远程按签名商户上下文执行 |
| App 查单与付款 | GET B/mall/orders、B/mall/orders/{orderNo}；B/mall/offline/orders/{orderNo} 下 instructions、evidence、evidence/content、claims | 详情含资金、组件、权益来源和物流；凭证走私有媒体授权；保留原始二进制上传 |
| 运营核款 | GET O/claims；POST O/orders/{orderNo}/claims/{claimNo}/decline、O/orders/{orderNo}/confirmations；GET O/orders/{orderNo}/actions/{actionNo} | 复用实时运营权限、数据范围和 MallApprovalGate；审批放行后按原 actionNo 执行一次 |
| 到账后查询及售后 | GET B/subscription、B/entitlements、B/features；POST B/end-sessions；复用原有退款预览、申请、审核、出款和物流接口 | 商城返回原单事实，宿主返回可执行准入；报表对门店单与主体单保留类型、金额币种及各自读取权限 |

网关向 platstore 转发交易时使用公共控制器原业务路径；资金恢复和主体 Plan 专用命令使用 /internal/platform-mall/v1，反向宿主调用使用 /internal/platstore/host。商户详情与现有运营订单摘要分别定义操作和响应；商户签名不可用于运营接口。网关重读会话，服务核验调用方向专用密钥签名、有效期、租户、主体、门店、动作权限及单据归属；业务端传入的头不能提升权限。服务发现沿用 Nacos。核款、媒体访问、资金和授权同步分别授予最小服务权限。签名密钥只在服务端管理。

## §2 分批实施与交付顺序

| 批次 | 责任模块与具体改动 | 进入下一批的条件 |
|---|---|---|
| 1 契约基线 | ai-shop 网关/B App/ops-web 录制脱敏的内嵌请求响应；platstore 列出独立进程实际装配与宿主依赖，核对双方数据库迁移和版本差 | 行业 Plan、商品、商户订单详情及运营摘要各有独立契约样本 |
| 2 只读对照 | ai-shop 实现 provider 解析、公共入口和两适配器；platstore 补签名商户目录、报价所需只读数据及订单详情；核对运营目录发布版本 | 同店同版本只读双跑，业务字段一致；越权测试拒绝 |
| 3 完整交易 | platstore 装配报价、下单、付款指引、凭证、申报及支付域适配器；网关接运营审批和动作查询；两个执行方均接入写入归属检查 | 在隔离环境用同一测试集跑通两模式，原请求重复无重复资金动作 |
| 4 授权与售后 | 商城交付来源与授权同步，ai-shop 增加受控接收适配；接入恢复任务、发货、退款与反向排期 | §5 的跨店、重放、退款及真实端准入用例通过 |
| 5 切流 | 运维和运营一起做只读比对、单店交接、再分批扩展，验收在途单和回滚 | 两侧日志、资金事实、原单与门店权益逐笔可对，双方确认后扩大范围 |

各批先补会失败的契约或集成用例，再实现。涉及界面入口、标题或菜单时更新 ui-catalog；变更 .vue 用 vue-tsc 验证。新增内部 HTTP、配置和数据迁移同步更新接口合同及数据字典。

### §2.1 按提交顺序实施的代码清单

A 代表 ai-shop，P 代表相邻仓库 platstore，K 代表 Pocket Android。下列现有文件可直接点击；“新增”是建议文件名。Java 新类与所列同模块锚点放在同包，另注明子包的除外。用例是实施时应补的验证，各步骤的实际进展见 §6。每步先让对应断言在缺少该能力时失败，再接入实现，最后用同一断言复验。

#### 1. 固定公共合同，接入服务端开关（AC1）

- **新增 A**，在 [A · ShopMallConfiguration.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallConfiguration.java) 同包放置 `MallProviderRouter.java` 和 `PlatstoreMallClient.java`。前者提供 `resolve(StoreRef)`，返回实际执行方和归属版本；后者负责服务发现、签名、请求与错误解码。这些适配器按既有接口拆为同包新增的 RoutedStorefrontFacade、RoutedMallFacade、RoutedMallQueryFacade、RoutedOfflinePurchaseFacade、RoutedRefundFacade、RoutedPaymentFacade、RoutedFulfillmentFacade（各一个同名 .java 文件），分别委托原 Facade 或远程客户端。HTTP、审批回调与恢复任务共享归属解析；领域 Facade 内部注入原有本地依赖，避免远端调用绕回网关。
- **修改 A**，[A · ShopMallProperties.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallProperties.java) 绑定 provider 及试点门店，[A · shop-app/src/main/resources/application.yml](../../backend/shop-app/src/main/resources/application.yml) 给出 embedded 默认值；在 [A · CommerceMallHttpAutoConfiguration.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/CommerceMallHttpAutoConfiguration.java) 的 HTTP bean 装配点注入按能力路由的适配器。具名绑定区分本地与远程实现。公共能力沿用 [A · MallFacade.java](../../backend/commerce/commerce-api/src/main/java/ai/neargo/commerce/api/mall/MallFacade.java) 的 `placeOrder(ActorContext, PlaceOrderCommand) → OrderView`、[A · OfflinePurchaseFacade.java](../../backend/commerce/commerce-api/src/main/java/ai/neargo/commerce/api/offline/OfflinePurchaseFacade.java) 的报价、申报及核款合同。含门店号的请求按店选；全局目录按唯一发布方、运营全局列表按共享读模型处理。
- **新增合同与测试**，A 的 `docs/api/platstore-internal-v1.openapi.yaml` 作为跨仓 HTTP 合同真源；P 的构建消费同版本合同样本。以 [A · MallHostConfigurationTest.java](../../backend/shop-app/src/test/java/ai/neargo/shop/commercebridge/MallHostConfigurationTest.java) 和 [P · StoreOrderQueryControllerTest.java](../../../platstore/platstore-server/src/test/java/ai/neargo/platstore/StoreOrderQueryControllerTest.java) 为基线，记录完整商户订单、运营摘要、金额、游标及错误响应。断言缺省走 embedded、非法配置启动失败、远端超时保留原业务键且只调用一个后端。

#### 2. 展示本行业 Plan 和可购商品（AC2）

- **新增 P**，在 [P · StoreOrderQueryController.java](../../../platstore/platstore-server/src/main/java/ai/neargo/platstore/StoreOrderQueryController.java) 同包增加 `InternalStoreCatalogController.java`；从签名商户上下文取得门店，提供行业方案及本店可售 SKU。复用 [P · DefaultStorefrontFacade.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/mall/DefaultStorefrontFacade.java)、[P · CatalogConfiguration.java](../../../platstore/platstore-server/src/main/java/ai/neargo/platstore/CatalogConfiguration.java) 的目录与发布版本；运营目录单写，商户目录仅暴露已发布且适用的版本。
- **修改 A**，[A · BizFoundationController.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizFoundationController.java) 的行业 Plan 查询和 [A · CommerceStorefrontHttpController.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceStorefrontHttpController.java) 的门店商品查询接上步骤 1 的适配器。[A · BizStoreFeatureController.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStoreFeatureController.java) 的功能矩阵继续结合宿主功能定义；行业浏览无门店时按目录发布方读取，进入采购时再带入真实 storeNo 校验。
- **修改 B App**，[A · b-app/src/api/mall.ts](../../b-app/src/api/mall.ts)、[A · b-app/src/api/mall-http.ts](../../b-app/src/api/mall-http.ts)、[A · b-app/src/api/endpoints.ts](../../b-app/src/api/endpoints.ts) 补齐方案、订阅与权益查询；[A · biz-mall/index.vue](../../b-app/src/pages/biz-mall/index.vue) 展示当前档、可选期限、价格、实物/端权组件和不可购原因。复用现有商城页，主体额度页 `pages/plan` 继续处理主体购买。同步 [A · b-app/src/api/mocks/mall.ts](../../b-app/src/api/mocks/mall.ts) 的接口实现。
- **验证**，扩展 [P · CatalogHttpTest.java](../../../platstore/platstore-server/src/test/java/ai/neargo/platstore/CatalogHttpTest.java)、[A · mall-purchase.test.ts](../../b-app/tests/mall-purchase.test.ts)。测试 A/B 两店行业不同、SKU 下架、未配置价格、无采购权限及切店后旧请求晚到；两后端得到相同可买集合，最终报价引用所选版本。

#### 3. 建立商城写入归属，开放报价与下单（AC1、AC3、AC7）

- **新增商城库迁移**，在目标订单库迁移序列 [A · V1__mall_order.sql](../../backend/commerce/commerce-persistence/src/main/resources/db/mall/order/V1__mall_order.sql) 同目录追加 `V<下一空号>__mall_store_writer.sql`，建立 `mall_store_writer(tenant_no,store_no,provider,epoch,state)`，主键为租户与门店。核对两仓实际部署的 Flyway 序列；统一 SQL 与 checksum，由一个迁移作业执行。兼容旧库路径的部署同步补增量入口。先回填历史店 embedded，再开启路由；并发首单按唯一键取同一归属。
- **新增 A/P 共用实现**，在 [A · JdbcCommerceUnitOfWork.java](../../backend/commerce/commerce-persistence/src/main/java/ai/neargo/commerce/persistence/JdbcCommerceUnitOfWork.java) 同包增加 `JdbcMallStoreWriter.java`。在每次会改变报价、订单、资金关联、订阅或任务的商城事务中锁定归属，校验 provider、epoch 和可写状态。两仓独立构建时使用相同版本的实现/迁移；发布前比对两个 reactor 实际解析的 commerce 构件，避免同坐标加载旧版本。
- **新增 P**，在独立服务包增加 `InternalStoreOrderController.java`（商户报价、升级、下单、列表、详情）和 `StoreTradeConfiguration.java`。修改 [P · platstore-server/src/main/resources/application.properties](../../../platstore/platstore-server/src/main/resources/application.properties) 和 [P · PlatstoreApplication.java](../../../platstore/platstore-server/src/main/java/ai/neargo/platstore/PlatstoreApplication.java) 的装配，单列交易写数据源、事务管理器、订单/收款所需 Bean；保留运营摘要的只读连接。复用 [P · DefaultMallFacade.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/mall/DefaultMallFacade.java)、[P · DefaultOfflinePurchaseFacade.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/offline/DefaultOfflinePurchaseFacade.java)。A 侧 [A · CommerceBuyerMallHttpController.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceBuyerMallHttpController.java)、[A · CommerceOfflineBuyerHttpController.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceOfflineBuyerHttpController.java) 通过步骤 1 选中的实现传递原请求与返回类型。
- **修改 B App**，[A · biz-mall-checkout/index.vue](../../b-app/src/pages/biz-mall-checkout/index.vue) 和 [A · use-mall-order-store.ts](../../b-app/src/shared/use-mall-order-store.ts) 以 storeNo 绑定选购状态，沿用 quoteNo 与 idempotencyKey；硬件和组合包填地址，期限或权益版本变化重新报价。请求发出后超时，保留本次键并恢复原单。
- **验证**，扩展 [A · mall-checkout-page.test.ts](../../b-app/tests/mall-checkout-page.test.ts)；P 在 [P · StoreOrderQueryControllerTest.java](../../../platstore/platstore-server/src/test/java/ai/neargo/platstore/StoreOrderQueryControllerTest.java) 同目录新增 `StoreTradeHttpTest.java`。测试一店两并发首单、同键同参、同键异参、过期报价、跨店读单及旧 epoch 写入。结果核对订单数、冻结组件、币种、金额和地址，而非只检查状态码。

#### 4. 从付款指引到申报，再到运营确认（AC4）

- **新增 P**，独立服务包新增 `InternalOfflinePurchaseController.java`，按步骤 1 合同接收指引、预留/上传凭证、提交/退回申报、确认及按 actionNo 查询。服务端区分 ACCOUNT 与 OPERATOR。通过宿主内部客户端适配 [A · ShopMallOfflineCollectionAdapter.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallOfflineCollectionAdapter.java)、[A · ShopMallPrivateEvidenceAdapter.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallPrivateEvidenceAdapter.java)、[A · ShopMallPlatformPaymentAdapter.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallPlatformPaymentAdapter.java) 所代表的收款档案、私有媒体与资金动作；若缺可复用私有入口，在 A 的 shop-gateway 模块 `ai.neargo.shop.portal.internal` 新增 `InternalMallCollectionController.java` 和 `InternalMallEvidenceController.java`，沿原支付号/凭证键办事。
- **修改 A**，[A · CommerceOfflineOpsHttpController.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceOfflineOpsHttpController.java) 在已校验运营权限、审批决定放行后分派；[A · MallOfflinePaymentApprovalSubject.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/approval/MallOfflinePaymentApprovalSubject.java) 的异步批准回调也按原门店和 actionNo 分派。复用 [A · ShopMallAuthority.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallAuthority.java)、[A · MallApprovalGate.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/approval/MallApprovalGate.java)。签名只传经校验的操作者和数据范围；服务端按订单复核门店。已受理的确认由原动作查询收敛。
- **核对并补齐 UI**，[A · biz-mall-order/index.vue](../../b-app/src/pages/biz-mall-order/index.vue) 保留凭证二进制上传、拒绝原因及重报；[A · claims-tab.tsx](../../ops-web/app/mall/claims-tab.tsx)、[A · order-drawer.tsx](../../ops-web/app/mall/order-drawer.tsx) 及 [A · ops-web/lib/api/https/commerce.ts](../../ops-web/lib/api/https/commerce.ts) 以原 actionNo 回读审批中、实收、异常款状态。现有字段足够的界面仅跑回归。
- **验证**，扩展 [A · MallApprovalGateTest.java](../../backend/shop-app/src/test/java/ai/neargo/shop/commercebridge/approval/MallApprovalGateTest.java)、[A · mall-offline-review.test.ts](../../ops-web/lib/mall-offline-review.test.ts) 及 P 的 StoreTradeHttpTest。覆盖无核款权限、审批未放行、错金额、重复流水、核款请求回执丢失。用原 actionNo 重试后应只有一条有效实收；商户申报阶段权益增量为零。

#### 5. 到账后交付组件，并把权益写到正确门店（AC5）

- **修改 A/P**，[A · JdbcEndActivation.java](../../backend/commerce/commerce-persistence/src/main/java/ai/neargo/commerce/persistence/JdbcEndActivation.java) 与 [P · JdbcEndActivation.java](../../../platstore/commerce-persistence/src/main/java/ai/neargo/commerce/persistence/JdbcEndActivation.java) 当前直接持有平台 JDBC 实现。将已有 `END_ACTIVATION` 任务的执行目标抽成 commerce-api 模块 `ai.neargo.commerce.api.port.StoreEndActivationPort`（新增），保留购买排期、taskNo、afterCommit 和原任务重试。端口提供批量 apply、grantStates、activated；对 P 独有的旧服务区间查询也要保留兼容读取。商城事务成功后发送同店同 revision 的整批区间。
- **新增 A**，shop-gateway 的 `ai.neargo.shop.portal.internal.InternalStoreEndGrantController` 暴露签名授权交付及上述读取操作；**新增 P**，独立服务包 `RemoteStoreEndActivation.java` 实现该端口。两端修改各自 [A · CommercePersistenceAutoConfiguration.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/CommercePersistenceAutoConfiguration.java) / [P · CommercePersistenceAutoConfiguration.java](../../../platstore/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/CommercePersistenceAutoConfiguration.java) 的装配；独立商城数据源分支还要修改 A 的 [CommerceMallDatabaseAutoConfiguration.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/CommerceMallDatabaseAutoConfiguration.java) 和 P 的 [CommerceMallDatabaseAutoConfiguration.java](../../../platstore/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/CommerceMallDatabaseAutoConfiguration.java) 中 mallEndActivation 的绑定，覆盖默认和独立数据源两种启动方式。embedded 走平台本地实现，platstore 走宿主服务。授予请求关联来源、冻结组件、有效区间、撤销与 revision；旧任务按原快照版本解码。
- **修改 A**，[A · JdbcPlatformEndGrantStore.java](../../backend/commerce/commerce-persistence/src/main/java/ai/neargo/commerce/persistence/platform/JdbcPlatformEndGrantStore.java) 按店锁内原子写投影和持久回执。在 [A · V3__mall_end_activation.sql](../../backend/shop-app/src/main/resources/db/n_platform/V3__mall_end_activation.sql) 同迁移序列追加 `V<下一空号>__store_end_grant_revision.sql`，记录 tenant/store/code 最近 revision 和回执标识，覆盖首次空区间。相同任务重复送达回原结果，旧版本不覆盖新状态。复用 [A · CommerceEndController.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/CommerceEndController.java) 做实际端准入；会员和员工岗位继续由宿主判定。
- **验证**，在 [A · BizFoundationAccessMysqlTest.java](../../backend/shop-app/src/test/java/ai/neargo/shop/commercebridge/BizFoundationAccessMysqlTest.java) 同目录新增 `StoreEndActivationReplayMysqlTest.java`。覆盖混合包中数字已交付、硬件待发货；首次为空后迟到旧授权；平台已提交但回执丢失；退款调整仅撤本来源。以 A 店购买前后和 B 店对照快照、实际端会话、单据组件来源验证。平台不可用时订单显示待开通，恢复后只多一份授权。B App 在商城订单详情按组件回读交付来源，触发本店 subscription、entitlements、features 刷新；切店后丢弃旧响应。

#### 6. 接续退款、发货及运营查询（AC5、AC6）

- **新增 P**，独立服务包 `InternalMallFulfillmentController.java` 接物流与原单组件，`InternalMallRefundController.java` 接退款预览、申请、审核、出款及查询。复用 [P · CommerceFulfillmentService.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/fulfillment/CommerceFulfillmentService.java)、[P · CommerceRefundService.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/fulfillment/CommerceRefundService.java)；退款或撤销后用步骤 5 发更高 revision。发货动作关联订单行与包裹，重试沿同一履约记录。
- **修改 A**，[A · CommerceOpsMallHttpController.java](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceOpsMallHttpController.java) 与 [A · MallRefundApprovalSubject.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/approval/MallRefundApprovalSubject.java) 的审批完成动作走原单执行方；[A · PlatformMallReporting.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/PlatformMallReporting.java) 在共享数据集上按原模型和数据范围查询，核对游标、币种和资金状态。[A · MallAfterSale.vue](../../b-app/src/pages/biz-mall-order/MallAfterSale.vue)、[A · order-drawer.tsx](../../ops-web/app/mall/order-drawer.tsx)、[A · sources-tab.tsx](../../ops-web/app/mall/sources-tab.tsx) 用原接口呈现物流、出款和权限调整进度。
- **验证**，扩展 [A · PlatformMallReportingMysqlTest.java](../../backend/shop-app/src/test/java/ai/neargo/shop/commercebridge/PlatformMallReportingMysqlTest.java) 和 [A · ops-web/lib/api/https/commerce.test.ts](../../ops-web/lib/api/https/commerce.test.ts)。一笔组合单核款后先开通数字权益，再发货；只退一个组件，同时保留其他来源。另测同 code 续费、升级期限折抵、到期后真实业务端拒绝及有权限的续费入口仍可用。

#### 7. 在途恢复、单店切换与回滚（AC7）

- **修改 A/P**，[A · MallRecoveryJob.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/MallRecoveryJob.java) 对商城任务按归属和 epoch 领取，主体套餐任务保持原通道；[A · ShopMallPaymentRecovery.java](../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/port/ShopMallPaymentRecovery.java) 与 [A · PlatformMoneyHandoffService.java](../../backend/pay/pay-domain/src/main/java/ai/neargo/shop/pay/service/PlatformMoneyHandoffService.java) 所在回调链使用原支付号定位门店，交接期先持久接收后应答。P 的独立服务包新增 `StoreTradeRecoveryJob.java`，复用 [P · DefaultMallRecoveryFacade.java](../../../platstore/commerce-core/src/main/java/ai/neargo/commerce/core/fulfillment/DefaultMallRecoveryFacade.java)。两侧的付款、退款、履约和授权重试皆执行步骤 3 的事务内校验。
- **新增 A**，在 ShopMallConfiguration 同包增加 `MallProviderHandover.java`，提供按 storeNo、expectedEpoch、目标 provider 发起及查询交接；运维侧新增 `scripts/mall-provider-handover.sh` 调受控管理入口。管理入口在网关 `ai.neargo.shop.portal.internal.InternalMallProviderController`，校验部署运维身份，记录变更人、范围、时间、前后版本及结果。暂停新写，排空或登记已发外呼，验证两边任务可接续，原子提升 epoch 后恢复。反向交接复用同一操作。
- **验证**，在 [A · MallRecoveryJobTest.java](../../backend/shop-app/src/test/java/ai/neargo/shop/commercebridge/MallRecoveryJobTest.java) 同目录新增 `MallProviderHandoverMysqlTest.java`。用两执行方连接同一隔离数据集，在待付款、待审批、已收未开通、退款中分别切换或回滚，注入一次迟到通知。验收旧方写入失败、新方保留原单号/流水/动作号、积压最终清零，并逐笔对上实收、退款、来源与平台授权。

#### 8. 客户端联调与交付检查（AC1–AC7）

- **B App、运营 Web** 共用同一组门店/商品/测试凭证验证 embedded 和 platstore。B 端单测在 b-app 目录运行 `npx vitest run --config vitest.config.mts tests/mall-purchase.test.ts tests/mall-checkout-page.test.ts` 和 `npx vue-tsc --noEmit`。运营端在 ops-web 目录运行 `npm run typecheck` 与 `npm test -- lib/mall-offline-review.test.ts lib/api/https/commerce.test.ts`。新增文案进各端现有 i18n；如改变页面标题、路由或运营菜单，同时更新 ui-catalog 并用生成器 --check 验证。
- **Pocket 共用网关的客户端补项**，复用 [K · StorePlanPurchaseApi.kt](../../../pocket/android/feature/mall/src/main/kotlin/ai/neargo/pos/feature/mall/StorePlanPurchaseApi.kt)、[K · RemotePlanRepository.kt](../../../pocket/android/feature/mall/src/main/kotlin/ai/neargo/pos/feature/mall/RemotePlanRepository.kt) 的套餐购买。在 [MallModule.kt](../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/MallModule.kt) 绑定远程商品和订单仓储，普通商品及订单申报接入 [K · MallData.kt](../../../pocket/android/feature/mall/src/main/kotlin/ai/neargo/pos/feature/mall/MallData.kt)、[K · MallControllers.kt](../../../pocket/android/feature/mall/src/main/kotlin/ai/neargo/pos/feature/mall/MallControllers.kt)、[K · PurchaseScreens.kt](../../../pocket/android/feature/mall/src/main/kotlin/ai/neargo/pos/feature/mall/PurchaseScreens.kt)；在 [K · MallApiPathsTest.kt](../../../pocket/android/feature/mall/src/test/kotlin/ai/neargo/pos/feature/mall/MallApiPathsTest.kt)、[K · StorePlanMallTest.kt](../../../pocket/android/feature/mall/src/test/kotlin/ai/neargo/pos/feature/mall/StorePlanMallTest.kt) 验证实际网关路径、普通 SKU 结算和待核款回读。排期可独立于 B App 首店试点。
- **后端** 在 A 的 backend reactor 运行 `mvn -pl shop-app -am -Dtest=MallHostConfigurationTest,MallApprovalGateTest,StoreEndActivationReplayMysqlTest,MallProviderHandoverMysqlTest -Dsurefire.failIfNoSpecifiedTests=false test`；P 根运行 `mvn -pl platstore-server -am -Dtest=CatalogHttpTest,StoreTradeHttpTest,StoreOrderQueryControllerTest -Dsurefire.failIfNoSpecifiedTests=false test`。使用隔离 MySQL，查看各目标模块的测试报告，确认上述预期用例实际执行；最后按 §5 以双进程和真实客户端走通整笔单。
- **合入顺序**：① 合同和默认 embedded → ② 只读对照 → ③ 单写机制及交易能力（仅隔离环境）→ ④ 核款 → ⑤ 发权 → ⑥ 售后 → ⑦ 在途演练 → ⑧ 首店验收。仅在首店完成 §5 对账后才扩大写流量。


### §2.2 已落地的类、方法与对接

下表按一次购买的执行顺序排列。A 为 ai-shop，P 为 platstore。公共门店接口由两端现有的 Spring MVC 控制器共用，内部端口和回调按签名权限区分。[商城公共合同](../api/commerce-mall-openapi.json) · [宿主及恢复合同](../api/platstore-internal-v1.openapi.yaml)

| 环节 | 新增或修改的主要代码 | 执行结果 |
|---|---|---|
| 1. 确定提供方 | A 新增 MallRoutingProperties.initial、MallRoutingConfiguration、MallHttpDispatchPort.dispatch、MallProviderRouter.dispatch/catalog、PlatstoreMallClient.send。配置 shop.commerce.mall.provider、store-providers。P 新增 TradeConfiguration、TradeCaller、TradeRequestFilter、TradeStoreDirectory。 | ai-shop 认证用户、门店和权限；DB 中的 owner 决定唯一执行方。远端请求绑定身份、方法、路径、查询串、正文、epoch 和请求号。 |
| 2. 展示 Plan 和商品 | A 修改 MerchantCatalog、FoundationQueryFacade、ShopMallFoundationAvailability.availableSkuVersions 及 B App 商城页、mall-http.ts。P 复用 CommerceStorefrontHttpController 与 DefaultStorefrontFacade。 | 行业定义、功能矩阵与本店已发布 SKU 交集决定可选方案和期限。选中门店后才请求商品；报价使用 SKU 版本。 |
| 3. 报价、升级、购买 | A 修改 CommerceBuyerMallHttpController、CommerceOfflineBuyerHttpController；P 使用同合同执行 DefaultMallFacade.placeOrder、DefaultOfflinePurchaseFacade.quote/quoteUpgrade。B App 和 Pocket 通过业务键下单。 | 报价冻结币种、金额、期限及商品组件。硬件要求收货资料；相同购买重试复用原单与幂等键。 |
| 4. 收款指引、凭证、申报 | 商户控制器的 issue / reserveEvidence / upload / submit 能力接入路由。P 的 HostEvidence、HostMoneyPorts、ShopHostClient 调用 A 的 InternalPlatstoreHostController、PlatstoreHostGuard。 | 下单后凭原单领取指引、上传私有图片，申报到账时间、实付额和凭证。申报后进入待核款。 |
| 5. 运营确认 | A 修改 CommerceOfflineOpsHttpController.confirm、接入既有 OpsApprovalGatePort.decide、MallApprovalGate 及 order-drawer。P 的 TradeCaller.decide 校验网关签发的审批结果。 | 开启审批时，审批后由运营再次以原 actionNo 和原内容执行；只把允许执行的动作送给订单 owner。银行实收在宿主资金域确认；同一动作可查结果、可重试。 |
| 6. 购买后给门店增加权益 | 商城交付组件生成来源、排期及 END_ACTIVATION 任务。P 的 RemoteStoreEndActivation.applyAll/grantStates/activated/legacyServiceSegments 对接 A 的宿主控制器。JdbcPlatformEndGrantStore.applyAll 按租户、门店、权益码与 revision 更新平台授权。B App MallOrderRights 回读门店实际权益。 | 生效区间包含当前时间且门店及岗位通过准入，用户才能使用对应端或功能。硬件、服务、数字权益按各自履约状态展示。空排期与撤销同样记录 revision；迟到的原购买任务不能恢复已撤销权限。 |
| 7. 发货、退款、人工增授 | A 修改 CommerceOpsMallHttpController、CommerceSourceHttpController；P 对接 HostInventory.reserve/query/release/ship、HostMoneyPorts.refund/queryRefund/payout、deployment/verified。 | 物流使用订单组件及原履约号；退款关联原实收和退款号，变动的授权排期使用新版本。人工增授也检查当前提供方和已部署的端。 |
| 8. 资金恢复与切换 | A 新增 MallCashHandoff、InternalMallProviderController.command 及 mall-provider-handover.py；修改 ShopMallPaymentRecovery.recover。两端实现 MallStoreWriter 的 resolve/execute/requireWriter/pause/inFlight/reconcile/handover/resume。P 新增 StoreTradeRecoveryJob 和 StoreTradeResultController。 | 资金已落账、商城未完成时保留回调待办；确认原流水并交付后应答。按门店锁、epoch 和执行票据阻止双写。 |
| 9. 主体 Plan 兼容 | A 的 EntityPlanMallRoute.run、ShopEntityPlanCheckout、ShopEntityPlanOfflineRecords 与 P 的 EntityPlanTradeController.execute、JdbcEntityPlanOfflineStage 配合。 | 原有主体采购入口、审核、配额仍由主体服务负责。关联的商城订单和履约按门店 owner 执行；接收端同时核对主体、门店、原订单及 entity-plan-cash-v1 策略。 |
| 10. App 与运营接入 | B App 复用原页面及商城 API。Pocket 新增 RemoteMallRepository 与 MallWire，修改 MallModule、StorePlanCheckout、StorePlanPurchaseApi、ApiClient。运营 Web 复用核款页和订单抽屉。 | App 统一调用 ai-shop；测试覆盖选购、凭证、申报和订单回显。运营首页、收款配置与跨门店报表继续读取共享业务事实。 |

具体文件按仓库、增加或修改列在 [v2-1 开发文件清单](门店商城双模式-开发文件清单.md)。表内描述的是实际归属，§2.1 中按能力拟定的多个独立 HTTP 类由公共控制器和受限宿主端口实现。

### §2.3 移植到 main（2026-12-14）

v2-1 未直接合并：main 在 12-03 删除内建支付域（`778f7bc4a`，主应用只调 near-pay），12-05 进销存迁到独立仓库（`570128b7c`、`11f2a34c2`）。逐提交归类与删分支前核对表见 [v2-1 移植盘点](门店商城双模式-v2-1移植盘点.md)，用户 2026-12-14 确认其中 D1–D3。与 §2.2 的偏差：

| 项 | v2-1 | main 上的做法 |
|---|---|---|
| 资金恢复（§2.2 环节 8） | `ShopMallPaymentRecovery.recover` 先经 `MallCashHandoff` 判定执行方 | 内建回收器已删；`MallCashHandoff` 端口与 `MallProviderRouter` 照带，暂无付费到账回执可接（main 商城只收零元单，`ZeroOnlyPlatformPaymentPort`）。near-pay 平台代收接通后在其回执处理处接入，记为后续项 |
| 事件投递车道 | `BrokerSubscription.Lane {BROADCAST, NOTIFICATION, DURABLE}` | 保留 main 的 `broadcast`（每实例一份）语义与调用；另加正交的投递车道，缺省为原行为 |
| Oscar 沙箱 SKU 退款 | `SandboxSku*` | 照带（`4f7f42e2c`）：它走 near-pay pay-api，不依赖已删的内建支付；默认关闭（`shop.pay.sandbox-sku.enabled`） |
| 餐饮 KDS 数据源 | `KdsPersistence` 独立命名数据源 + 行业库工位目录 | 不带：main 已把 KDS 与工位目录放在行业句柄并做启动期校验（`e3d5e5417`），事件流与相关旧表已退役（`cba11f2a4`、`d9096e2d5`）；只带 UME 脚本显式库名部分（`7c29113de`），见盘点 §6 #1 |
| 商城 HTTP 先判权再解析 | `buyer(...)`/`operator(...)` 外先 `json.read` 请求体 | 请求体在路由 lambda 内、判权之后解析：无权买家带坏请求体返回 403 而非 400（main 的 `BuyerMallHttpContractTest`） |
| main 独有端点 | — | `/ops/biz-mall/orders/{orderNo}/recover`（零元单自愈）同样经 `operator(...)` 路由；K5 报价/订单视图、零元结算与轮询自愈保留在 `buyer(...)` 内 |
| 接口路径不放编号闸（main 12-14 新增） | — | 带入的 3 条路径（Pocket 预览、`/internal/platstore/host/{port}/{method}`、`/internal/platstore/providers/{storeNo}`）是这道闸之前定下的契约；用户 2026-12-14 批准作为例外登记进 `known-id-paths.txt`，不改路径 |
| 迁移 | commerce `V15`、mall/order `V2`、`n_platform/V4` | 文件进分支；按交易库规则走审查单、独立审查、用户批准，批准前不随包上线 |

### §2.4 商城独立成库要改的代码（2026-12-15，计划，未实施）

> 2026-12-16 起暂停，改按 [TDD-商城改用platstore](TDD-商城改用platstore.md) 执行；下面的约束仍可参考。

用户 2026-12-15 定：.81 上线前先把商城从 `n_base` 搬到 `n_mall`，搬库方案见[审查单](审查单-商城从n_base搬到n_mall-2026-12-15.md)。搬库之后，只要平台库事务还开着就不能写商城库，放在 `afterCommit` 里也不行。以下四处要先改；端点、权限码、i18n 预计不动。**C1、C2 只定了方向和约束，动手前要先写成详细设计并审查。**

**C1 新开门店时初始化免费订阅**

- 顺序：平台库事务先建好门店并提交，再单独开商城库事务写订阅。要由最外层、不带事务的方法来排这两步。现在的外层事务有三处：`StoreOpeningServiceImpl.open`、`OpsServiceImpl.auditApply`、`StoreAdminServiceImpl.create` / `MerchantPortImpl` 自己。
- `HostStoreCreationAuthority.verify` 现在在商城事务里面读平台库，会被拒绝。改为先在平台库事务取得已提交的门店信息，再带着它进商城事务。
- 开着 `plan-confirmation`（.81 是开的）时，门店提交后已经是 `PENDING_OPEN`。`verify` 的 `accepting_orders=1` 和 `SubscriptionService.initialize` 的 ACTIVE 判断都要放行这种状态，否则新店永远补不上订阅。
- 补做：`STORE_V1` 门店没有订阅账户就是要补的。.81 不跑定时任务，读订阅、端准入、报价、下单这几个入口都要能补做或明确提示；补做不能依赖「当前登录人是老板」。
- 测试：三种开店入口；开着 `plan-confirmation`；商城写失败后补做；店员触发补做；重复请求只有一份订阅。

**C1b 开分店防重复（`reserveStoreCreation`）**

- 记录要和门店同一个事务，所以留在平台库，在 `n_base` 另建一张专用表（另出审查单）。表名不要用 `mall_`、`commerce_`、`mch_subscription_` 开头，否则搬库脚本会拦。
- `commerce_event_inbox` 里 `source_system='STORE_CREATION'` 的旧记录要一起抄过去，否则旧请求重发会再开一家店；回退时抄回。
- 测试：同一操作号重复提交返回同一家店，内容不同则冲突，搬库前的操作号仍然认得。

**C2 门店换主体**

- 新增一个中间状态，平台库改完归属、提交后进入；再单独开商城库事务改订阅的主体；完成后才继续提交支付侧。
- `ShopStoreRelinkAuthority.verify` 现在只认 `PAY_PREPARED` 且门店还属于旧主体，要改为按新状态核对，并在进商城事务之前读完。
- `relinkFree` 重复执行时，账户已属于目标主体就算成功。
- 中间状态期间必须禁止这家店购买套餐，否则出现付费记录后订阅就转不过去，而门店已经换了主体。
- `StoreEntityClaimRecovery` 只在 worker 运行，.81 没有；中断后靠 `resume` 续做，要写进运维步骤。
- 测试：两步之间中断后续完；重复执行；中间状态下单被拒。

**C3 注销前查未到期套餐**：配了商城库就用商城库连接；找不到表时报错，不当成「没装套餐」。测试：套餐在商城库时仍然拦截。

**C4 线下付款凭证的图片引用**：登记到商城库连接，「表在不在」的探测和 `MediaScanner` 的扫描一起换。测试：商城库里的凭证算「有引用」。

另补一条测试：套餐付款审批通过后的确认，在两个库分开时能成功。

## §3 从门店选购到可用权益

1. **进入与展示。** 登录、建店或切店后取得本次 storeNo、行业和采购身份。无店用户可浏览行业方案，创建门店后才可成交。方案页并列展示当前档位、期限、价格、包含功能和端；按钮按可售 SKU、门店行业、币种及收款档案决定。商城商品页展示数字包、硬件或组合包的逐项内容。到期店保留获授权的续费入口。
2. **报价。** 首购或续费传 lines[{skuVersionNo,quantity}]、currency；升级另传 targetPlanVersionNo、targetSkuVersionNo、expectedEntitlementVersion 和 operationNo。服务端校验门店与适用规则，返回 quoteNo、expiresAt、组件、折抵和应付。超期或版本冲突刷新并让用户重新确认。
3. **下单。** App 提交 quoteNo、稳定的 idempotencyKey，以及含实物时的 shippingAddress。服务端绑定租户和门店，冻结 Plan/SKU 版本、组件、期限、数量及价格，返回 orderNo。相同键同请求回读原单，异参拒绝。切店清除旧购物状态。网络超时用原键恢复。
4. **付款与申报。** 银行转账取原单冻结指引，预留 assetKey、上传凭证，提交 claimNo、金额、时间、银行流水及凭证引用。已开通销售代收的环境复用原代收人绑定与核款路线。App 展示待核实。零现金报价仅在既有结算规则确认抵扣完成后进入交付。
5. **运营确认。** 待办按数据范围列出门店、订单、付款方式、应付、申报与凭证。审核者可说明原因退回；有 commerce:mall:offline:confirm 的操作者核对真实到账记录与币种、金额、流水后提交 actionNo。需要复核时显示审批中；受理后查原动作。少付、多付、错户、重复流水进入异常款处置，须能定位原申报和实际款项。资金域确认到账，商城记录支付关联后才启动付费履约。财务统计分别统计实收、退款和净额。
6. **按成交组件交付。** Plan 建立该店订阅周期及相应权益来源；端包按已发布绑定增加指定端的期限；纯硬件生成发货任务；组合包分别办理并显示部分交付。实物由运营录入包裹、物流和发货状态。以零售店购买「PRO 年付＋打印机」为例，核款后可先显示 PRO 已开通、打印机待发货；原单保留两行证据。
7. **写入 store 权益并执行准入。** 商城在本地事务记录订单组件的唯一来源、排期版本及待投递任务。按 tenantNo + storeNo + entitlementCode 串行计算有效区间，同 code 的有限时长按既有规则累计。拟由 platstore 经私有服务契约提交 taskNo、目标店、code、end/client、revision、有效区间、sourceNo、原单/组件和撤销原因。内嵌模式调用同一处理语义。宿主校验可信来源、门店归属和已发布绑定，在平台事务锁定目标店，复用 JdbcPlatformEndGrantStore 将版本化区间投影到 mch_store_end_grant，持久化回执；空区间亦保留最新版本以抵御旧消息。收到确认后才标记该组件授权已交付。丢失回执按 taskNo 重试，重复或旧 revision 不再延长。重试耗尽进入可回放待办。App 刷新 subscription、entitlements、features，显示本次来源、起止和可进入端。实际访问由宿主结合门店状态、当前区间、客户端身份和人员岗位权限再次判定。
8. **到期、退款与追溯。** 到达区间终点即重新判定准入；续费接续原排期。退款预览按原组件、已用期间、抵扣和实物退货情况计算。沿原审核和资金结果推进，按实际获准撤销的来源重排剩余区间，发更高 revision，刷新生效权限及已有会话。其他订单、赠送和其他门店的来源保留。订单展示资金已退／权益调整中等中间状态，由恢复任务收敛。

## §4 数据归属、交接与回滚

建议首期采用 ADR 中的同一兼容商城数据集。商城库拥有报价、订单、申报关联、冻结组件、权益来源、排期与重试；支付域保管资金事实；平台库保管实际门店准入。平台授权落库只走宿主适配。沿用现有幂等和任务记录，缺失唯一约束时以增量迁移补足。新旧版本均能读写原单是切换前置条件。

商城库保存持久门店归属记录（tenantNo、storeNo 唯一，含 provider、epoch、交接状态）。首次写入前建立归属，历史门店回填 embedded。执行命令和后台任务均在事务内验证归属与 epoch；回调按原单定位门店后进入同一入口。跨服务外呼以原 actionNo/支付号恢复，交接时等待已发外呼的结果或明确移交恢复记录。全局目录设唯一发布者；全局报表从统一读模型按原键去重。

交接步骤为暂停该店新写 → 持久接收并暂存回调 → 排空已持锁事务及外呼、核对在途清单 → 原子切换 owner/epoch → 新执行方接续原单、重放待办并恢复接单。无法证明旧执行方已停止写入时维持暂停。回滚沿同一流程反向执行，保留退款、审批、凭证和交易标识；不能只改环境变量。只读故障可展示暂不可用；资金、下单和发权超时均查询原结果。建议监测未确认资金动作、到账未交付时长、授权积压/版本差、重复回调和门店路由冲突。

## §5 验收与启动条件

| 场景 | 操作与通过标准 |
|---|---|
| 首购与门店隔离 | 同账号选 A、B 两店，保存购买前权益；A 买本行业 Plan，B 保持原状。按 quoteNo→orderNo→claimNo→actionNo→收款号→组件/sourceNo→授权版本串起证据。重新登录并实际打开受控端，验证两店及不同岗位。 |
| SKU 与售后 | 单买硬件只生成发货；混合包分别显示两类交付；同 code 续费后有效期只延长一次；升级遇版本冲突重新报价；部分退款后仍可用的其他来源有据可查，到期后准入拒绝。 |
| 核款与恢复 | 拒绝后重报、同流水重复确认、跨店查单、审批尚未通过、到账后授权服务停机、重复/乱序投递分别验证；恢复后核对一次实收、一次交付和正确版本。 |
| 模式切换 | 两模式跑相同合同。付款指引发出后切换、原审批回调切换后到达、授予成功但回执丢失、退款中回滚分别演练。使用原业务号恢复，校验旧执行方已失去写权。 |
| 验收材料 | 保存脱敏 HTTP、双侧 trace、订单与资金轴、各组件状态、授权前后区间、运营审计、真实准入结果；对照实收、退款及待交付差异逐笔清零或说明。 |

启动联调需要两仓确认兼容基线与商城库所有权，提供隔离环境、两家测试店、已发布 Plan/商品、有效收款配置、采购和核款测试角色。首批是否包含在线支付由业务明确；如启用，资金域验签回调或主动查单确认后复用步骤 6，保留渠道交易号和退款幂等键。B App 从 SKU 的 offlineReadiness.paymentOptions 选取本币 OFFLINE 收款方式。普通及升级报价传 collectionMethod。银行转账按原单上传凭证并申报，销售收款显示冻结的联系说明、金额和期限，等待运营核款。线上测试收款只适用于配置允许的测试门店及 SALES_COLLECTION，使用 TEST- 引用和 testPayment=true。

### 交叉核对入口

- [B App 商城 HTTP 适配](../../b-app/src/api/mall-http.ts) · [B App 请求与响应](../../b-app/src/api/mall.ts)
- [运营线下核款控制器](../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/http/CommerceOfflineOpsHttpController.java) · [门店授权投影](../../backend/commerce/commerce-persistence/src/main/java/ai/neargo/commerce/persistence/platform/JdbcPlatformEndGrantStore.java)
- [门店与主体套餐边界](reference/平台商城-两套套餐办理对齐-2026-11-14.md) · [既有商城上线开关](商城上线开关与商品清单.md)
- 相邻仓库 platstore 的 docs/technical/TDD-平台商城独立服务.md 和 docs/technical/Pocket商城页面与Platstore接口联调.md 分别记录独立运行边界与客户端接入进度。

## §6 分支开发记录

`v2-1` 从 ai-shop 的 `v2@1bf183c13` 建立。首批落地 §2 步骤 5 中两个商城都依赖的授权重放保护。MySQL 复现表明，第一份排期为空时，单靠授权区间表的最大版本无法挡住迟到的旧购买任务。

| 变更 | 实现与验证 |
|---|---|
| 平台库迁移 | 开发夹具按 db/n_platform 目录执行 V3、V4__store_end_grant_revision.sql。线上平台域已归入 n_base，应在 n_base 核验这两项结构及登记版本，再部署依赖新表的应用。以租户、门店、权益码为主键，保存最近生效版本和任务号；既有授权继续参与版本比较。 |
| 授权应用与查询 | JdbcPlatformEndGrantStore 在原平台事务和门店行锁内写回执、更新区间；实际准入读取包含空排期的版本。 |
| AC5、AC7 的部分验收 | PlatformEndActivationMysqlTest.emptyFirstRevisionFencesOlderGrantWithoutCreatingAccess 修改前失败（预期 0 行，实际 1 行）。修改后 PlatformEndActivationMysqlTest 2 项、MallOfflineOrderDeliveryMysqlTest 4 项在隔离 MySQL schema 全部通过，0 跳过。 |

该记录对应首个提交 7760fa496。后续实现与验收记录见 §2.2 和 §7。

## §7 部署顺序与验收

1. 使两个服务使用兼容的 commerce 模型、相同商城订单数据集和同一套门店归属表。先执行商城迁移（单库 commerce V15，拆库 mall/order V2）及平台授权版本表迁移。线上 platformDataSource 应绑定 n_base；db/n_platform 是分支中迁移资源的目录名。两服务部署支持围栏的版本后才能办理交接。迁移会给既有订单门店写入 embedded 归属，随后逐店交接。
2. 安装分支配套的 svc-client 0.1.1-SNAPSHOT，分别构建 A、P；共享构建环境须先发布或安装此版本。两仓自己的 commerce 模块沿用相同 Maven 坐标，构建交易包时各自运行 reactor package 并隔离本地 Maven 仓库；向公共仓库发布前先解决版本归属。P 启动 store-trade profile，配置查询库、商城交易写库和 foundation 字典库。原报表账户保留只读权限，平台写入由 A 承担。
3. A 配置 shop.services.targets.PLATSTORE 或对应的服务发现条目；在 A 的 shop.commerce.mall.gateway-signing-key 和 P 的 platstore.gateway.signing-key 配对第一把密钥。P 的 platstore.trade.host-url 指向 A 内部服务，P 的 platstore.trade.host-signing-key 和 A 的 shop.commerce.mall.host-signing-key 配对另一把密钥。商城、HTTP、线下收款、商户号和收款资料均须已配置。首批验收使用银行转账；线上渠道另需绑定付款身份。
4. 在 ops 私有网络启用 shop.commerce.mall.handover.enabled，并设置 shop.commerce.mall.handover.tokens 中每名操作人的独立凭据。终端通过 MALL_OPS_URL、MALL_OPERATOR、MALL_OPERATOR_TOKEN 读取连接信息。执行以下命令时，把 STORE 与 EPOCH 替换为真实测试店及 status 返回的 epoch。

```shell
python3 scripts/mall-provider-handover.py STORE status
python3 scripts/mall-provider-handover.py STORE pause --epoch EPOCH
python3 scripts/mall-provider-handover.py STORE in-flight --epoch EPOCH
python3 scripts/mall-provider-handover.py STORE handover --epoch EPOCH --target platstore
python3 scripts/mall-provider-handover.py STORE status
```

5. handover 在票据清空后原子更新提供方并恢复 ACTIVE，epoch 增加。放弃交接可使用 resume；回切时从新 epoch 重复 pause、in-flight、handover，target 改为 embedded。遇到崩溃遗留票据，先隔离记录的执行实例、按原动作号核查资金/物流/权益，再通过 reconcile 提交票号与对账引用。禁止按超时时长直接清票。
6. 在目标验收环境以两家门店、采购人和独立核款人实测。记录报价与下单号、订单付款申报、审批与现金流水、门店权益来源/区间与实际准入、另一店隔离、硬件发货与退款结果。核款成功但授权暂未交付时保留原单，检查恢复任务。两端已支持原单重试，运营可从订单抽屉复查状态。

### 分支验收记录

| 验证层 | 运行结果与覆盖 |
|---|---|
| B App / 运营 Web | B App 完整 Vitest 415 项、31 项界面规则、vue-tsc 通过。运营 Web typecheck 及核款、商城 HTTP、报表 33 项测试通过。界面清单检查覆盖 347 个界面。 |
| Pocket | 使用 `-PfakeBackend=false` 构建 Android Debug APK。商城 56 项、网络 34 项测试通过。验证 CNY 2.09 对应申报 minor=209，TWD 整元兼容。 |
| ai-shop | commerce 四模块全量 401 项、shop-app 9 个定向测试类 23 项全部通过，0 跳过。使用本机隔离 MySQL 验证订单交付、主体 Plan 结算/退款、平台空排期和旧版本重放、门店切换围栏、已落账回调重试。MVC 验证签名、门店隔离和远端错误透传。 |
| platstore | 全量 Maven 回归 411 项通过，0 跳过，已构建可执行 JVM JAR。store-trade 的真实 Jetty 和隔离 MySQL 验证 Plan 与包含硬件的组合商品、凭证、申报、核款、重复确认、目标店发权、重复发货、切换后拒绝旧写入。该交易夹具使用测试现金及私有凭证服务。另验主体原单、配额确认后的门店履约。 |
| 两个独立 JVM | ai-shop 的 PlatstoreMallClient 请求 platstore Jetty，ShopHostClient 反向签名回到 ai-shop Tomcat 的 InternalPlatstoreHostController，实际平台库写入目标店 KDS。重复增授只生成一个区间，另一店为零。复跑入口见[跨服务验证脚本](../../../platstore/scripts/bridge-smoke/run.py)。 |

分支验证使用隔离数据。正式切店应保留目标环境的审批记录、银行对账、真实业务端准入与退款结果。已测试的是本地服务接线、事务和幂等，环境验收由实际商户、收款配置和部署决定。
