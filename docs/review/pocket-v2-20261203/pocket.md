# Pocket 与 v2 的功能、方案和离线对齐

核对基线为 ai-shop v2 的 `25876047b66053eb9a664e81e75a0e7a918905ee` 与 Pocket 的 `1d020b25ea9dfbf31c32cb4c66aa6411c1b8c15e`。Pocket 工作区有并发改动，以下数据使用已提交快照。核对范围包括生产代码、正式/调试装配、产品矩阵与网关别名。未使用真实门店、支付渠道、电子发票账号或手持机执行端到端交易。

## 读表

| 要查的问题 | 结果与入口 |
|---|---|
| 某行业的某项功能能做多少 | [162 条行业功能](pocket-features.tsv)，按原表保留纯收款 21、零售 52、美业 45、餐饮 44 条，以及套餐、离线条件、Pocket 页面、v2 对应操作或候选入口和源码。 |
| 某个套餐能看到哪些入口 | [37 项功能码](pocket-plans.tsv)，含四个行业起始档、客户端期望的后端码、v2 真实功能注册与业务端权益。 |
| 哪些操作依赖店长授权 | [24 项角色操作](pocket-roles.tsv)，列出四个系统角色默认值、Pocket 的远程码映射与 v2 常量。后端逐资源准入仍由相应接口控制。 |
| 页面如何走到远程调用 | [页面与资源](pocket-pages.tsv)，覆盖 219 个 PageIndex 页面、6 条未编号路由、6 个系统资源及 9 个仅在历史页面核查中识别的编号。 |
| Android 正在使用哪些路由 | [223 个静态 API 模板](pocket-calls.tsv)来自 282 个调用点，130 个登记页有关联，89 个登记页未关联。页面到仓库的静态搜索会把多种实现同时算入，也可能漏掉回调传入的请求。 |
| 哪些动作来自历史需求、候选适配器或外部服务 | [341 项动作](pocket-operations.tsv)沿用 Pocket 自有评审的操作、服务与历史装配结论，另按方法和路径复查本次 v2。覆盖独立 AppOps/N5 等。历史状态只说明该次 Pocket 评审，当前组装与契约以对应提交源码为准。 |
| 参考路由最终落在哪里 | [路由与源码全表](api.tsv)可按方法与路径复核。功能表列出相关接口，若为候选，核对结论中明确端侧缺口；同名读写接口需按动作选用。 |

行业真源为 Pocket [行业 × 套餐 × 离线](../../../../pocket/docs/NearShop-Pocket功能清单-行业套餐离线-2026-11-30.md)第 1–4 节，覆盖 123 种不同功能表述，同一功能跨行业按各自条件列行。状态按复合行取保守结论，共 39 行已见调用、67 行部分、35 行端侧待接、14 行本机、4 行产品待定、2 行待核实、1 行设备依赖。“已见调用”表示已有对应客户端动作与服务端声明，未验证该行的每个业务分支。套餐真源另见 [Pocket 套餐清单](../../../../pocket/docs/NearShop-Pocket套餐清单-2026-11-30.md)。

## 优先处理的跨仓缺口

