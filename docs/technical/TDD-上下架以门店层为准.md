# TDD-上下架以门店层为准

状态：已实现（分支 `claude/retail-c3-shelf-a97929`，未合入 v2）
关联需求：`docs/technical/零售-任务清单.md` G07；出处 `泛零售-领域对象-商品域.md` 差距 D09、D16
创建：2026-12-22 · 最后更新：2026-12-22

一件商品在不在售，事实在门店层：哪家店卖、哪家店不卖。商品上的 `on_sale` 是这份事实的汇总，给列表、统计和收银快照用。本篇做两件事：让商品上的值只由门店层重算；给「被平台压下」一个自己的标记，不再靠原因文字与驳回区分。

## 验收标准

- AC1：Given 多门店商家的草稿商品点过一次下架（各店都是停售） When 提交并过审 Then 归属门店在售，商品值为 1。
- AC2：Given 一件待审商品 When 平台驳回 Then 所有门店停售，商品值为 0。
- AC3：Given 门店被平台下线、商品随后变成未过审 When 平台恢复门店 Then 该店这件商品仍停售，商品值为 0。
- AC4：Given 门店 A 被平台下线，之后商品被平台下架 When 平台恢复门店 A Then 商品不回架，「被平台压下」标记仍在。
- AC5：Given 门店被平台下线期间，商家自己把一件商品下架 When 平台恢复门店 Then 这件商品仍停售。
- AC6：Given 一件商品 When 被平台强制下架或下架 Then `platformSuspended` 为真；When 只是审核驳回 Then 为假；When 之后过审，或已过审商品由商家重新上架 Then 回到假。
- AC7：主代码里给商品 `on_sale` 赋值的地方只有一处，由约束测试守住（演示数据除外）。
- AC8：Given 单店商家 When 过审、上下架 Then 仍不产生门店行，对外表现与改之前一致；停业门店的在售行仍不能把商品值顶成 1。
- AC9：Given 从 V1 建出的库，或停在 V8 的存量库 When 跑模块迁移 Then `prd_goods.platform_suspended` 存在，已有行为 0，其他列不变。

不做：不改 `prd_store_sku.on_sale`（SKU 粒度的另一个事实，见 §1）；不改商家域「门店暂停、停用、恢复营业」的代码；不改 `trade`、网关；不改 Pocket、ops-web；不执行存量修数。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点（模块 / 接口 / 表） |
|---|---|---|
| AC1 | 审核先动门店层 | `OpsGoodsAuditServiceImpl`、`MerchantGoodsEditServiceImpl` 改调 `StoreShelfRows#openForSale` |
| AC2 | 驳回先动门店层 | `OpsGoodsAuditServiceImpl` 改调 `StoreShelfRows#takeDown` |
| AC3、AC4、AC5 | 恢复门店只恢复该恢复的 | `StoreShelfRows#restoreStore`、`#suspendGoods`、`#toggle` |
| AC6 | 强制下架有区别于驳回的标记 | `prd_goods.platform_suspended`；`GoodsVO`、`OpsGoodsListVO` 加只增字段 `platformSuspended` |
| AC7 | 商品上的值只由门店层重算 | `StoreShelfRows#settle`；约束测试 `GoodsOnSaleSingleWriterTest` |
| AC8 | 既有约定不变 | 现有 `StoreGoodsFlowTest`、`StoreScopedVisibilityFlowTest`、`SuspendedStoreWindDownFlowTest`、`OpsStoreGovernFlowTest` |
| AC9 | 加列走模块迁移 | `db/n_trade/V10__goods_platform_suspended.sql` |

**孤立项**：没有。

## §1 现状与影响面

以下是读代码得出的。两条差距都属实。

### 「在售」记在哪

| 位置 | 是什么 | 谁写 |
|---|---|---|
| `prd_catalog_item.enabled`（`catalog_version_no` 为空串的行） | 这家店卖不卖这件商品 | 只有 `StoreShelfRows` |
| `prd_goods.on_sale` | 主体级总闸，本应是上一行的汇总 | 五个类、十处（见下） |
| `prd_store_sku.on_sale` | 某个 SKU 在这家店是否在售 | 没有业务代码写；只有 `StoreSnapshotSqlMapper` 读，空按在售 |

第三处粒度不同，不是同一个值的第三份，所以本篇只处理前两处。D16 说「记在三处」，准确的说法是两处加一个没人写的 SKU 级开关。

写 `prd_goods.on_sale` 的十处：`MerchantGoodsToggleServiceImpl` 一处、`OpsGoodsAuditServiceImpl` 两处、`OpsGoodsGovernServiceImpl` 四处、`MerchantGoodsEditServiceImpl` 一处、`GoodsSaveEngine` 两处。其中只有商家上下架和平台下线门店这两处按门店行重算，其余八处直接赋值。`ProductDemoSeeder` 造演示数据，另算。

