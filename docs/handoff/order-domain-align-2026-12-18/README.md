# 订单域调用链对齐与修复：交接

> 2026-12-18 · 分支 `claude/order-domain-align` 合入 `main` · 详细过程与每一项的依据在
> [TDD-订单域调用链对齐与修复](../../technical/TDD-订单域调用链对齐与修复.md)（§1 调用链、§2 问题清单、§3 修复方案、§4 实施记录）

任务（用户 2026-12-17）：整理订单域的调用——下单入口（H5 扫码、刷卡、快捷支付、商品下单）、零售/美业/餐饮来的订单、支付、Pocket 订单列表、运营端列表；
review 代码，对齐实体、接口、数据库。范围内的前端只有 Pocket、H5、ops-web。

## 1 这次改了什么

没有数据库迁移，没有新增或删除接口路径。接口行为有两处变化，见下表「对外可见」一列。

| 批次 | 改动 | 对外可见 |
|---|---|---|
| 一 | `ManualAdmissionMapper.storeOrderMoney` 去掉对交易库里不存在的表的子查询；`GET /ops/orders` 加 `fulfillType` 筛选 | 运营端订单列表多一个可选筛选参数 |
| 二 | 门店订单建单统一经 `StoreOrderWriter.insert`；新增取值常量 `StoreOrderValues`（订单类型、受理方式、所属行业）；`StoreOrderWriteGateTest` 守住写入点 | 无 |
| 三 | 终端收款的状态变更只经 `CollectionAttemptStatus.move/settle` | 无 |
| 四 | `StoreOrderGate`、`BeautyStoreOrderPaidConsumer` 的字面量改常量。原定「回写」方案读代码后撤回 | 无 |
| 六 | `MerchantOrderServiceImpl.opsList` 不再列快捷支付和堂食点菜单，口径与商家端一致 | **`GET /ops/orders` 少了这两类行**；它们在 near-pay 运营端的「门店订单」页（`/ops/store-orders`）看 |
| 七 | `shop-core` 生产代码 70 处 `"MANUAL_OFFLINE"` / `"LEGACY_FUNDED"` 改引用 `StoreOrderValues.Admission`；删只做转发的 `trade.service.OrderStateMachine`，调用方直接调 `LegacyOrderStateCompatibility` | 无 |
| 八 | 18 份订单方案文档的状态行与主分支对账；重新生成文档索引、静态常量清单、中英文对照、旧库调用清单、后端分层清单、交易开发清单 | 无 |

批次五（退款）和批次七的四个大项核实后没有改代码，结论见 §3。

## 2 验证到哪一步

在合入 `origin/main` `1f4478d56` 之后的代码上跑过：

| 测试 | 结果 |
|---|---|
| `StoreOrderMysqlTest`（本机 MySQL） | 115/115 |
| `BizOrderFulfillFlowTest` | 17/17 |
| `ProxyOrderFlowTest` | 10/10 |
| `OrderStateMachineTest` | 12/12 |
| `StoreOrderWriteGateTest`、`CollectionAttemptStatusTest`、`FulfillmentDomainFlowTest` | 通过 |
| `ArchitectureTest` | 29 条里 3 条失败，与主分支原有的相同（`implsMustLiveInDedicatedPackage`、`svcModulesMustNotDependOnEachOther`、`serviceMustBeInterface`） |

**没有跑的**：整套 `pre-push`、美业插件的测试（`BeautyCounterStoreOrderIT` 需要 MySQL 模式配置，没跑成）、餐饮插件的 `DiningPostpayCheckoutTest`。没有在任何环境部署或走真实界面。

**这次推送跳过了 `pre-push` 钩子**（用户 2026-12-18 同意）。原因是主分支本来就有报红，正常推不上去：
架构测试 3 条、`RetailStatusLiteralGuardTest` 1 条、几份生成文档过期。已在主分支的干净副本上核对过，违规明细与本分支逐条相同。

跑 `StoreOrderMysqlTest` 的环境变量：`COMMERCE_MYSQL_URL` 指向本机 3306，`COMMERCE_MYSQL_USER=root`，口令为空；模板库 `store_order_template` 本机已有。

