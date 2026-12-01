# 交接：美业测试实例 .81 联调问题（2026-11-30 起，更新至 2026-12-01）

> 给接手的会话：**先读「当前状态与下一步」**，再按需查后面各节的证据。每条都写了位置与证据。
> 基线：`origin/v2` @ `132218852`；本机 `v2` 另有未推送的 `baa2683f4`、`7545ff0c1`（见下）。.81 运行 `0e8b10d9f`，**尚未包含**这两个提交。

## 当前状态与下一步（2026-12-01）

### 已完成（按提交）

| 提交 | 内容 | 状态 |
|---|---|---|
| `0018e0f0d` | 门店行业改读写统一字典；门店收款就绪改问 near-pay | 已推送，已在 .81（`0e8b10d9f`） |
| `132218852` | 代码与 81 库对账表（[代码与81库对账](../../../deploy/ume/v2-166-release/代码与81库对账/README.md)）与脚本 `backend/scripts/module-db-reconcile.py` | 已推送 |
| `baa2683f4` | 消息改走服务库（新增 `notification` 句柄）；审计、设置、审批改走基础能力库（[TDD-通知与基础能力换句柄](../../technical/TDD-通知与基础能力换句柄.md)） | **未推送，未部署** |
| `7545ff0c1` | 端上下文签发失败带上原始异常、宿主记 `commerce.end_access_unavailable`；美业预约命令登记为「有意用主库」，事务约定守卫转绿 | **未推送，未部署** |

对账复核：挂错句柄 141 → 128。部署 `baa2683f4` 后预期 `GET /biz/message/unread-count` 恢复、审计不再丢（.80/.81 已配 `shop.modules.notification.datasource=service61`）。

### .81 设备重测（12-01 00:57Z，`0e8b10d9f`）

- 已恢复：`/biz/goods`、`/biz/personnel`、`/biz/resources`、门店分类、`/biz/stores/mine`、`/biz/entities`、`/biz/merchant/store-creation-context`、store-setup、`/biz/merchant/payment`。
- 仍失败：`/biz/activities`（营销活动）、`/biz/message/unread-count`（待部署 `baa2683f4`）、1124 `/biz/payment/orders` 70082（门店未同步到 near-pay）。
- 预期内：`plan-status` 403 70006（服务端无此接口，App 自拼）；end-sessions 传 `END_MARKETING` 70006（行业能力端只接了零售）。

### 下一步（用户 12-01：优先把零售与美业核心逻辑做完整，再测试）

| 优先 | 任务 | 依据与要点 |
|---|---|---|
| P0 | **零售、美业核心流程逐条走通**：按需求列出核心流程（零售：商品与库存、收银下单、收款、售后；美业：服务项目、预约与接待、开单与服务执行、收款），每条按「接口 → 服务 → Mapper → 句柄 → 新库表」核对并补齐 | 对账表 `detail.tsv` 可按模块筛；美业功能清单 `docs/technical/美业-功能清单.md`、`美业-依赖库表清单.md`；B 端功能清单 `docs/requirements/B端功能清单.md` |
| P0 | 推送 `baa2683f4`、`7545ff0c1`，按「零售 + 美业」（`beauty-embedded,commerce-embedded,retail-commerce-embedded`）打包部署 .81 | 换包前先看服务器 `run.sh` 与 `releases/`（多会话共用，见下方部署冲突一节）；部署记录写 `deploy/ume/v2-166-release/README.md` |
| P1 | 营销活动迁会员营销库：9 张设计表改绑；28 张旧表与 `mkt_campaign` 老模型按 `TDD-活动与营销活动的合并` 收口；替换「有就拒」价格检查；C 端限时价仍读老模型 | 修 `/biz/activities`；该 TDD 为 9 月草稿，需用户确认 |
| P1 | 行业能力端补齐 `END_SERVICE`、`END_MARKETING` 等 | 需定入口职责码、登记业务端、发布方案；App 侧「非零售门店不申请 `END_RETAIL`」待用户确认 |
| P1 | 门店同步到 near-pay | 需用户定：哪个实例开同步、11 条待投事件重放或人工标记、补 11-24 后新建门店；修 1124 交班結帳 70082 |
| P2 | 打印改走服务库 | 按 [TDD-多数据源与发票打印对齐新库](../../technical/TDD-多数据源与发票打印对齐新库.md) 方案 A：甲类表切新库、乙类留主库，T5 等同事务处改各自提交（用户 12-01 曾点名，后改为先做核心业务） |
| P2 | 会员 `mbr_*`、评价 `rvw_*` → `n_member`；风控、物流、地址 → `n_service` | 会员与订单耦合深，需先写 TDD |
| — | 订单与售后切交易库（簇乙） | 归 [TDD-零售域对齐门店交易库](../../technical/TDD-零售域对齐门店交易库.md)，专用分支一次绑定，**不要单独改绑** |
| — | 收款商户 R8 后续、`sys_dict_item` 唯一键、旧表退役、`.80` 核对、原有失败测试 | 见第五节 B/C/E/F/H 与第六节 |

