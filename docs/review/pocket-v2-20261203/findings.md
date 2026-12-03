# 逐模块核查发现

审查对象为 v2 `25876047b` 与 Pocket `1d020b25` 的正式远程实现。下列 P1 项会阻断其所述业务或产生使用者难以发现的错误记录，P2 项影响追溯或回归验证。编号用于与业务模块表互查。文中 Pocket 链接指向相邻仓库，复核行号以固定提交为准。

| 编号 | 模块与优先级 | 触发条件与结果 | 修复验收条件 |
|---|---|---|---|
| R1 | 订单、日结 · P1 | 离线收过款后首次联网，`CreateOrder` 请求 `POST /biz/store-orders/offline-import`。v2 没有该处理器。付款和扣库存任务依赖建单，补开发票又依赖付款，单据留在设备，按产品规则会阻挡日结。第二批 TDD 已确认此接口、时间窗和卡类拒收规则。 | 同一离线单重送取得同一订单号和子单号；30 天边界、未来时间及卡类行按 TDD 处理，并验证后续任务能以该单号完成。 |
| R2 | 收款支付 · P1 | 即使取得订单号，Pocket 现金请求仍必带 `receivedMinor` 和 `staffId`，v2 的 `RecordBody.unknown` 拒绝未知字段。另一个独立问题是按幂等键回查，客户端解码单笔或空值，v2 列表只接受日期、订单号等筛选，返回 `{items,nextCursor}`。正常补传和超时恢复均有契约差异。 | 对同一收款的正常提交、服务端已落账但响应丢失两种情形，各重送一次，均只留一条记录并回传正确流水。款项、找零、收银人身份的口径依已确认契约执行。 |
| R3 | 售后退款 · P1 | 原单全额现金退款成功后，服务端回 `OfflineRecordView`。Pocket 要求 `CashRefundResult.refundNo`、`refundedAt`，这两个必填键都不在返回对象中。设备不能确认服务端已经完成退款。服务端对已全退的记录会返回原记录，重试仍面临同一解码错误。 | 真正的退款响应可被正式适配器解码，并将正确的退款引用和最新版本写回设备。部分退与整笔退要按支持范围分别断言。 |
| R4 | 发票 · P1 | 离线单指定载具时，Pocket 建立补开请求用顶层 `carrier`。v2 手工开票只读取嵌套的 `buyer.carrierType/carrierId`；没有 `buyer` 时传 `Buyer.consumer()`。满足开票条件的单据可能成功开票却遗失本次指定的载具。 | 用带手机条码的离线单补开，核对实际发票的载具类型与号码，再验证重送按来源单返回同一张票。 |
| R5 | 会员 · P1 | 设备补建同手机号会员时可选择冲突、合并或保留为新会员。v2 的录入对象仅含 phone、remark、tagNos、storeNo；服务直接按已有门店录入口径处理。客户端默认把缺少的 `created` 解释为 true，也无法由此确认本机会员号绑定、合并或入会礼。 | 将同一本机会员分别走重号待决、合并、重送，用会员号、别名、回包状态和入会礼流水核对结果。 |
| R6 | 库存 · P2 | 零售单跨日补传时客户端传 `occurredAt`、`orderNo`；库存接口仅取 lines、remark 和幂等头，生成出库单使用服务器当前时间。按日期查线下卖出时，这笔扣减落在同步日，且缺少客户端提供的订单关联。 | 明确业务发生日和过账日的字段与查账口径，核对跨日补传的出库记录、来源单及重送后的数量。 |
| R7 | 门店快照测试 · P2 | H2 下 `since_returns_changes_and_tombstones_only` 在准备数据时执行 MySQL 的 `date_sub`，以函数不存在中止，尚未断言增量或删除标记。 | 在 H2 默认测试环境和目标 MySQL 方言分别验证增量、删除标记与游标。 |

## 双端代码证据

- **R1**　Pocket 的正式绑定见 [BackendModule](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/BackendModule.kt#L56)，依赖顺序见 [SyncTasks](../../../../pocket/android/core/sync/src/main/kotlin/ai/neargo/pos/core/sync/SyncTasks.kt#L148)。v2 的状态和验收规则见[离线同步第二批 TDD](../../technical/TDD-手持收银机离线同步-第二批.md)。
- **R2**　Pocket [RemoteApis](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/remote/RemoteApis.kt#L80)、[请求类型](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendApis.kt#L95)；v2 [记账与回查](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOfflineRecordController.java#L74)、[对未知字段的回归用例](../../../backend/shop-app/src/test/java/ai/neargo/shop/scenario/BizOfflineRecordFlowTest.java#L135)。第二批 TDD 已将这两项列为待定契约。
- **R3**　对照 [Pocket 退款回包](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendApis.kt#L163)、[v2 返回对象](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/service/OfflineRecordService.java#L90)和[服务端退款分支](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/OfflineRecordServiceImpl.java#L286)。
- **R4**　对照 [Pocket 补开请求](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendSyncTransport.kt#L154)、[v2 买方字段](../../../backend/invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/dto/InvoiceDtos.java#L23)和[开票入口](../../../backend/invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/api/biz/BizInvoiceController.java#L64)。
- **R5**　对照 [Pocket 会员契约](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendApis.kt#L220)和[v2 会员录入](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberController.java#L153)。
- **R6**　对照 [Pocket 扣库存请求](../../../../pocket/android/core/backend/src/main/kotlin/ai/neargo/pos/core/backend/BackendSyncTransport.kt#L142)、[v2 接收参数](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizOfflineSaleController.java#L65)和[出库时间](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/invbridge/OfflineSaleService.java#L144)。
- **R7**　见[定向测试第 254 行](../../../backend/shop-app/src/test/java/ai/neargo/shop/store/StoreSyncFlowTest.java#L254)。失败发生在测试夹具，不能据此认定生产快照出错。

各业务模块的入口抽查见[模块表](modules.md)。行业正式包接线、套餐功能码与库表路由分别见本目录 Pocket 和数据库审查。