读侧的共同约定：一条门店行都没有，各店跟随商品值；有任意一条，没有行的店就是不卖。

### 会不一致的路径

| # | 路径 | 结果 | 本篇 |
|---|---|---|---|
| 1 | 草稿先点「下架」（下架不要求过审），多门店播出全 0 的行；之后过审 | 商品值 1，没有一家店在卖 | 修，AC1 |
| 2 | 门店恢复时先把行改回 1，再判商品是否过审 | 未过审的商品，行是 1 | 修，AC3 |
| 3 | 门店下线打标记；商品又被平台下架，行上标记不清；门店恢复 | 商品值与行都回到 1，**平台处置被绕过** | 修，AC4 |
| 4 | 门店下线期间商家自己下架，标记仍在；门店恢复 | 替商家重新上架，违反 `StoreShelfPort` 的约定 | 修，AC5 |
| 5 | 驳回只改商品值 | 停业门店的在售行留着 | 修，AC2 |
| 6 | 商品值只数能接单的门店，但门店暂停、恢复营业时没有人重算 | B 店暂停、A 店下架后商品值 0；B 店重开，B 行是 1 而商品值仍是 0 | 不修，见 §6 |
| 7 | 商品有归属门店（ADR-031），首次上架仍给主体下其他店播在售行 | 归属店下架后，其他店的行让商品值一直是 1 | 不修，见 §6 |

### 强制下架与驳回

`forceOff` 把审核结果写成 `REJECTED`，与驳回同值，只差原因以「平台强制下架：」开头。`platformSuspendGoods`（运营端按 SKU 下架）保持 `APPROVED`，原因以「平台下架：」开头，看上去与商家自己下架一样。商品上没有可以查询的标记。

- 可直接复用：`StoreShelfRows`、`CatalogItems#on`、`GoodsWriteSupport`、`TradeSchemaMysqlTest`。
- 会被改到的：上面五个写入类、`OnSaleEffects`（不再播门店行，只发事件）、`GoodsVO` 与 `OpsGoodsListVO` 及其装配处。
- 明确不受影响的：买家侧的可见性判断（`GoodsVisibility` 逐店判，不改）；收银快照的 SQL；下单校验；`StoreShelfPort` 的签名。

## §2 方案

### 契约变更

- 端点：不增不改路径。商家商品详情与列表、运营商品详情、运营商品池列表的返回里新增 `platformSuspended`（布尔，只增）；买家侧恒为 null。
- 库表：`prd_goods` 新增 `platform_suspended tinyint NOT NULL DEFAULT 0`。迁移 **`V10__goods_platform_suspended.sql`**，**带 DDL**。`V9` 已被分支 `claude/happy-euclid-019e32` 占用，所以跳到 10。
- 权限码、i18n 词条、配置项：无。

### 门店层是唯一入口

`StoreShelfRows` 对外只有「门店层发生了什么」这几种操作，每一种先写门店行，再由唯一的私有方法 `settle` 把商品值算出来。调用方随后带版本号写回商品行，并发上下架事件。

| 操作 | 谁调 | 门店行 |
|---|---|---|
| `toggle` | 商家上下架 | 只改这家店；第一次按店操作时先按改之前的状态播齐其他店。下架时清这家店的平台标记 |
| `openForSale` | 过审兑现、免审提交 | 多门店且没有行时按经营类目播齐；上架的那家店置为在售。清商品的平台标记 |
| `takeDown` | 驳回、改后重审 | 全部停售；门店下线的标记留着，过审后门店恢复时仍能回来 |
| `suspendGoods` | 强制下架、平台下架 | 全部停售并清门店行上的标记，置商品的平台标记 |
| `suspendStore` | 平台下线门店 | 这家店在售的停售并打标记 |
| `restoreStore` | 平台恢复门店 | 商品已过审才恢复带标记的行；否则只清标记 |

草稿换版（在售商品改完发布）不改变哪家店在卖，所以不动门店层，也不动商品值。

### 怎么重算

- **有门店行**：任一能接单的门店在售，商品值就是 1。停业门店的行不算，否则停业店会把货顶回买家列表。
- **没有门店行**：单店商家一直不写行，读侧按「各店跟随商品值」理解。这时零行加商品值就是门店层的压缩写法，值取这次操作给出的上或下。它仍然只在 `settle` 里写。
- **刚上架或刚恢复的那家店算作能接单**，只用于 `openForSale` 与 `restoreStore`。过审时门店可能还没开业，恢复时商家域的事务还没提交；不算进来，开业后没有人会替商家再上架一次。商家自己 `toggle` 不享受这一条。

每次写门店行都重算，不设定时任务。

### 锁的顺序

一律先锁商品行、后写门店行。审核与平台处置原来不锁商品行、靠版本号发现冲突；现在它们要先写门店行，不加锁会与商家上下架互相等待。`GoodsWriteSupport#lockByNo` 先取商品定出主体，再锁归属，最后锁商品行，与商家侧顺序相同。