### 别动 / 注意

- 主工作区有别的会话未提交的文件（`.claude/launch.json`、`TDD-统一订单与开票资料.md`、`TDD-手持收银机后端.md`、`docs/handoff/handheld-pos-backend-2026-11-24/`、`docker-compose.yml`），提交只加自己的文件，不要 `git add` 目录。
- 改 near-pay 配置或重启 nearpay-prod 前先知会其属主会话（ADR-046）；重启让 ume-breakfast 502 约 40 秒。
- 静态对账有误报（运行时改写的预约读表、.81 不运行的内嵌支付等），以对账文档 §一 的边界为准。

## 〇、现状一览

| 接口 / 功能 | 现状 | 说明 |
|---|---|---|
| `GET /biz/merchant/store-setup`（Y03 行业选项） | ✅ 已修、联调通过 | 门店行业改读写统一字典，见 3.1 |
| `GET /biz/stores/mine`、`/biz/entities`、`/biz/merchant/store-creation-context`（Y01 切店、选店页） | ✅ 已修、联调通过 | 门店收款就绪改问 near-pay，见 3.2 |
| `GET /biz/resources`、`GET /biz/personnel`（1124 美业门店） | 🟡 代码应已修复，待设备重测 | 美业分支合入 `0e8b10d9f`，见〇之一 |
| `GET /biz/goods`、`GET /biz/x/beauty/services/{sku}`（有商品的门店） | 🟡 代码应已修复，待设备重测 | `5956ce7a7` 改读会员库；有风险见〇之一 |
| `GET /biz/payment/orders`（1124 交班結帳） | ❌ 70082 | 门店未同步到 near-pay，见五 J |
| `GET /biz/activities`、`GET /biz/message/unread-count` | ❌ 10500 | Mapper 没按新库路由，见五 L |
| `POST /biz/stores/{s}/end-sessions`、`GET /biz/stores/{s}/plan-status` | ⚠️ 70006 属预期，一次 503 未定位 | 见五 M、N |

## 〇之一、2026-12-01 代码 review（基于 `b0ad5ffac`，.81 运行 `0e8b10d9f`）

美业分支（含 `964be1ff1`）已在 `7b4ba0ce8` 与本会话的 `0018e0f0d` 合并，并以 `0e8b10d9f` 部署 .81（见 [交接-v2美业81发布-20261201](../../technical/交接-v2美业81发布-20261201.md)）。
第一节的部署冲突已由此解决。按「接口 → 服务 → Mapper/SQL → 数据源句柄 → .61 库表」逐条核对：

