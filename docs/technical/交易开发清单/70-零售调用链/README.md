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
| 页面 | 178（调接口的 102） | [01-页面.tsv](01-页面.tsv) |
| API | 205（经网关别名或后缀对上 63，服务端缺失 8，同键多 Controller 5） | [02-API.tsv](02-API.tsv) |
| Controller 方法 | 160 | [03-Controller.tsv](03-Controller.tsv) |
| 服务方法 | 1540（311 个类；另有未展开端口调用 3） | [04-Service.tsv](04-Service.tsv) |
| Mapper 方法 | 539（手写 69、旧 427、生成 43） | [05-Mapper.tsv](05-Mapper.tsv) |
| 表 | 167（旧表 145、门店交易库设计表 21、（表未解析） 1；按 .81 库：n_common 2、n_inventory 18、n_member 1、n_pay 等（支付服务自有） 17、n_pay_merchant 2、n_platform 78、n_secret 1、n_service 17、n_trade_full 26、（未登记） 7） | [06-数据库.tsv](06-数据库.tsv) |
| 关联 | 页面→API 604 行；API→Controller→服务→Mapper→表 2386 行 | [10-页面-API.tsv](10-页面-API.tsv)、[11-API-表.tsv](11-API-表.tsv)（两表以 API 键相接）；按页面阅读 [10-关联.md](10-关联.md) |

**页面分组**：交班 7、会员 12、公共·开通 3、公共·打印 7、公共·激活 2、公共·登录 13、公共·系统 14、公共·设备 5、员工 10、商品 5、套餐与商城 9、库存 14、开票 8、报表 5、收银 19、营销 11、订单与退款 11、连锁 13、门店 4、首页 6

## 3 先看这几处

**首屏接口最多的 10 个页面**（性能：一个页面首屏调太多接口）

| 页面 | 原型编号 | 首屏 | 全部 |
|---|---|---:|---:|
| `feature/sale/PaidScreen` | H10 | 13 | 13 |
| `app/src/GoodsTabScreen` | W00 | 10 | 10 |
| `feature/orders/ExchangeScreen` | O04 | 8 | 8 |
| `feature/sale/SaleScreen` | H05、H05b | 7 | 10 |
| `feature/reports/ReportScreen` | Q01 | 7 | 7 |
| `feature/reports/RankScreen` | Q02 | 7 | 7 |
| `feature/reports/LossScreen` | Q03 | 7 | 7 |
| `feature/reports/PayReportScreen` | Q05 | 7 | 7 |
| `feature/sale/InvoiceScreen` | P03 | 6 | 13 |
| `feature/inventory/StockReportScreen` | J12 | 6 | 6 |

**被最多页面触达的 10 张表**

| 表 | 归属 | .81 库 | 页面数 | API 数 |
|---|---|---|---:|---:|
| `mch_store` | 旧表 | n_platform | 61 | 39 |
| `mch_entity` | 旧表 | n_platform | 60 | 40 |
| `mch_account` | 旧表 | n_platform | 38 | 16 |
| `prd_category` | 门店交易库设计表 | n_trade_full | 36 | 13 |
| `prd_goods` | 门店交易库设计表 | n_trade_full | 36 | 23 |
| `inv_item` | 旧表 |  | 33 | 11 |
| `inv_item_ref` | 旧表 | n_inventory | 33 | 3 |
| `inv_location` | 旧表 | n_inventory | 33 | 11 |
| `inv_owner` | 旧表 | n_inventory | 33 | 17 |
| `inv_stock_balance` | 旧表 | n_inventory | 33 | 13 |

**前端调了、服务端没有的 API（8）**：`GET {}/{}`；`GET {}/{}/events`；`GET {}/{}/revisions`；`POST /biz/inventory/counts/{}/{}`；`POST /biz/inventory/inbounds/{}/{}`；`POST /biz/inventory/outbounds/{}/{}`；`POST /biz/inventory/transfers/{}/{}`；`POST {}/{}/revisions`

**不调接口的页面（76）**：按追到的实现类归因，明细见 [01-页面.tsv](01-页面.tsv) 末列。

