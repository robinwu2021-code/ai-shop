# 零售调用链：Pocket 页面 → API → Controller → Service → Mapper → 表

> 生成：`python3 backend/scripts/gen-retail-chain.py`（`--check` 只比对；需要同级目录 `../pocket` 的源码）。除本目录的 `页面编号.tsv`（人工维护，原型编号对照）外都是生成的，不手改。
> 口径见 [整理策略](../00-整理策略.md)：分层清单 + 关联键；页面只看 Pocket（Android 手持收银），零售 = 除美业 `feature/beauty`、餐饮 `feature/dine` 以外的全部页面（含三业共用的收银、订单、开票、交班，以及公共的登录与设备页，分组列里标「公共·」）。

## 1 怎么来的、能信到什么程度

| 段 | 做法 | 局限 |
|---|---|---|
| 页面 → API | 从 Screen 函数体出发做 Kotlin 类型追踪：`koinInject<T>()`、`remember { T(...) }`、参数/属性类型 → 实现类（接口取非 Fake 实现与 Koin `single<T>` 绑定）→ 同名方法（含父类型继承来的）→ 字段调用，最多 10 层；同名类按所在模块区分；NavHost `composable<XRoute>` 块里的调用并入该页 | 按方法名进实现类，同名重载会一并算入（偏多）；经 Flow 订阅、回调注册间接触发的请求追不到（偏少）。「首屏」= `LaunchedEffect` / `produceState` / `init` 里可达，其余记「操作」 |
| API → Controller | 方法 + 路径模板归一（`{}`）后与服务端注解对齐；对不上的再查网关别名表 `biz-noid-aliases.tsv`（Pocket 不带编号的新路径），最后按路径后缀唯一匹配（口径同 `trade-dev-inventory.py`） | 同键多个 Controller 时都列出；路径整体由变量拼接的调用点对不上，记「服务端缺失」 |
| Controller → Service → Mapper | 复用 `gen-api-db-map.py` 的方法级追踪，另记经过的每个服务方法与 Mapper 调用所在的服务方法 | 经端口（`*Port` / `*Facade`）跨模块的调用标「端口未展开」，不再往下追 |
| Mapper → 表 | 实体 `@TableName`；手写 SQL 取 FROM/JOIN/INTO/UPDATE | 动态 SQL 拼表名的追不到 |

## 2 统计

| 层 | 数量 | 明细 |
|---|---:|---|
| 页面 | 196（调接口的 112） | [01-页面.tsv](01-页面.tsv) |
| API | 196（经网关别名或后缀对上 68，服务端缺失 1，同键多 Controller 4） | [02-API.tsv](02-API.tsv) |
| Controller 方法 | 198 | [03-Controller.tsv](03-Controller.tsv) |
| 服务方法 | 1643（294 个类；另有未展开端口调用 3） | [04-Service.tsv](04-Service.tsv) |
| Mapper 方法 | 435（手写 103、旧 280、生成 52） | [05-Mapper.tsv](05-Mapper.tsv) |
| 表 | 132（旧表 105、门店交易库设计表 26、（表未解析） 1；按 .81 库：n_base 45、n_industry 6、n_member 22、n_service 18、n_trade_full 43、（未登记） 2） | [06-数据库.tsv](06-数据库.tsv) |
| 关联 | 页面→API 685 行；API→Controller→服务→Mapper→表 1861 行 | [10-页面-API.tsv](10-页面-API.tsv)、[11-API-表.tsv](11-API-表.tsv)（两表以 API 键相接）；按页面阅读 [10-关联.md](10-关联.md) |

**页面分组**：交班 7、会员 12、公共·开通 9、公共·打印 7、公共·激活 2、公共·登录 13、公共·系统 13、公共·设备 5、员工 11、商品 5、套餐与商城 9、库存 14、开票 11、报表 5、收银 21、营销 11、订单与退款 12、连锁 13、门店 7、首页 9

## 3 先看这几处

**首屏接口最多的 10 个页面**（性能：一个页面首屏调太多接口）

| 页面 | 原型编号 | 首屏 | 全部 |
|---|---|---:|---:|
| `feature/sale/PaidScreen` | H10 | 21 | 22 |
| `app/src/GoodsTabScreen` | W00 | 11 | 11 |
| `feature/orders/ExchangeScreen` | O04 | 8 | 8 |
| `feature/onboarding/SupplementScreen` |  | 8 | 15 |
| `feature/reports/ReportScreen` | Q01 | 8 | 8 |
| `feature/reports/RankScreen` | Q02 | 8 | 8 |
| `feature/reports/LossScreen` | Q03 | 8 | 8 |
| `feature/reports/PayReportScreen` | Q05 | 8 | 8 |
| `feature/sale/InvoiceScreen` | P03 | 7 | 11 |
| `feature/orders/OrdersScreen` | H11 | 7 | 10 |

**被最多页面触达的 10 张表**

| 表 | 归属 | .81 库 | 页面数 | API 数 |
|---|---|---|---:|---:|
| `mch_entity` | 旧表 | n_base | 66 | 30 |
| `mch_store` | 旧表 | n_base | 58 | 28 |
| `mch_account` | 旧表 | n_base | 46 | 25 |
| `prd_goods` | 门店交易库设计表 | n_trade_full | 45 | 20 |
| `sys_audit_log` | 旧表 | n_base | 40 | 23 |
| `prd_category` | 门店交易库设计表 | n_trade_full | 39 | 8 |
| `ord_store_order` | 门店交易库设计表 | n_trade_full | 37 | 24 |
| `prd_store_category` | 门店交易库设计表 | n_trade_full | 36 | 6 |
| `prd_spec_dim` | 门店交易库设计表 | n_trade_full | 35 | 7 |
| `prd_spec_value` | 门店交易库设计表 | n_trade_full | 35 | 5 |