| 接口 | 调用链（当前代码） | 读的表 → 库 | 结论 |
|---|---|---|---|
| `GET /biz/goods` | `BizGoodsController.list` → `MerchantGoodsServiceImpl.list` → `GoodsServiceImpl.list(GoodsQuery)` → `campaignPort.catalogFlashPrices`（第 373 行）→ `CampaignPortRouter` → `MemberBookingCampaigns.requireNoCatalogPrices` | `pmt_activity` → `memberMarketingDataSource`（`n_member`，表在） | 应已修复（`5956ce7a7`）；不再读 `mkt_campaign` |
| `GET /biz/x/beauty/services/{sku}` | 美业报价 → `GoodsQueryPortImpl`（第 333 行）`bookingFlashOffers` → `MemberBookingCampaigns.requireNoApplicablePrices` | 同上 | 应已修复 |
| `GET /biz/resources`、`GET /biz/personnel` | `ResourceServiceImpl`、`PersonnelServiceImpl` 经 `BookingReadTables` 改写 SQL | `rsv_resource`、`rsv_personnel_skill`、`rsv_schedule_rule` → `n_trade_full`（在，1124 有 1 条资源）；`mch_personnel`、`mch_personnel_store` → `n_platform`（在） | 应已修复（随美业分支合入） |
| `GET /biz/activities` | `BizActivityController` → `ActivityServiceImpl.list` → promotion Mapper | `pmt_activity` → **主库 `n_platform`（不存在）** | **未修**：`ai.neargo.shop.promotion` 不在任何 `@MapperScan` 句柄内（`ModuleMapperScanConfig` 只把 `product` 的 `MemberMarketingTableMapper` 绑到会员营销库）；promotion 37 张表里 23 张新库没有，需按新模型改 |
| `GET /biz/message/unread-count` | `BizMessageController.unreadCount` → `MessageServiceImpl.paymentUnreadScopes` → `MessageMappers` | `notify_message` → **主库（不存在）**，设计在 `n_service`（在，26 行） | **未修**：`ai.neargo.shop.message` 没绑服务库；另缺 `msg_faq`、`notify_stored_value_task`、`notify_ticket` |
| `GET /biz/payment/orders`（1124） | `RemoteBizPaymentAppService` → near-pay `payment-orders/search` → `LocalPaymentStoreResolver.resolveForRead` | near-pay `pay_store_projection`：1124 仍 0 行 | **未修**：门店同步关闭（五 J），非代码问题 |
| `POST /biz/stores/{s}/end-sessions` | `CommerceEndController.issue` → `@perm.canBiz(entryDuty(endCode))` | — | 未变：`entitlementForEnd` 仍只认 `BIZ_APP`/`APP_POS`/`END_RETAIL`，`END_MARKETING` 70006（五 N） |

**设备重测（12-01 00:57–00:59Z，`0e8b10d9f`，1124）**：`/biz/goods`、`/biz/personnel`、`/biz/resources`、`/biz/store/{s}/categories`、`/biz/stores/mine`、`/biz/merchant/store-setup`、`/biz/merchant/payment` 全部恢复；
`/biz/activities`、`/biz/message/unread-count` 仍 10500，1124 `/biz/payment/orders` 仍 70082，与 review 预期一致。Y03 打开正常（未提交建店）；Y01 切店被 App「請先交班再切換門店」拦住（App 规则）。

review 发现的风险：

1. **价格检查是「有就拒」**：`MemberBookingCampaigns.requireNoPrices` 只要会员库里存在一条可能生效的 `PRICE` 活动（含平台级：`owner` 空、`entity_no` 空或非 `MERCHANT`）就抛 `CHECKOUT_DEPENDENCY_UNAVAILABLE`，商品列表与美业报价整页失败。
   现在 `n_member.pmt_activity` 5 行都属 1121 且价格类已 `ENDED`，暂不触发；一旦有商家或平台建了进行中的特价，相关门店（平台级则全部门店）的商品页都会失败。新模型限时价没接上前是有意的保守做法，需在活动重构时替换。