### 平台标记放在商品上

强制下架与平台下架针对整件商品，单店商家又没有门店行可放，所以放 `prd_goods`。不新增审核状态值：`REJECTED` 的含义「要改完重新过审」对强制下架仍然成立，端上和筛选也不用改。标记回答的是另一个问题：这次停售是不是平台压下的。

- 置 1：`forceOff`、`platformSuspendGoods`。
- 清 0：任一次过审；已过审商品由商家重新上架。
- 重新提审后又被驳回，保持 1：平台的处置还没有解除。

## §3 存量处理

迁移只加列，不改数据。上线前在门店交易库只读核对，下面几条都应为 0 行。能接单的门店号先从平台基础库取：

```sql
SELECT store_no FROM mch_store WHERE accepting_orders = 1 AND deleted = 0;
```

```sql
-- 甲：商品值是 1，有门店行，但没有一家能接单的店在售
SELECT g.goods_no, g.entity_no, g.store_no FROM prd_goods g
WHERE g.deleted = 0 AND g.on_sale = 1
  AND EXISTS (SELECT 1 FROM prd_catalog_item c
              WHERE c.goods_no = g.goods_no AND c.catalog_version_no = '' AND c.deleted = 0)
  AND NOT EXISTS (SELECT 1 FROM prd_catalog_item c
              WHERE c.goods_no = g.goods_no AND c.catalog_version_no = '' AND c.deleted = 0
                AND c.enabled = 1 AND c.store_no IN (/* 能接单的门店号 */));

-- 乙：商品值是 0，却有能接单的店在售
SELECT g.goods_no, c.store_no FROM prd_goods g
JOIN prd_catalog_item c ON c.goods_no = g.goods_no AND c.catalog_version_no = '' AND c.deleted = 0
WHERE g.deleted = 0 AND g.on_sale = 0 AND c.enabled = 1 AND c.store_no IN (/* 能接单的门店号 */);

-- 丙：没过审，却有门店在售或商品值是 1
SELECT DISTINCT g.goods_no, g.audit_status, g.on_sale FROM prd_goods g
LEFT JOIN prd_catalog_item c ON c.goods_no = g.goods_no AND c.catalog_version_no = '' AND c.deleted = 0
WHERE g.deleted = 0 AND g.audit_status <> 'APPROVED' AND (g.on_sale = 1 OR c.enabled = 1);

-- 丁：被平台压下、还没有标记
SELECT goods_no, audit_status, audit_reason FROM prd_goods
WHERE deleted = 0 AND platform_suspended = 0 AND on_sale = 0
  AND (audit_reason LIKE '平台强制下架：%' OR audit_reason LIKE '平台下架：%');
```

| 组 | 怎么修 |
|---|---|
| 甲 | 逐件看。货本来该卖（路径 1）就由商家在门店点一次上架；不该卖的把商品值改为 0 |
| 乙 | 看是不是平台处置过：是，把门店行改为 0；不是，由商家点一次上架，商品值随之重算 |
| 丙 | 门店行与商品值都改为 0。没过审的商品不能在售，不需要逐件判断 |
| 丁 | `platform_suspended` 置 1。原因前缀是代码写死的，可以按前缀补 |

改数由有权限的人执行，先备份并确认备份里有数据行。不修也不影响升级：代码对没有核对过的行照旧读，下一次上下架会把那一件算对。

## §4 测试

- `GoodsShelfSourceFlowTest`：AC1–AC6，走真实接口。
- `GoodsOnSaleSingleWriterTest`：AC7，扫主代码源文件。
- `TradeSchemaMysqlTest`：AC9，本机 MySQL。
- AC8 由现有用例覆盖，改动前后逐条对比。

## §5 上线

带 DDL。应用账号没有建表权限的环境，`V10` 由有权限的账号先执行。旧包不认识新列，但新列有默认值，回退到旧包不受影响。

## §6 留给后面的

- **门店暂停、恢复营业后没有重算**（路径 6）。触发点在商家域的 `StoreAdminServiceImpl` 等处，需要它在状态变化后调商品域一个「按门店重算」的端口。补上之后，「刚上架的店算作能接单」这条例外可以去掉。
- **给非归属门店播在售行**（路径 7）。按 ADR-031 商品只属于一家店，其他店不该有在售行；但现有用例与收银读法仍允许在别的店上架，要先定口径。
- **关掉审核时，商家能自己解除强制下架**。`goods.audit=off` 时被强制下架的商品重新保存就自动过审，标记随之清掉。用户 2026-12-22 定：保持现状，不对带标记的商品强制走人工审核。
- **契约文件**：`docs/api/openapi-b.yaml` 由旧端 `b-app` 的类型生成，没有跟着加 `platformSuspended`。
- **端上展示**：Pocket 与 ops-web 可以用 `platformSuspended` 显示「被平台下架」，不必再认原因前缀。
