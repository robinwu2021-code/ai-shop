# TDD-快递发货改写运单：不再需要 `ord_shipment`

> 状态：已完成，待部署（2026-12-22）· 档位：1（事件 `LGS_SHIPMENT_SNAPSHOT` 载荷加一个字段；停用表 `ord_shipment`；HTTP 契约不变）
> 依据：[原剩余任务总表，现为交接清单附录](非餐饮-交接清单-2026-12-23.md) §2.3.1「P0 快递发货」、§6 第 7 项；用户 2026-12-22「开始改」，选「直接写运单」。
> 既有决定（本文照做）：发货单并进运单 `lgs_waybill`（`数据库设计/字段/12-平台服务库.md`）；
> 除资金外少用事务，一个事务只写一个模块的表，靠状态加补偿。
> **不建表、不改库，不写 .61。**

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 正式库没有 `ord_shipment`，When 商家给已付款的快递订单录单号，Then 发货成功：订单进「履约中」，订单行记上发货编号与已发数量，发出一条 `SUB_ORDER_SHIPPED` | `ShipHandler` |
| AC2 | Given AC1 的事件，When 物流消费，Then 运单写进服务库的 `lgs_waybill`；中途失败由发件箱重试，重放不多出一张 | `ShipmentRegistrar` |
| AC3 | Given 同一单重复提交同一个单号，Then 返回原发货编号，不多一条流水、不多一条事件 | `ShipHandler.replay` |
| AC4 | Given 单号已被另一张快递订单用过，Then 报「单号重复」 | `waybillTaken` |
| AC5 | Given 已发货，When 商家或运营改单号，Then 订单行换成新的发货编号，流水记下旧编号、旧单号与操作人，运单随事件更新 | `ShipHandler.create` |
| AC6 | Given 物流推来带时间的签收节点，且签收与首条轨迹都不早于发货，Then 订单自动完成；旧编号、旧单号、复用单号的签收都不算 | `completeSigned` |
| AC7 | Given 没有可信的签收，Then 照旧按「签收满 N 天」「发货满 N 天」自动完成；改单号不重新计时 | `completeAuto` |
| AC8 | 买家确认收货、纠纷中不自动完成、只记一次完成，都与原来一样 | `OrderReceiptServiceImpl` |
| AC9 | Given 物流绑了自己的数据源，When 登记运单时回查订单，Then 不因「没有主库事务」而失败 | `lockedIdentityOf` |

## §1 设计

### 1.1 发货事实记在哪

| 事实 | 原来 | 现在 |
|---|---|---|
| 发货编号 | `ord_shipment.shipment_no` + `ord_item.shipment_no` | `ord_item.shipment_no` |
| 快递公司、单号 | `ord_shipment` + `ord_store_order.express_*` | `ord_store_order.express_*` |
| 发货时间 | `ord_shipment.created_at`，改单号时往回追 | `ord_status_log` 的发货流水（改单号不写这条，所以不重新计时） |
| 作废与更正 | `ord_shipment.status / superseded_by` | `ord_status_log` 一条 `SHIPMENT / CORRECT_WAYBILL / VOIDED` |
| 揽收、派送、签收 | `ord_shipment.status / signed_at` | 只在 `lgs_waybill` 与它的轨迹 |
| 收货 | `ord_shipment.status = RECEIVED` | 订单 `COMPLETED` |

一张订单只会有一次有效发货（原来就拒绝第二个包裹），所以从订单与订单行就能推出「当前这次发货」：`OrderDispatch.of(order, items)`。
所有原来读发货单的地方改读它。

交易侧只在交易库里写；运单由物流消费事件写进服务库，不跨库同时写。

### 1.2 随之删掉的

`OrdShipment`、`ShipmentMapper`、发货单状态机、`ReceiptHandler`、`OrderCompletion`、`ReceiptDeadlines`、`ShipmentDraftFactory`、`ShipmentSnapshotStore`，
以及只有测试在用的 `OrderReceiptService.confirmReceipt(子单, 包裹)`。`AbsentTables` 去掉 `ord_shipment`。