2. **其余 `flashPrices` 调用仍走老模型**：`GoodsServiceImpl` 第 177、205、516、546、712 行（热门、内容位、商品详情、SKU）与 `GoodsQueryPortImpl` 第 337 行（非预约下单）调 `CampaignPortRouter.flashPrices/flashOffers`，
   其中 `priceOffers` 先调 `legacy.flashPrices` → `mkt_campaign`（主库不存在）。B 端列表已绕开，但 C 端详情、热门、普通下单在新库上仍会 10500。
3. ~~预约命令的事务挂错了管理器~~ **更正（12-01）**：`RsvCommandCompletion`、`RsvResourceCreateStore`、`RsvCommandAcceptance` 是**有意**用主库 `dataSource` 与主库事务管理器 ——
   主库连接加带库名的 `n_trade_full.rsv_*`，人员锁、防重回执与预约写在同一连接、同一事务里原子提交（TDD-零售域对齐门店交易库 §2.0；前提是主库与交易库同实例，.61 满足）。
   不是缺陷；已在 `ModuleTxManagerConventionTest` 的「有意用主库」名单登记并写明理由，守卫转绿。
4. **end-sessions 503 的来由**：00:57:57、00:57:58Z 两次 503（推断为 `END_RETAIL`），随后 00:57:59Z 一次 70006（推断为 `END_MARKETING`）。
   `EndAccessService.issueEndContext` 外层 `guarded` 把任何 `RuntimeException`（含 SQL 错误）转成 `CHECK_UNAVAILABLE` 且**不打日志**，所以 503 没有堆栈；
   `JdbcEndAccessRepository` 遇到「`NORMAL` 授权但订阅期不合格」也主动回 `CHECK_UNAVAILABLE`。1124 只有 `END_BIZ_APP`、`END_SERVICE` 两条 `NORMAL` 端授权（订阅期均 `NORMAL`），没有 `END_RETAIL`，
   正确结果应是无权/功能不可用而非 503。要定位具体哪一步抛异常，需先让 `guarded` 记录被转换的异常；App 侧复核（12-01）：App 没有 `END_SERVICE`/`END_BIZ_APP`，只按入口申请 `END_RETAIL`（`core/catalog` `RemoteCatalog.kt:60` 读库存余额，及商品管理、库存、团购取货、库存单据共 4 处）和 `END_MARKETING`（会员、人群、活动 3 处），不看门店行业；
   所以美业门店进收银页也会申请 `END_RETAIL`，即这次 503 的来源。`RemoteCatalog` 读库存余额失败降级为 null，商品列表不受影响，目前无用户可见后果。
   App 会话拟：非零售门店不再申请 `END_RETAIL`，待服务端认 `END_SERVICE` 且设计定下美业用哪个端后再接（待用户确认）。
5. **审计日志全部写丢**：`AuditLogPortImpl` 经 `PlatformMappers.AuditLogMapper` 写 `n_platform.sys_audit_log`（不存在），设计在 `n_common`（审计组）。写失败被捕获只记 `audit.write_failed`，业务继续，
   重测期间 `BIZ_PAY_VIEW` 等审计全部丢失。属 TDD-基础能力库对齐「审计组」未收口。
6. **两套库路由不完整是同一类根因**：本次排查到的 10500 全部是「代码按旧单库读表，而 .81 主库是新设计库」。已收的有统一字典、收款商户、预约资源、商品营销价；未收的有 promotion、message、`mkt_campaign` 老模型、`sys_industry`（发布交接称已修）。建议按 ADR-066 列一张「模块 → 句柄 → 表在不在」的对账，一次补齐，而不是按联调报错逐个修。**已完成**：[代码与81库对账](../../../deploy/ume/v2-166-release/代码与81库对账/README.md)（141 处挂错句柄、428 处旧表，含修复顺序）。

