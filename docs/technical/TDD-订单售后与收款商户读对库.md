# TDD-订单售后与收款商户读对库：修 .81 实测出的两组 P0

> 状态：已实现，未部署（2026-12-22）· 档位：1（新增模块句柄 `shop.modules.logistics.datasource`；`/ops/merchants` 的 `settleAccountReady` 改为可空）
> 依据：[原剩余任务总表，现为交接清单附录](非餐饮-交接清单-2026-12-23.md) §2.3.1 的 P0「订单与售后」「商家列表与收款商户」，用户 2026-12-22「开始修」。
> 既有决定（本文照做，不重新讨论）：
> 收款商户以支付服务为准（商户域评审 R8）；没有支付商户时不读本地进件表（[TDD-B端接口新分库10500修复](TDD-B端接口新分库10500修复.md) D2 = A）；
> 支付服务没有接口的能力报 `PAY_STANDALONE_UNAVAILABLE`，不走本地库（[TDD-主应用只用独立支付服务](TDD-主应用只用独立支付服务.md) R2）；
> 多渠道订阅、快递 100 订阅尝试在设计里已并进运单，不建旧表（`数据库设计/字段/12-平台服务库.md`）。
> **不建表、不改库，不写 .61。**

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 绑 `shop.modules.logistics.datasource=<服务库数据源>`，Then 运单、轨迹、承运商编码的 Mapper、手写 SQL 与事务都在服务库 | 物流句柄 |
| AC2 | Given 不绑，Then 行为不变（主库） | 未绑定指主库 |
| AC3 | Given 积分抵扣与积分退款三张表不存在，When 看售后列表 / 详情、核准、退款入账，Then 按「没有积分」处理，不报错 | `AbsentTables` |
| AC4 | Given 上述表存在，Then SQL 一个字都不变 | 同上 |
| AC5 | Given 不存在的表，When 往里写，Then 照样报错 | 只改写读，不改写写入目标 |
| AC6 | Given `ord_invoice_request` 不存在，When 看线上订单详情，Then 开票申请为空，其余正常 | `AbsentTables` |
| AC7 | Given 物流日志、预检缓存、推送留痕表不存在，When 查物流，Then 跳过留痕；快递 100 主动查询因为没法限次而不发起 | `WaybillUpdateAudit` 等 |
| AC8 | Given 主体在支付服务有渠道账户，When 商家列表、门店经营方式、收款号解析，Then 结果来自支付服务 | `RemoteCollectingMerchants` |
| AC9 | Given 支付服务不可达，When 看商家列表，Then 列表照常显示，这一列显示「暂时查不到」，不显示成「未报备」 | `settleReady` 批量查询 |
| AC10 | 支付服务没有接口的：进件看板、改额度 → 70135；额度列表 → 空；开店时的进件占位、额度累加 → 不做（由支付服务自己管） | `managedHere()` |
| AC12 | Given 售后单还没核定金额（正式库 `approved_minor` 必填、默认 0），When 商家核准，Then 按申请金额退，不按 0 元算 | `OrdAfterSale.getApprovedMinor` |
| AC11 | 品牌管理的收款商户授权：判断「这个收款号是不是这位老板名下主体的」改问支付服务 | `ManagementScopeServiceImpl` |

## §1 设计

### 1.1 物流句柄

新模块 `logistics`，与通知、风控同在服务库。`ai.neargo.shop.logistics.mapper` 整包绑到它，全局扫描排除这个包。
物流域的 `@Transactional`、`TransactionTemplate`、`JdbcTemplate` 都点名这个句柄。

运单和事件不再同事务：运单先写，事件由 `OutboxEventBus` 写发件箱。登记处理者本来就可以重放（按业务单号查到已有运单就不再新建），
中途失败由发件箱重试补上，符合「状态加补偿」。

### 1.2 `AbsentTables`：没建的可选表读作空表

- 名单写死在代码里，名单外的缺表照旧报错。最初是这 10 张，现在以 `AbsentTables` 为准：
  - 积分：`ord_points_binding`、`ord_points_refund_execution`、`ord_points_refund_binding`
  - 旧券：`mkt_user_coupon`、`pmt_user_coupon`、`ord_legacy_coupon_checkout`（售后列表要查「会退回哪张券」，正式库没有旧券）
  - 发货单 `ord_shipment`：设计里已并进运单。查询按「没发过货」处理；快递发货后来改成不写它，见 [TDD-快递发货改写运单](TDD-快递发货改写运单.md)
  - 旧开票申请 `ord_invoice_request`；物流订阅 `lgs_channel_subscription`、`lgs_kd100_sub_attempt`