**前端调了、服务端没有的 API（1）**：`GET OFF_SALE`

**不调接口的页面（84）**：按追到的实现类归因，明细见 [01-页面.tsv](01-页面.tsv) 末列。

| 原因 | 页面数 | 页面 |
|---|---:|---|
| 后端未开放 | 34 | `feature/activation/ActivationScreen`、`feature/auth/VerifyIdentityScreen`、`feature/chain/BrandMembersScreen`、`feature/chain/BrandRuleScreen`、`feature/chain/FranchiseDetailScreen`、`feature/chain/HqNewScreen`、`feature/chain/HqProgressScreen`、`feature/chain/HqUpdateScreen`、`feature/chain/StoreGroupEditScreen`、`feature/device/FirmwareScreen`、`feature/device/ForceUpdateScreen`、`feature/device/SoftwareUpdateScreen`、`feature/invoice/InvoiceListScreen`、`feature/mall/MallItemScreen`、`feature/mall/PlatformPointsScreen`、`feature/mall/PurchaseOrderScreen`、`feature/mall/PurchaseOrdersScreen`、`feature/mall/UsageScreen`、`feature/members/MemberOrdersScreen`、`feature/members/MemberRulesScreen`、`feature/members/PointsScreen`、`feature/members/StoredValueScreen`、`feature/members/TopUpScreen`、`feature/orders/CollectOrderScreen`、`feature/orders/PreordersScreen`、`feature/reports/AdvancedReportScreen`、`feature/sale/MemberScreen`、`feature/sale/ScanPayScreen`、`feature/sale/SplitScreen`、`feature/shift/CloseShiftScreen`、`feature/system/DeviceMgmtScreen`、`feature/system/DiagnosticsScreen`、`feature/system/MigrationScreen`、`feature/system/NotificationsScreen` |
| 纯界面或经 Flow/回调触发 | 28 | `app/src/NotOpenScreen`、`app/src/PayHomeScreen`、`app/src/PlanLockedScreen`、`feature/auth/AccountLockedScreen`、`feature/auth/ChangeInitialPasswordScreen`、`feature/auth/ForgotPinScreen`、`feature/chain/ChainOverviewScreen`、`feature/chain/FranchiseScreen`、`feature/chain/HqRolesScreen`、`feature/chain/HqUpdatesScreen`、`feature/chain/StoreGroupsScreen`、`feature/device/SelfCheckScreen`、`feature/invoice/InvoiceNotIssuingScreen`、`feature/invoice/OpenDoneScreen`、`feature/onboarding/PaymentOpenedScreen`、`feature/printer/PrintQueueScreen`、`feature/printer/PrintRoutingScreen`、`feature/printer/PrintSettingsScreen`、`feature/printer/PrinterDetailScreen`、`feature/printer/PrintersScreen`、`feature/sale/SyncConflictScreen`、`feature/staff/AuditScreen`、`feature/staff/MyPermsScreen`、`feature/staff/TempPasswordScreen`、`feature/system/ApiResourceDetailScreen`、`feature/system/ApiResourcesScreen`、`feature/system/NetworkSettingsScreen`、`feature/system/ToastTypesScreen` |
| 只用本机数据 | 22 | `app/src/CardReviewScreen`、`app/src/DevStoreFlowsScreen`、`app/src/P3TerminalScreen`、`feature/auth/PinScreen`、`feature/auth/StaffPosPinScreen`、`feature/device/UpdateSettingsScreen`、`feature/invoice/InvoiceApplicationsScreen`、`feature/invoice/InvoiceRequestScreen`、`feature/printer/PeripheralsScreen`、`feature/printer/ReceiptLayoutScreen`、`feature/sale/CardRefundScreen`、`feature/sale/HeldScreen`、`feature/sale/LineEditScreen`、`feature/sale/PayScreen`、`feature/sale/SyncScreen`、`feature/shift/CashIoScreen`、`feature/shift/OpenShiftScreen`、`feature/shift/ShiftReportScreen`、`feature/system/CustomerDisplayScreen`、`feature/system/DevOptionsScreen`、`feature/system/FontSettingsScreen`、`feature/system/SettingsHubScreen` |

**公共上下文（链路在此截断）**：`BizIdentityResolverImpl` 是 B 端请求解析身份、门店范围与权限的入口，本清单 11 个 API 经过它。它读的表不计入各页面，单列如下：`cmt_pickup_point`、`mch_account`、`mch_entity`、`mch_store`。

## 4 关联键

页面 `模块/Screen`；API `方法 路径模板`（参数写 `{}`）；Controller / 服务 `类全名#方法`（省略 `ai.neargo.shop.`）；Mapper `类全名#方法`；表名小写。原型编号来自 [页面编号.tsv](页面编号.tsv)（依据优先级：Pocket 代码里 Screen 上方 KDoc 的首个编号 → 页面标题与 `pocket/docs/手持收银机v58页面与套餐功能矩阵` 功能入口同名 → 人工对照原型稿 `pocket/prototype/v58-handheld`；确实没有原型的写「无原型」与原因，「依据」列逐行写明），业务域取自该矩阵（矩阵没有的新编号，如 Z05–Z13、Q04、Q05，业务域留空）。