## 一、⚠️ 部署冲突（已于 12-01 由美业分支合并解决，以下为当时记录）

- 本会话 14:07Z 第一次换包前，.81 跑的是**别的会话**在 11-30 11:23Z 部署的 `releases/shop-app-v2-964be1ff1-execution-reservation-proof-beauty.jar`
  （之前还有 `5956ce7a7-catalog-display`、`f2c9ba23c-workorder-tasks`、`b0f2b643d-canonical-walkin` 等），不是旧副本里写的 `5566dde78`。
  那个会话改过服务器 `run.sh` 十几次（备份 `run.sh.pre-rsv.*`、`pre-dictionary.*`），第 11 行加了预约参数
  （`--shop.booking.rsv-canonical.enabled=true`、`--shop.beauty.booking.canonical-marketing=true`、`--shop.booking.rsv-read.*`、`--shop.datasources.trade61.url=$DB/n_trade_full$Q` 等）。
  仓库副本 [beauty81/run.sh](../../../deploy/ume/v2-166-release/beauty81/run.sh) 本次已按服务器实际内容同步。
- `964be1ff1` 等提交不在 `origin` 任何分支、也不在本机任何 git 仓库里，本会话的包（基于 `116f9611e`）不含那批改动。
  本会话只改了 `run.sh` 的 `JAR=`、发布标签、加了 near-pay 回落地址，第 11 行保留。
- 核对（只读）：两份 `run.sh` 数据源参数完全相同。从两个 JAR 取类对比：
  - `CampaignPortImpl` 字节相同 → `/biz/goods`、美业服务报价的 10500 在原包下同样会出现，**不是回退**；
  - `ResourceServiceImpl`、`PersonnelServiceImpl` 原包多了 `BookingReadTables`、`RsvResourceCreateStore`（配合 `rsv-*` 参数读新预约表）
    → **`/biz/resources`、`/biz/personnel` 的 10500 是本会话换包造成的回退**（现在退回读旧表 `n_trade_full.mch_resource`、`mch_personnel_skill`）。
- 处理二选一，**待用户定**：
  1. 找到 `964be1ff1` 的作者，把本次提交合进他的分支再打包（推荐，两边功能都保留）；
  2. 回退原包：`sudo cp /data0/app/ai-shop-v2-beauty/run.sh.before-dict-20261130 /data0/app/ai-shop-v2-beauty/run.sh && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`
     （资源、人员恢复；`store-setup` 与 Y01 那几个接口回到 10500）。

## 二、背景

- 手持收银 App（Android，pocket 仓库）联调 `https://tw.neargo.ai/shop-api-v2-beauty`（166 nginx → `192.168.3.81:18190`，容器 `ai-shop-v2-beauty`），
  账号 `oscar@umeshop.ai`。该账号是两个主体的店主：`MUME02380159443150569472`（創科系統有限公司，门店 `ST2611247EB2YDAA8E` Oscar Beauty QA 1124）、
  `MUME88600253990002308`（李昱達，待補證照；ume早餐店、ume咖啡廳、Oscar Retail QA 1121）。
  联调记录：`/Users/neargo2026/work/ai/pocket/docs/建店与切店联调记录-2026-11-30.md`。
- `10500` = `ErrorCode.INTERNAL_ERROR`：`GlobalExceptionHandler.onAny` 对未处理异常一律 HTTP 200 + `code=10500`（全局约定），App 显示成 `http_503` 是客户端映射。
  服务端 `rid` 与 App 追踪号不是一套，查日志按路径与时间。日志：`ssh ... ume@192.168.3.81 'sudo docker logs --since 30m ai-shop-v2-beauty'`。
- 库：主库 `n_platform`；公共能力 `common` → `n_common`；行业 → `n_industry`；会员营销 → `n_member`；交易 `trade61` → `n_trade_full`（第 11 行覆盖）。
- 部署与网络改动逐条登记在 [deploy/ume/v2-166-release/README.md](../../../deploy/ume/v2-166-release/README.md) 末尾，均有回退命令。

