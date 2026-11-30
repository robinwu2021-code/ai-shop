# 交接：美业测试实例 .81 联调问题（2026-11-30）

> 给接手的会话：先读「〇、现状一览」和「一、部署冲突」，再按「五、待处理」挑任务。每条都写了位置与证据。
> 代码与文档已提交到 `v2`（基于 `116f9611e`，提交说明见 `git log`）；**未推送**时以本机 `v2` 为准。

## 〇、现状一览

| 接口 / 功能 | 现状 | 说明 |
|---|---|---|
| `GET /biz/merchant/store-setup`（Y03 行业选项） | ✅ 已修、联调通过 | 门店行业改读写统一字典，见 3.1 |
| `GET /biz/stores/mine`、`/biz/entities`、`/biz/merchant/store-creation-context`（Y01 切店、选店页） | ✅ 已修、联调通过 | 门店收款就绪改问 near-pay，见 3.2 |
| `GET /biz/resources`、`GET /biz/personnel`（1124 美业门店） | ❌ **本会话换包造成的回退** | 见第一节，待用户定回退或合包 |
| `GET /biz/goods`、`GET /biz/x/beauty/services/{sku}`（有商品的门店） | ❌ 原包同样失败 | 缺 `mkt_campaign`，见五 L |
| `GET /biz/payment/orders`（1124 交班結帳） | ❌ 70082 | 门店未同步到 near-pay，见五 J |
| `GET /biz/activities`、`GET /biz/message/unread-count` | ❌ 10500 | Mapper 没按新库路由，见五 L |
| `POST /biz/stores/{s}/end-sessions`、`GET /biz/stores/{s}/plan-status` | ⚠️ 70006 属预期，一次 503 未定位 | 见五 M、N |

## 一、⚠️ 部署冲突（最先读）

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