| 原因 | 页面数 | 页面 |
|---|---:|---|
| 后端未开放 | 31 | `feature/activation/ActivationScreen`、`feature/auth/VerifyIdentityScreen`、`feature/chain/BrandMembersScreen`、`feature/chain/BrandRuleScreen`、`feature/chain/FranchiseDetailScreen`、`feature/chain/HqNewScreen`、`feature/chain/HqProgressScreen`、`feature/chain/HqUpdateScreen`、`feature/chain/StoreGroupEditScreen`、`feature/device/FirmwareScreen`、`feature/device/ForceUpdateScreen`、`feature/device/SoftwareUpdateScreen`、`feature/mall/MallItemScreen`、`feature/mall/PlatformPointsScreen`、`feature/mall/PurchaseOrderScreen`、`feature/mall/PurchaseOrdersScreen`、`feature/mall/UsageScreen`、`feature/orders/OnlineOrderScreen`、`feature/orders/OnlineOrdersScreen`、`feature/orders/PreordersScreen`、`feature/reports/AdvancedReportScreen`、`feature/sale/CardScreen`、`feature/sale/N5CardScreen`、`feature/sale/ScanPayScreen`、`feature/sale/SplitScreen`、`feature/shift/CloseShiftScreen`、`feature/staff/ClockScreen`、`feature/staff/RequestsScreen`、`feature/system/DeviceMgmtScreen`、`feature/system/DiagnosticsScreen`、`feature/system/MigrationScreen` |
| 纯界面或经 Flow/回调触发 | 25 | `app/src/NotOpenScreen`、`app/src/PayHomeScreen`、`app/src/PlanLockedScreen`、`feature/auth/AccountLockedScreen`、`feature/auth/ForgotPinScreen`、`feature/chain/ChainOverviewScreen`、`feature/chain/FranchiseScreen`、`feature/chain/HqRolesScreen`、`feature/chain/HqUpdatesScreen`、`feature/chain/StoreGroupsScreen`、`feature/device/SelfCheckScreen`、`feature/mall/MallOrderScreen`、`feature/onboarding/PaymentOpenedScreen`、`feature/printer/PrintQueueScreen`、`feature/printer/PrintRoutingScreen`、`feature/printer/PrintSettingsScreen`、`feature/printer/PrinterDetailScreen`、`feature/printer/PrintersScreen`、`feature/sale/SyncConflictScreen`、`feature/staff/AuditScreen`、`feature/staff/MyPermsScreen`、`feature/system/ApiResourceDetailScreen`、`feature/system/ApiResourcesScreen`、`feature/system/NetworkSettingsScreen`、`feature/system/ToastTypesScreen` |
| 只用本机数据 | 20 | `feature/auth/ManagerAuthScreen`、`feature/auth/PinScreen`、`feature/auth/SetPinScreen`、`feature/auth/StaffPinRecoveryScreen`、`feature/device/UpdateSettingsScreen`、`feature/printer/PeripheralsScreen`、`feature/printer/ReceiptLayoutScreen`、`feature/sale/HeldScreen`、`feature/sale/LineEditScreen`、`feature/sale/PayScreen`、`feature/sale/SyncScreen`、`feature/shift/CashIoScreen`、`feature/shift/OpenShiftScreen`、`feature/shift/ShiftReportScreen`、`feature/staff/MyselfScreen`、`feature/system/ApiPathsScreen`、`feature/system/CustomerDisplayScreen`、`feature/system/DevOptionsScreen`、`feature/system/FontSettingsScreen`、`feature/system/SettingsHubScreen` |

**公共上下文（链路在此截断）**：`BizIdentityResolverImpl` 是 B 端请求解析身份、门店范围与权限的入口，本清单 28 个 API 经过它。它读的表不计入各页面，单列如下：`cmt_pickup_point`、`mch_account`、`mch_entity`、`mch_role`、`mch_store`。

## 4 关联键

页面 `模块/Screen`；API `方法 路径模板`（参数写 `{}`）；Controller / 服务 `类全名#方法`（省略 `ai.neargo.shop.`）；Mapper `类全名#方法`；表名小写。原型编号来自 [页面编号.tsv](页面编号.tsv)（依据优先级：Pocket 代码里 Screen 上方 KDoc 的首个编号 → 页面标题与 `pocket/docs/手持收银机v58页面与套餐功能矩阵` 功能入口同名 → 人工对照原型稿 `pocket/prototype/v58-handheld`；确实没有原型的写「无原型」与原因，「依据」列逐行写明），业务域取自该矩阵（矩阵没有的新编号，如 Z05–Z13、Q04、Q05，业务域留空）。