## 三、已完成

### 3.1 门店行业改读写统一字典（`store-setup`）

- 根因：`DictionaryCatalogImpl.storeIndustries` 读 `n_platform.sys_store_industry`，新库没有；新设计并入 `n_common.sys_dict_item`（`BUSINESS_TYPE`）。
- 设计：[TDD-基础能力库对齐 §2.2「1b 续二」](../../technical/TDD-基础能力库对齐.md)（K4/K5）。
- 改动：`BUSINESS_TYPE` 来源换成 `shop-core` `platform/port/BusinessTypeDictionarySource`（`commonJdbcTemplate` 读 `sys_dict_item`）；子行业的经营类型取上级
  （修掉子行业把自身编码当经营类型的缺陷）；运营端「门店行业」只维护子行业（`platform/impl/StoreIndustryAdminServiceImpl`，`commonTxManager`），顶层归商城；
  单库部署迁移 `V726__sys_dict_item_business_type.sql`（建表 + 回填，旧表不删）；ops-web 门店行业页同步。
- 验证：shop-core 3 个测试类、shop-app 相关回归与守卫通过；V726 在一次性 MySQL 9.7 容器重放通过；联调确认零售 10 个、美業 10 个业态。

### 3.2 门店收款就绪改问 near-pay（Y01、选店页）

- 根因：三个接口共用 `MerchantEntityServiceImpl.assemble` → `StoreAdminServiceImpl.list` → `CollectingMerchants.active`，读 `n_platform.mch_payment_merchant`，
  新库没有；只为算门店 `payReady`。新设计并入支付库 `pay_merchant`，归 near-pay（商户域评审 R8，用户 11-30「按照推荐执行」）。
- 设计：[TDD-门店收款就绪改问near-pay](../../technical/TDD-门店收款就绪改问near-pay.md)（P1–P5）。
- 改动：新增 spi `CollectingAccountPort`；独立部署 `payclient/port/RemoteCollectingAccountPort` 调 near-pay
  `GET /internal/pay/v1/biz/entities/{entityNo}/channel-accounts?sourceScope=MAIN`，「可收款」= 渠道 `ENABLED` 且账户 `ACTIVE`（`EntityChannelAccount.live()`）；
  无支付商户为空、不回退旧表；进程内部署 `merchant/port/LocalCollectingAccountPort` 照旧读旧表。
- 网络（用户批准）：.80 防火墙 `NEARPAY_PROD` 放行 .81；near-pay v2 会话把 `192.168.3.81/32` 加进 `shop.pay.guard.internal.allowed-ips` 并于 15:03Z 重启 nearpay-prod。
  ai-shop 经 Nacos 找 near-pay（实例 `192.168.3.80:18093`），`shop.services.targets.pay` 只是回落值。ADR-046 的知会 Oscar 会话由用户转告。
- 验证：`RemoteCollectingAccountPortTest` 3/3、`LocalCollectingAccountPortTest`、`StoreAndStaffFlowTest` 16/16 等通过；15:04Z 起 `/biz/stores/mine` 正常，联调确认 Y01 列出 4 家店、选店页正常。

## 四、约定与禁区

- near-pay 配置归 Oscar 会话（ADR-046）：改 `cloud.properties` 或重启 nearpay-prod 前先知会并等回复；重启让线上 ume-breakfast H5 502 约 40 秒。
- 不要用转发让 .81 的请求伪装成 near-pay 本机来源（绕过别人管理的白名单）。
- .81 是多个会话共用的测试实例：换包前先看服务器上 `run.sh` 与 `releases/` 的最新状态，别只信仓库副本。

## 五、待处理