`AbsentTables` 加两张同样没建、但发货路径会读的表：`trd_shipping_upload`（微信发货上传，已并进运单）、`ord_express_pickup`（叫快递取件，已并进运单）。读作空，写入仍失败。

### 1.3 签收事件

`LGS_SHIPMENT_SNAPSHOT` 载荷加 `subOrderNo`。原来靠 `ord_shipment` 从发货编号找订单，现在没有这张表，而 `ord_item.shipment_no` 没有索引，不能每次推送都扫。
只有「已签收、且有带时间的签收节点」才动订单，其余状态交易侧不再记。

### 1.4 登记运单时的回查

`lockedIdentityOf` 原来要求「已在主库事务里」。物流绑到服务库后那个事务不存在，改成点名交易库事务：没有就自己开一个。
两库分开后锁只管回查这一下；回查之后又改了单号，由后一条事件把运单更新过去。

### 1.5 服务库事务里也能写事件

实测发现：物流绑到服务库后，运营改单号会报错。那时只开着服务库的事务，而发件箱只认平台库、交易库、行业库的事务。物流推送、补偿任务也走同一条路。
改法：`OutboxConfiguration` 把物流的数据源登记成发布连接；`JdbcOutboxStore.supersedeFailed`（作废旧投递）改用当前事务的那条连接，与业务同提交、同回滚。
前提是物流所用账号对 `n_base` 有读写权限：.81 的 `shop80_retail_45f2` 已有。没绑数据源时行为不变。

## §2 计划

1. 改测试：发货、更正、签收、自动收货的断言从 `ord_shipment` 换成订单、订单行、流水、运单。
2. 改实现，删 1.2 列出的类。
3. 线上结构实测：建一个与 .61 同结构的临时库，发货 → 登记运单 → 改单号 → 签收完成走一遍。
4. 跑相关测试与生成文档检查，更新总表。

## §3 说明与遗留

- **重号检查变弱**：原来有唯一索引，两个订单同一瞬间录同一个单号也只能成一个；现在是先查后写，这种同时提交会都成功。后果是两单显示同一条轨迹，商家改单号即可，不影响资金。
- **重号检查没有索引**：`ord_store_order` 的 `express_company, express_no` 没有索引，订单多了会变慢。补一个普通索引就够，属交易库改动，要先走审查：
  `ALTER TABLE ord_store_order ADD INDEX idx_express (express_no, express_company)`。
- 快递 100 订阅、微信发货上传、叫快递取件要写的表正式库都没有，这些功能仍不能开；不影响录单号发货。
- 买家确认收货、签收自动完成都不发 `SUB_ORDER_COMPLETED`，改前就是这样，本次没动；报表更正与完成通知收不到这两种完成。
- 线上 `lgs_waybill` 的 `uk_*` 索引都不是唯一索引；同一张子单的事件按顺序处理，不依赖它。

## §4 验证（2026-12-22）

在与 .61 同结构的本机临时库上，物流单独绑服务库，用打包后的程序走了一遍，用完已删：

| 步骤 | 结果 |
|---|---|
| 商家发货 | 成功；订单、订单行、流水写入，`lgs_waybill` 登记一张 |
| 同号重试 | 成功，流水不增加 |
| 另一单用同号 | 报冲突 |
| 商家改号、运营改号 | 成功；运单原地更新，轨迹与流水都有记录 |
| 发货前的旧签收 / 本单签收 | 不动订单 / 订单完成 |
| 买家确认收货，点两次 | 成功，只记一次完成 |
| 商家端与买家端订单、轨迹、运营运单列表 | 正常 |

签收一步是手工写入签收事件验证的：快递 100 回调要用的表线上没有，没法从推送入口走。

相关测试跑过后剩下的失败与改动前相同：架构守卫、表登记、公共表访问、状态列宽、`OutboxUnifiedFlowTest`（内嵌库存连接已退役）、`OrderShipWiringFlowTest` 的非快递一条（打印源单缺失）；端到端 `PhaseOneOrderEndToEndFlowTest` 在备货一步就停，走不到发货。