| 范围 | 已核对的差异 | 验收条件 |
|---|---|---|
| D03 离线订单导入 | 223 个默认模板中，222 个匹配 v2 声明，唯一缺项为 `POST /biz/store-orders/offline-import`。只统计具体 HTTP handler 或生效别名；库存和美业的五组动态动作按客户端分支展开。99 个可切换模板的所有新分支均命中。7 个仅新路径模板中，方案状态、名册及四类快照均有入口。 | 离线收现一单后重连，原本机单号能拿到唯一服务端订单号。重复请求、30 天边界、未来 5 分钟、卡类商品拒收、跨店与冲突处理分别留证。[Pocket 导入请求](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/remote/RemoteApis.kt) · [v2 门店单](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizStoreOrderController.java) |
| D03 收款登记与旧单认领 | Pocket 的离线收款体固定含 `receivedMinor`、`staffId`。v2 的 `RecordBody` 会拒绝所有未知字段。Pocket 按 `idempotencyKey` 查单对象，v2 GET 未绑定该参数且返回 `RecordPage(items,nextCursor)`。`OTHER` 与 `receivedAt` 已在 v2 范围内。此差异针对离线/其他付款适配器；H09 在线现金另组请求。 | 用真实形状核对 JSON、响应及幂等语义，覆盖现金、其他付款、服务成功后回包丢失与旧单认领。[Pocket DTO](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendApis.kt) · [v2 建档、列表及退款](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOfflineRecordController.java) |
| D03 会员与开票 | 离线会员请求含 `clientMemberNo/onDuplicate/welcomeGift`，v2 的 `EnrollReq` 使用手机号、备注、标签、门店；重复录入会查回既有会员。离线发票 DTO 用顶层 `carrier/buyerTaxId`，v2 从 `buyer.carrierType/carrierId/taxId` 读买受人，缺 buyer 时按消费者处理。 | 用重复手机号及带载具/统编的真实样例验证。确认线上会员别名、入会礼、买受人资料和离线原单的关联。[会员录入](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberController.java) · [开票入口](../../../backend/invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/api/biz/BizInvoiceController.java) |
| 方案升级后入口 | 37 项中 26 项有同码枚举，5 项客户端无独立后端码。另 6 项成长码缺席：STORED_VALUE、MEMBER_REACH、ONLINE_ORDER、ONLINE_BOOKING、SCAN_ORDER、REPORT_ADV。Pocket 成功拉取功能清单后以码是否出现在可用集合判断入口。部分 v2 领域接口已实现，购买成长版仍可能显示锁或升级提示。 | 分别用已购成长、连锁、专业版本门店读取功能响应，并验证菜单是否可用。权限不足、已过期、未购买分场景检查。[服务端功能枚举](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/feature/StoreFeature.java) · [Pocket 菜单判定](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/HomeFeatureAccess.kt) |
| 员工离线与权限 | H02 员工名册登录入口和正式 S01 锁屏使用不同流程。正式包名册开关关闭，S01 账号 PIN 解锁依赖在线校验。S02 店长授权在机上校验。24 个动作中 6 个（改价、折扣、退菜、收款、赠送、并台）按端侧默认处理；设置/作废发票在角色映射中均写为 `biz:finance`，v2 实际分用 `biz:invoice:setup/void`。 | 已开通设备首次下载名册后断网，分别验证登录、锁屏、授权、跨店撤销；核对角色编辑后实际可发起的开票操作。[Pocket PIN 专项说明](../../../../pocket/docs/NearShop-Pocket-PIN逻辑-2026-12-02.md) · [角色映射](../../../../pocket/android/feature/auth/src/main/kotlin/ai/neargo/pos/feature/auth/perm/RemoteRolePerms.kt) · [v2 操作权限](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/feature/StoreFeatureMatrix.java) |
| 零售扣库存 | 在线现金流程调用线下销售失败后，Pocket `simpleStock` 可能根据本机旧余额提交绝对库存。若两台手持机都从 10 件各售 1 件，同一旧余额可被重复覆盖成 9。 | 对含两个设备、应答丢失、业务拒绝三组案例核对最终余额与流水。[Pocket 现金收银](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/RemoteCheckout.kt) |
| 餐饮和连锁 | v2 已提供桌台、点餐、转并台、出品、预订、总部下发等接口。正式 DineRepository 和 Chain/ChainHqRepository 装配为 Unavailable。餐饮菜单快照及 D03 沽清补传有专用实现，需单独计入。 | 逐步核对桌单到收款到回写、总部派发到门店应用，确认正式构建使用了对应适配器。[Pocket 餐饮装配](../../../../pocket/android/feature/dine/src/main/kotlin/ai/neargo/pos/feature/dine/Dine.kt) · [Pocket 连锁装配](../../../../pocket/android/feature/chain/src/main/kotlin/ai/neargo/pos/feature/chain/Chain.kt) |
| 美业、成长业务 | 预约/现场开单/工单与排班已有远端操作。停约、定义编辑、疗程卡购退、服务提成完整性仍有缺口。储值、线上订单、进阶报表等正式适配器缺失或部分未接，按功能行区分。 | 对照正式装配和业务回执验证，特别区分读服务定义与发布版本、查排班报表与结算提成、查卡与售卡退款。[Pocket 页面逐动作评审](../../../../pocket/docs/review/pages.md) |

## 套餐和离线条件

- Pocket 展示纯收款基础版与行业门店专业、成长、连锁三档，按店订阅，月/年价格和额度取经营配置。v2 的行业目录保留 FREE、BASE 及旧目录分支；发布时按经营类型校验，并以目录、当前权益、订阅、员工权限和收款开通情况计算功能。仅凭档位同名不能证明实际授权。v2 plan-status 给出当前店员工用量，未返回设备用量和配额，不能据此证明完整额度限制。[v2 目录档位](../../../backend/commerce/commerce-api/src/main/java/ai/neargo/commerce/api/common/PlanTier.java) · [v2 方案状态](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizFoundationController.java)
- 离线运营的前提是设备已联网开通并持有该店快照。端上区分本机、补传、只读、草稿及禁止操作；日结在存在待同步记录时阻断。端代码有 20 天告警、30 天期限和未来 5 分钟容差。导入端点缺失，因此这三个数字只可作为当前产品与客户端边界。四类快照按账号权限与所选门店读取，有游标与最终 syncToken。[Pocket 离线规则](../../../../pocket/android/core/sync/src/main/kotlin/ai/neargo/pos/core/sync/OfflineRules.kt) · [v2 快照](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStoreSyncController.java)
- 产品源仍保留七项待确认，包括离线现金退款范围、重复手机号合并、餐饮多机离线、金额上限、沽清本机生效、盘点草稿和员工停用传播。端上已有部分默认行为，例如本机离线现金单可排队退款、超过单笔门槛需授权；这些默认值与最终运营规则应分别核实。[行业功能清单 §6](../../../../pocket/docs/NearShop-Pocket功能清单-行业套餐离线-2026-11-30.md)