| # | 问题 | 现状与证据 | 方向 |
|---|---|---|---|
| 冲突 | `/biz/resources`、`/biz/personnel` 回退 | 见第一节 | 用户定：合包或回退 |
| B | `CollectingMerchants` 其余读写仍走旧表 `mch_payment_merchant` | 运营进件看板 `pageForOps`、准入 `AdmissionServiceImpl`、小微额度 `addQuotaUsed`、结算口径（`MerchantPortImpl`）、默认进件行写入、改门店收款号的「本店可用」校验（`StoreAdminServiceImpl` 约 330 行）；另有 `ManagementScopeServiceImpl`、`PaymentMerchantScopeServiceImpl`、`ManagementQueryServiceImpl`、`MerchantGovernServiceImpl`、`DataScopeRegistration` | R8 后续，按 K 的评估逐项改 |
| C | 主体页渠道列表在 near-pay 无支付商户时回退旧表 | `MerchantChannelListing.list`（TDD-门店代码与商户渠道展示 C4） | 独立部署不回退 |
| K | near-pay 侧评估（near-pay v2 会话，只读） | near-pay 仓库 `docs/technical/ai-shop-旧收款商户表迁移评估-2026-11-30.md`：进件看板交 near-pay 运营端；准入用 `live()` 与 `merchantNo` 非空；小微额度由 near-pay 支付成功时累加拦截（需新做，口径待定）；`channel-accounts` 补 `fee_bearer`、`settle_cycle`、`invoice_capable` 与账户作用域；删默认进件行写入与渠道列表回退 | near-pay 侧第 3、4、5 项待用户确认排期 |
| J | **门店未同步到 near-pay → 读支付单 70082** | `GET /biz/payment/orders`（1124）返回 `PAY_FORBIDDEN`：near-pay `LocalPaymentStoreResolver` 要求门店在 `pay_store_projection`（`n_pay_rt34_merchant_p`）里；1124 于 11-24 13:00 建，投影最后更新 11-24 10:59。.80、.81 都是 `shop.nearpay.store-sync.enabled=false`，`POST /ops/stores/nearpay-sync` 关闭时直接返回 `enabled=false`；该店另有 1 条 FAILED 待投事件 | 用户定在哪个实例开门店同步、11 条待投事件重放还是人工标记，再补 11-24 后新建门店 |
| L | **代码没按新库读表：营销、消息** | `/biz/activities` 读 `n_platform.pmt_activity`（设计在 `n_member`）；`/biz/message/unread-count` 读 `n_platform.notify_message`（设计在 `n_service`）；`/biz/goods` 与美业服务报价经 `CampaignPortImpl.flashPrices` 读 `mkt_campaign`（非设计表，设计并入 `pmt_activity` 作活动类型）。`MEMBER_MARKETING_MAPPER_PATTERN` 只覆盖 `pay.mapper.entitlement/storedvalue`；`ai.neargo.shop.message` 不在 notification 句柄内；`pmt_activity_goods/rule/audience` 是非设计表 | 按 ADR-066 把 promotion、marketing、message 的 Mapper 收到对应句柄，非设计表按设计改模型 |
| N | 行业能力端只接了零售 | App `EndContext` 传 `END_RETAIL`（4 处）、`END_MARKETING`（3 处），`clientId=biz-app`；`CommerceRoutePolicy` 只认 `BIZ_APP`/`APP_POS`/`END_RETAIL`（`db422adeb`），其余 70006。设计 [TDD-B端门店功能矩阵与方案准入 §4-4](../../technical/TDD-B端门店功能矩阵与方案准入.md) 要求认 `END_RETAIL/FNB/SERVICE/MARKETING/CHAIN`；营销端职责码未定（`biz:customer` / `biz:campaign`）；`END_MARKETING` 为 PRO 起权益且 .81 未登记营销业务端 | 用户定是否排期补齐 |
| M | end-sessions 503、plan-status 403 | 15:14:11Z 一次 503 + 10500：签发端上下文时主动回「检查不可用」，无堆栈；待 App debug 包打出 endCode 复现（怀疑零售端签发时权益检查不可用，.81 商城模块关闭，未证实）。`plan-status` 在 ai-shop 不存在，门店准入关闭未登记路由 → 403 70006，App `StorePlan` 缺接口时自拼，属预期 | 503 待复现；`plan-status` 是否提供需另提需求 |
| D | 进件行业 `sys_industry` 在 `n_platform` 也不存在 | `OnboardIndustryDictionarySource` 读它；`n_common.sys_dict_item` 已有 `ONBOARD_INDUSTRY` 7 行 | 照 3.1 换来源 |
| E | `sys_dict_item` 业务唯一键 | 设计注释「同一字典类型内唯一」，DDL 未建；.61 上有设计外 `uk_payment_directory_id`；现由父项行锁串行 | TDD-基础能力库对齐 §3 Q4 |
| F | 旧表 `sys_store_industry` 退役 | 代码已不读写 | 回滚窗口后另起迁移 |
| G | 门店列表多一次远程调用；near-pay 不可达时门店列表、主体、建店上下文一起失败 | 三者共用 `assemble` | 拆开需给 `StoreVO` 定「未知」语义（契约变更） |
| H | .80 `ai-shop-v2` 是否同样缺表 | 同用 `n_platform`，推测相同；.80 服务跑在独立 docker（`/data0/app/ai-shop-v2/runtime/docker/docker -H unix:///run/aishop-docker.sock`） | 只读查日志确认 |
| I | App 侧 | 联调完成后 App 重新打包（联调会话负责）；「門店管理」菜单与店名下拉两入口权限判断不一致 | App 会话 |

