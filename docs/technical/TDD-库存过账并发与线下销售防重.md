# TDD 库存过账并发与线下销售防重（P0）

状态：**已实现**（2026-12-02）
来源：[pocket接口链路与review](pocket接口链路与review.md) 留待表「重放与并发」两行、B 组 F4 / F5 / F23
关联：[TDD-商品纳入进销存开关](TDD-商品纳入进销存开关.md) §5.2（线下卖出）

---

## 0. 需求 → 设计

手持收银机在弱网下会重试。三处会因此把库存记错：

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 调拨发货、调拨收货、盘点过账并发重试只过账一次；作废与之并发也只有一方生效 | 单头加锁读（`FOR UPDATE`），后到的等先到的提交后看到新状态，按幂等返回或拒绝 |
| AC2 | 线下卖出带 `Idempotency-Key` 时同键只扣一次库存，重放返回首次的单号；同键换内容回 `CONFLICT`（10409，不要重试）；首次还在执行时的重复回 `REQUEST_IN_PROGRESS`（10410，新增错误码），稍后用同一个键重试即拿到首次结果 | `RequestIdempotencyPort`（端点 `POST /biz/store/offline-sale`，人 = 当前登录人，摘要 = 门店 + 行 + 备注） |
| AC3 | 线下卖出有一行非法（缺 SKU、件数 ≤ 0）就整单拒收（400），不再静默丢掉这一行照样过账 | 请求体 Bean Validation |

契约变化（另含新增错误码 `REQUEST_IN_PROGRESS` 10410 与三语文案）：

- `POST /biz/store/{storeNo}/offline-sale`（新路径 `POST /biz/store/offline-sale`）新增**可选**请求头 `Idempotency-Key`（≤ 64 字符）。
  不带照旧执行（b-app 现在不带）；pocket 必须带，一笔卖出一个键，重试沿用同一个键。
- 同一接口：`lines` 不能为空，每行 `skuNo` 必填、`qty ≥ 1`，否则 400（以前是丢掉非法行）。

## 1. 方案

### 1.1 并发过账：单头加锁读

`ship` / `receive` / `cancel`（调拨）与 `post` / `cancel`（盘点）原来用普通 `selectOne` 读单头，再按状态提前返回做幂等。
两个并发请求都读到旧状态，各写一套出入库单。

改为同一事务里 `SELECT … FOR UPDATE` 读单头：后到的请求阻塞到先到的提交，读到的是已提交的新状态，
走原有的「已是目标状态 → 返回 / 状态不对 → CONFLICT」分支。不加版本列、不改表；锁只在这一张单上，粒度与业务一致。

不选条件更新（`where status=?`）：这几个方法都是「先过账、后改状态」，条件更新要把状态改动挪到最前面，
改动面大，而加锁读一行就够。

### 1.2 线下卖出防重

用仓库统一的 `RequestIdempotencyPort`（回执跟主库事务，同键并发时后到的阻塞在回执行锁上，先到的提交后它拿到首次结果）。
它在 `sell` 的主库事务里包住过账；库存过账走进销存自己的事务管理器。

已知残余：进销存先提交、主库回执提交失败（主库在这一刻宕掉），回执回滚而库存已扣，此时重试会再扣一次。
概率极低，且能从当天卖出列表看到重复单、用撤销恢复；要彻底消除得给 `inv_outbound_order.source_ref` 加唯一键，另议。

`ConcurrentRequestException`（首次仍在执行）转成新增的 `REQUEST_IN_PROGRESS`（10410），不让它落到兜底的 500，
也不和「同键不同内容」的 `CONFLICT` 混成一个码：前者端上该退避重试，后者该进冲突页（2026-12-02 pocket 提出）。

## 2. 模块设计与计划

| 文件 | 改动 |
|---|---|
| `inventory-domain/.../TransferServiceImpl.java` | `ship` / `receive` / `cancel` 改用加锁读 |
| `inventory-domain/.../StockCountServiceImpl.java` | `post` / `cancel` 改用加锁读 |
| `shop-gateway/.../invbridge/OfflineSaleService.java` | `sell` 收防重键：走 `RequestIdempotencyPort`；去掉静默过滤 |
| `shop-gateway/.../portal/biz/BizOfflineSaleController.java` | 收 `Idempotency-Key` 头；请求体加校验 |
| `shop-app/src/test/.../InventoryFlowTest.java` | 并发收货 / 并发过账各只过账一次 |
| `shop-app/src/test/.../StockSyncWritebackTest.java` | 同键只扣一次、换内容冲突、非法行整单拒收 |

## 5. 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `InventoryFlowTest#concurrentReceiveAndPostEachHappenOnce` |
| AC2 | `StockSyncWritebackTest#sameKeyDeductsOnceAndReplaysTheDocNo`（含同键换内容 → CONFLICT） |
| AC3 | `StockSyncWritebackTest#invalidLineRejectsTheWholeSale` |
| AC2（处理中） | `OfflineSaleInFlightTest#duplicate_while_first_is_in_flight_is_request_in_progress`；`ErrorCodeUniqueTest`、`BackendI18nParityTest` 覆盖新码与三语文案 |

结果：见 §6。

## 6. 实现记录

测试（本机 MySQL，2026-12-02）：`InventoryFlowTest` 37/37（含 `concurrentReceiveAndPostEachHappenOnce`）、
`StockSyncWritebackTest` 18/18（含两条新用例）、`StoreLevelAccessFlowTest` 7/7、`NoIdPathAliasFlowTest` 3/3、
`BizEndpointPermTest` 12/12、`EndpointSnapshotTest` 1/1。

偏差：`NoIdPathAliasFlowTest` 里跨店线下卖出的用例原来发空行，现在空行先被校验挡成 400，改成发一行合法数据，
让它照旧验到「路径门店 ≠ X-Store-No → 403」。
