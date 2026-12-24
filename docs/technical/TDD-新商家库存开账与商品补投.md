# TDD-新商家库存开账与商品补投

状态：代码已完成，未推送、未部署（用户 2026-12-23 批准，含改独立仓库 `../inventory` 与默认档案带 `PRODUCTION`）
关联需求：[非餐饮交接清单](非餐饮-交接清单-2026-12-23.md) §2 的 X23；X13、X14 已修（`7419df6dc0`、`f8e2ab8ff6`）
创建：2026-12-23

档位：1（库存服务加一个端点；商城加一个后台任务。不动库表、权限、文案）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 新商家建第一个商品后，库存服务上有它的账本和业务档案，不用人上服务器跑脚本 | §2.1、§2.2 |
| AC2 | 同一商家并发、重复开账只有一本账，已有的账本和档案不被改动 | §2.1 |
| AC3 | 开账之前就建好的记库存商品，开账后自动补成物料 | §2.2 |
| AC4 | 已经漏掉的老商家，跑一次任务能补齐；重复跑没有副作用 | §2.3 |
| AC5 | 库存服务不通时不丢：商品事件留在发件箱重投 | §2.2 |
| AC6 | 建商品时填的初始库存进得了库存服务，商家不用再盘一次；重投不会盖掉之后的盘点（X34，2026-12-24） | §2.4 |

## §1 现状（对着代码核实）

| 现象 | 原因 |
|---|---|
| 新商家的所有库存调用都回 `NOT_FOUND owner` | 账本只能由人在 .81 上跑 `deploy/ume/inventory-svc-shop/03-onboard-81.sh owner`；服务按设计不自动开账 |
| 开账后，之前建的菜仍没有物料 | `ServiceItemProjectionConsumer` 把「没有账本」当成不可恢复的错误，记警告后放过，事件算处理成功，之后不再补 |
| 商城不能自己开账 | 开账接口只认运维令牌，商城用的是系统凭证。运维令牌还能改写入方、导入数据，不应该交给商城 |

## §2 方案

### 2.1 库存服务：系统凭证可调的开账接口

`PUT /api/inventory/v1/system/owners/{externalRef}`，请求体 `{"name": "商家名称"}`，返回 `{"ownerId": "...", "created": true}`。

- 放在现有的 `/system/` 前缀下，只认系统凭证，只能开本系统（SHOP）的账本。
- 没有账本：同一个事务里建账本、装本系统的默认档案，`created=true`。已有：原样返回，档案和名称都不动，`created=false`。
- 两个请求同时开：靠现有的唯一约束，后到的读回已有的那本。
- 默认档案随服务打包（`inventory-default-profiles/SHOP.json`，与 `deploy/ume/inventory-svc-shop/profile-shop.json` 相同，都带 `RESERVATION` 与 `PRODUCTION`）。没有默认档案的系统调这个接口回 400。
- `inventory-client` 加 `openOwner(ownerRef, name, actor)`，另加 `Session.items()`（服务上原有的 `GET /items`），补漏任务用它找出没建成的物料。
- 人工脚本 `03-onboard-81.sh owner` 照旧能用，没有改。

### 2.2 商城：遇到没有账本就开，开完补投

只改 `ServiceItemProjectionConsumer` 这一个出口：

1. 服务回 `NOT_FOUND`，且参数是 `owner`：调开账接口，名称取商家名称。商城没有这个商家就不开，照旧跳过。
2. `created=true`：这家记库存、但服务上还没有物料的商品，调用现成的 `InventoryProductPort.publishModeChanged(..., true)` 重新发事件，消费者会建物料。
3. 重做当前这一条。
4. 开账失败就抛出，留给发件箱重投。

不记库存的商品也会触发开账：餐饮新菜默认不记库存，没有账本时付清后的分配仍会报「没有账本」。

限制：账本刚开出来、补投还没发完时进程崩溃，剩下的商品不会自动补，要跑一次 §2.3 的任务。

其他 `NOT_FOUND`（例如物料不存在）照旧跳过。下单、占货不开账：账本应在建商品时就有，占货时再开只会让下单变慢。

### 2.3 商城：补漏任务