## 六、会干扰验证、但与本次无关

- `ArchitectureTest.noFullyQualifiedReferences` 在 HEAD 上已失败（`PaymentCollection*`、`MallGateSubject`、`PaymentReadRouter`）。
- `CommerceStoreCreationFlowTest` 原生用例（需 `COMMERCE_MYSQL_URL`）在 HEAD 上起不来：手工装配缺 `MerchantReviewRatingQuery`、`CategoryLicenseStore` 等。
- 本机 `ops-web/node_modules` 缺 `opencc-js`，`system.test.ts` 装载失败、`tsc` 报同名错。
- shop-core/shop-app 单模块跑测试要带 `-am`，否则用 `~/.m2` 旧 jar。
- 共享工作区：主工作区同时有别的会话未提交的改动，提交只加本次文件；本次两个包都在临时 worktree 里只叠加本次改动构建。

## 七、本次提交包含

- 门店行业：`shop-base` `spi/dict/{DictItem,DictionaryPort}`；`shop-core` `platform/{StoreIndustryAdminService, impl/StoreIndustryAdminServiceImpl, port/BusinessTypeDictionarySource, port/DictItemNames}`；
  删 `shop-merchant` 旧件（`SysStoreIndustry`、`SysStoreIndustryMapper`、`StoreIndustryDictionarySource`、旧 `StoreIndustryAdminService(Impl)`）；`OpsStoreIndustryController`；
  `V726__sys_dict_item_business_type.sql`；测试、守卫与 `schema-test.sql`（生成）；ops-web 门店行业页、类型、mock 与测试。
- 收款就绪：`shop-base` `spi/pay/CollectingAccountPort`；`pay-domain` `PayBizInternalApi`（`live()`）；`shop-gateway` `payclient/{MerchantChannelListing, impl/RemoteBizPaymentAppService, port/RemoteCollectingAccountPort}`；
  `shop-merchant` `{port/LocalCollectingAccountPort, service/impl/StoreAdminServiceImpl}`；对应测试与两处原生测试的构造参数。
- 文档：`TDD-基础能力库对齐`（1b 续二）、`TDD-门店收款就绪改问near-pay`、`deploy/ume/v2-166-release/{README.md, beauty81/run.sh}`、本文。