## 3 核实后决定不做的，以及原因

这些在问题清单里出现过，读代码后撤回。接手的人不要再按清单原样去做。

| 项 | 为什么不做 |
|---|---|
| 运营端旧订单列表切到新查询 | 两套查询的字段和筛选不等价；只对齐了口径（批次六） |
| 六条退款入口并成一条 | 门店订单退款落帐本来就只有一处（`StoreOrderSettlementServiceImpl.applyRefund`）；各入口是有意保留的，Pocket 还在调 |
| 支付状态枚举补 `WAIT_CHANNEL_PAY` | 外部渠道单的钱不经这台状态机，不入枚举是有意的 |
| 合并支付单直接改状态的两处 | 只作用于旧单。能不能删要看线上还有多少这类旧单 |
| 行业码字面量（`"BEAUTY"` 等 73 处）改常量 | 只有 16 处是门店订单的行业列，其余是结帐操作归属和定价的行业码，值相同但不是同一个取值域 |

以下四项属于已有方案，不在这条分支做：

| 项 | 归谁 |
|---|---|
| 两套实体合一（`OrdSubOrder` 被 125 个生产文件引用，新实体只有 2–3 个） | 主干挂接端口（T1） |
| 结束门店订单上的推导列刷新（`StoreOrderProjection`，调用点 10 处） | D2，等落帐服务接手（K2） |
| 类名、接口 JSON 字段名、取值 `SUB_ORDER` 改名 | D1b 写明等各端切换后再改（D7） |
| 包迁移 | ADR-037 自身的待办 |

## 4 还没做完的

**可以直接接着做的**

| 事 | 说明 |
|---|---|
| 受理方式字面量剩余 53 处 | 美业插件 51 处、`shop-base` 2 处。要先把 `StoreOrderValues` 下沉到 `shop-base`，插件才引用得到 |
| 重跑交易开发清单 | 合并主分支后没有重跑。生成器要读相邻的 `../pocket/android`，在独立工作目录下要临时接上 |
| 核 Pocket「服务端对不上」的 23 处 | 新增的 12 处大多在堂食模块，形如 `GET /biz/x/food/checks/{}{}`。判断是生成器解析不了那里的路径拼接，**没有逐条核** |
| 主分支上过期的生成文档 | 接口清单、网关接口清单（2 份）、权限矩阵（3 份）、`schema-test.sql`。试过重新生成，结果不可信（端点数 3271→2637、权限码出现 `undefined`），已撤回，需要单独查生成器 |

**在别的仓库**

- Pocket 仍在调旧接口：`/biz/payment/offline-record/refund`（3 处）、`/biz/payment/refund`、终端退款，以及不带 `orderChannel` 的 `GET /biz/order`。后端这些旧分支因此不能删。

**等用户定**

1. 线上门店交易库里有没有 `ord_store_collection`。没有的话，美业柜台单「已有收款」的判断会报错。
2. 沙箱门店、顾客自填金额这两种「只收款不建单」是否保留。保留的话，这些收款在订单列表里永远看不到。
3. 线上固定码页走哪一条：仓库内的 `checkout-h5` 直连 near-pay，还是 near-pay 外部 H5 调 `/public/standee/order`。
4. `POST /mp/order` 旧入口是保留、冻结还是清理。
5. 沙箱试卖桥（`SandboxSkuSettlement`，开关 `shop.pay.sandbox-sku.enabled` 默认关）何时整块删。
6. `shop.pay.order-refund-only`（默认关）何时打开。打开前 Pocket 要先切到统一退款。

## 5 上线要注意的

- 这次没有迁移脚本，不需要先执行 DDL。
- `GET /ops/orders` 的结果会变少（见 §1 批次六）。运营同事如果在订单管理页找快捷支付或堂食点菜单，要去「门店订单」页。
- 发布说明 `deploy/ume/v2-166-release/README.md` 里 `52-trade-dine-batch-pay-state.sql` 仍是「未执行，要用户批准」，它来自堂食修复，不是这次的改动，但会随同一个包上线。