- 2026-12-24 又加两张：
  - `mch_admission_policy`（按法律形式配的准入限制）：没配就不限制，与 `AdmissionPortImpl` 原来的约定一样。填了 `legal_form` 的主体每次下单都查它。
  - `cmt_community`（小区目录）：查不到名字就显示编号。服务范围里有小区的店，打开、保存门店资料都要读它。
- `ord_ent_order_use`（订单用券的登记）**不走这份名单**：线上发起付款时还要往 `ord_ent_payment_seal` 写一行，只当空表读仍然付不了。
  改成 `EntitlementOrderUseServiceImpl` 先看登记表建没建，没建就不可能有单用过券，发起付款、付款确认、取消、关单都跳过这一步。真要用券时照旧写表，会报缺表。
- MyBatis 内部拦截器在 `beforePrepare` 用当前连接查一次元数据（每库每表只查一次，结果记住），不存在时把 `FROM / JOIN <表>` 换成同列的空子查询，并记一条 WARN。
- `INSERT INTO`、`UPDATE <表>` 不改写，写入仍报「表不存在」。
- 建表后要重启才生效。

为什么不逐处加判断：积分退款两张表出现在 17 条 SQL 里（含退款入账的 `NOT EXISTS`），漏一处就是退款失败。

### 1.3 收款商户

`CollectingMerchants` 本来就是为这次切换留的唯一入口，换实现即可：

- `RemoteCollectingMerchants`（`shop-gateway` 的 `payclient.port`）按主体问 near-pay 的渠道账户，映射成同样的行。状态口径与 `MerchantChannelListing` 一致：可收款 `ACTIVE`，已暂停 `FROZEN`，其余 `APPLYING`。
- 门店能用的号：先取绑了这家店的账户，没有再取主体下第一个可收款的。
- 旧表实现移到测试目录，只给测试用（测试里没有 near-pay 进程）。
- 商家列表一页批量查：最多 8 个并行；一次失败后剩下的不再问，避免逐个等超时。查不到的主体不在结果里，接口返回 `settleAccountReady=null`。
- `GET /biz/merchant/pay-channel` 改用 `MerchantChannelListing`，与 `/biz/merchant/payment` 同一来源。

## §2 计划

| 步 | 文件 |
|---|---|
| 1 物流句柄 | `ModuleDataSources`、`PlatformJdbcConfiguration`、`ModuleMapperScanConfig`、`MybatisPlusConfig`；物流域 6 个类的事务与 JDBC |
| 2 空表 | `AbsentTables`（新）、`PrimaryPersistenceConfiguration`；`WaybillUpdateAudit`、`PushIngestion`、`LogisticsPortImpl` |
| 3 收款商户 | `CollectingMerchants`、`RemoteCollectingMerchants`（新）、`MerchantGovernServiceImpl`、`AdmissionServiceImpl`、`MerchantPortImpl`、`BizMerchantController`、品牌管理 3 个类；运营端商家列表与信用页 |
| 4 验证 | 按 .61 结构的本机库重跑探测 |
| 5 核定金额 | `OrdAfterSale` |

## §3 验证（2026-12-22，本机）

用 .61 现场结构的本机临时库加这一版代码，没有连接 .81，.61 只读过表结构。

- 读取接口：原来报错的 130 个里，这次修好 29 个，另有 6 个在之前的提交里已修好。包含订单列表 / 详情、售后列表 / 详情（三端）、开票申请、商家列表、进件列表、品牌与连锁、运单列表。
- 写入：非快递订单发货成功；商家核准售后成功，退款执行单已落 `ord_refund_obligation`；开通经营空间成功，之后品牌、连锁、主体、门店、成员列表都能查。
- 支付服务连不上时，商家列表照常返回，`settleAccountReady` 为空。

**没有验证到的**

- 退款出账：本机没有真实付款记录，执行单停在 `ORIGIN_PAYMENT_MISMATCH`。部署后要用真实付款验一次。
- 支付服务的应答用本机的假服务代替，没有连真的 near-pay。

**这次没解决**

- 快递发货：已改成直接写 `n_service.lgs_waybill`，不再需要 `ord_shipment`，见 [TDD-快递发货改写运单](TDD-快递发货改写运单.md)。
- 物流通道的编码能读了，物流公司列表还要 `lgs_carrier`，在 P1。

## §4 部署

.81 与 166 启动时要多带一项，不配就仍然查 `n_base`，运单照旧报错：

`shop.modules.logistics.datasource=service61`（环境变量 `SHOP_MODULES_LOGISTICS_DATASOURCE`）