任务 `inventory-ledger-repair`，默认停用，由人在任务页点「立即执行」。对每个有商品的商家调一次开账接口，再对服务上查不到物料的记库存商品重新发事件。
一个商家失败不影响别的，再点一次会从头补，已补好的不重复。
它要 `SHOP_JOB_ENABLED` 打开才有（X16 已修好，打开后应用能起来）。没打开时，老商家可以靠「再保存一次任意商品」触发 §2.2。

### 2.4 初始库存跟着商品事件走（X34）

原因：建商品时商城当场把初始库存发给库存服务，但物料要等提交之后由 `SKU_UPSERTED` 事件建。那一刻一定查不到物料，商城记一行日志就放过，之后也没有人补。所以不是同步慢，是从来没有同步。

改法：

- `SKU_UPSERTED` 的载荷加两个字段：`initialStock`（这个 SKU 新建时填的库存，不是新建则为空）、`initialStoreNo`（商品所属门店）。旧事件没有这两个字段，照旧处理。
- `ServiceItemProjectionConsumer` 建好物料后，`initialStock` 大于 0 就在那家店落一张盘点单（`NewSkuStock`）。新商家在同一条事件里先开账、再建物料、再设数。
- 这件货在这家店已经有过库存往来就不设。事件会重投：可能上一次其实设成了，也可能晚于商家自己盘的那一次。
- 设不成就抛出，由发件箱重投，不再只记日志。
- 建商品的事务里不再调用库存服务，服务不通时商品照样建得出来。
- 只在 `stock-authority=INVENTORY` 时设。`PLATFORM` 时初始库存照旧写进门店库存。

限制：

- 从提交到消息送达之间（通常不到一秒）下单，仍会报库存不足。
- 建的时候不记库存的商品，填的数不会进库存服务；之后改成记库存，要盘一次。餐饮新菜默认不记库存，属于这种。
- 修复之前建的商品不会补，要盘一次。

## §3 不做

- 不在商家入驻时开账。入驻走平台库，那一刻服务不通就会挡住入驻；建第一个商品时再开，效果一样。
- 不让服务在任意调用时自动开账。商家号写错会开出一本没人认得的账。
- 不改库表。

## §4 上线

**必须先发库存服务，再发商城。** 商城先发时，旧服务上没有这个接口，每次开账都按「服务故障」算；
开账和下单占货共用一个熔断器，连着失败几次会让所有商家的占货一起被挡。

合并时也一样：商城的代码要用新的 `inventory-client`，先在 `../inventory` 的分支 `claude/owner-auto-open-x23` 上 `mvn install`，商城才编得过。
回退商城即可，多开的账本是空的，没有影响。

## §5 验收

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC3 | `NewMerchantInventoryNativeIT#aMerchantNobodyOnboardedCanSell`：真库存服务加 MySQL，没开过账，前两件漏掉，第三件触发开账，三件一起占到货 | 绿 |
| AC2 | 库存服务 `OwnerOnboardingFlowTest`（再开一次名称和档案不变）；`NewMerchantInventoryNativeIT#concurrentOpeningsShareOneLedger`（MySQL 上同时开八次） | 绿 |
| AC4 | `InventoryLedgerOpeningTest#repairIsIdempotentAndIsolatesFailures` | 绿 |
| AC5 | `InventoryLedgerOpeningTest#openingFailureIsRetried`：开账时服务不通，消费者抛出 | 绿 |
| AC6 | `InventoryLedgerOpeningTest#initialStockFollowsTheItem`；`NewMerchantInventoryNativeIT#aMerchantNobodyOnboardedCanSell`（真库存服务加 MySQL：新商家第三件带 30 件，建完就有；盘成 8 之后重投、晚到都仍是 8） | 绿 |

没验到：没有经过完整的发件箱投递；补漏任务没有在真实的任务平台上点过。

## §6 用户已定（2026-12-23）

1. 同意改库存仓库，加 2.1 的接口。
2. 默认档案带 `PRODUCTION`。餐饮占库存、扣料走的「需求计划」接口全部要求它，没有就被拒（10403）。凭证不用重签。

**已经开账的老商家不会自动补档案**：2.1 对已有账本一律不动。要逐家补一次，属正式环境操作，另外批准；.81 上现有账本的档案没有查。

建商品时填的初始库存设不进库存服务，原来不在本方案内，已由 §2.4 补上。
