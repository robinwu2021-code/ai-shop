# TDD-门店状态三维拆分

状态：草稿（2026-12-02 用户定「拆」，方案待确认）
档位：1 · 依据：[n_base 领域实体 §2.1](design/数据库设计/n_base/03-领域实体.md)、[需求矩阵](design/数据库设计/n_base/02-需求矩阵-B端与运营端.md) B-D2-13/14/16/17、O-D2-10~15 · 动了：`mch_store` 列、端点、i18n、near-pay 门店状态映射
创建：2026-12-02 · 最后更新：2026-12-02

## 一句话

`mch_store.status` 现在一列承载五件事（商家停用、套餐降级只读、运营强制下线、开业待审、账号注销连带），运营端「停业 / 恢复营业 / 关店」无处可落。拆成**生命周期**、**营业**、**下线**三个正交维度，再用一个生成列给出「能不能接单」，十几处 `status='ACTIVE'` 的读点改读它。

## 现状（2026-12-02 代码盘点）

| 值 | 谁写 | 含义 |
|---|---|---|
| `ACTIVE` | 建店、启用、解除下线、套餐恢复、开业审核通过 | 正常 |
| `READONLY` | B 端停用 `StoreAdminServiceImpl.setStatus`；套餐降级 `MerchantPlanServiceImpl.downgrade`（同时 `plan_suspended=1`）；注销账号 `MerchantStaffServiceImpl.retireAccount` | 不接新单，已有单照常——**三种原因混在一个值里** |
| `SUSPENDED` | 运营违规 `STORE_OFFLINE`：`MerchantGovernServiceImpl.recordViolation` | 强制下线；门店行**不记**是哪条违规 |
| `PENDING_OPEN` | 开业审核 `StoreOperationalReviewServiceImpl` | 等开业准入 |

读点：C 端附近 / 搜索 / 商品可见（`StoreReachLoader`、`ReachSnapshotLoader`、`ReachMatcher`、`MerchantPortImpl.activeStoreNos`、`StoreDirectoryPortImpl.reachableActive`）、下单守卫 `OrderServiceImpl.open()`、门店主页 `StoreServiceImpl`（`closed`）、目录与价格（4 处，接受 `ACTIVE|READONLY`）、B 端身份解析 `BizIdentityResolverImpl`、储值 / 品牌 / 会员范围的原生 SQL（9 个类 `s.status='ACTIVE'`）、运营门店列表、near-pay 同步 `NearPayStoreProfile.status()`。前端：b-app 门店页、c-app `biz-store-row`（只认 `READONLY`，漏了 `SUSPENDED`）、ops-web `StoreGovernStatus`。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 商家停用门店：不接新单、已有单照常、C 端不可见；默认店不能停用（B-D2-13） | `status=DISABLED`；`setStatus` 守卫不变 |
| AC2 | 商家重新启用（B-D2-14） | `DISABLED → ACTIVE`；被强制下线或套餐只读时拒绝 |
| AC3 | 运营让门店停业 / 恢复，写原因；停业期间不接单（O-D2-10/11） | `business_state=PAUSED` + `pause_reason`；新端点 |
| AC4 | 运营强制下线挂在一条违规记录上，解除只负责解除；与营业状态独立（O-D2-12/13） | `offline_violation_no`；`recordViolation` / `restoreStore` 改写这列而不是 `status` |
| AC5 | 关店：未完成订单、未结资金检查不过直接拦；关店后编号不复用（O-D2-14） | `status=CLOSED`（终态）；新端点；`store_no` 唯一键本来就不复用 |
| AC6 | 冻结主体时名下门店全部停业（O-D2-15） | 冻结主体时批量 `business_state=PAUSED, pause_reason=ENTITY_FROZEN`；解冻时只恢复这个原因停的 |
| AC7 | 套餐降级只读与商家停用分开，补缴后恢复不误伤（现有行为） | 套餐只读只写 `plan_suspended`，`status` 不动 |
| AC8 | 「能接单」只有一个定义，所有读点一致 | 生成列 `accepting_orders` + `StoreAvailability` |
| AC9 | 存量数据迁移后可见性不变 | 回填规则 + 迁移前后对比查询 |

孤立项：B-D2-16「商家自己暂停营业」需求为待定，本 TDD 只给运营端开 `PAUSED`；B 端要开时只加端点，不动表。

## §1 影响面

- 会被改到：上面「现状」列出的写点 7 处、读点约 25 处、前端 3 端。
- 可复用：`MchViolation`（已有 `STORE_OFFLINE` 与 `storeNo`）；`StoreShelfPort.platformOffline/platformRestore` 不变。
- 不受影响：`operational_review` 系列字段（开业准入流程不动，只是 `PENDING_OPEN` 留在生命周期里）；门店资料、履约、服务范围。

## §2 方案

### 三个维度

| 维度 | 列 | 取值 | 谁改 |
|---|---|---|---|
| 生命周期 | `status`（沿用列名） | `PENDING_OPEN` 待开业 / `ACTIVE` 在用 / `DISABLED` 商家停用 / `CLOSED` 已关店（终态） | B 端启停、运营关店、开业审核 |
| 营业 | `business_state` 新 | `OPEN` / `PAUSED` | 运营停业恢复、主体冻结级联 |
| | `pause_reason` 新 | `OPS` / `ENTITY_FROZEN`（B 端开放后加 `MERCHANT`） | |
| | `paused_at` 新 | datetime(3) | |
| 下线 | `offline_violation_no` 新 | 违规号；空 = 未下线 | 运营违规处置 |
| 套餐只读 | `plan_suspended`（已有） | 0 / 1 | 订阅与套餐领域 |

**能接单** = `status='ACTIVE' AND business_state='OPEN' AND offline_violation_no IS NULL AND plan_suspended=0`，落成存储生成列 `accepting_orders TINYINT`，加索引。
**已有单能照常履约** = `status IN ('ACTIVE','DISABLED') AND offline_violation_no IS NULL`（替代现在的 `ACTIVE|READONLY`），只在 Java 侧 `StoreAvailability` 里定义一次。

### 契约变更

- 库表（`n_base.mch_store`；随 n_base 补充脚本发布，见下「迁移」）：加 `business_state varchar(8) NOT NULL DEFAULT 'OPEN'`、`pause_reason varchar(16)`、`paused_at datetime(3)`、`offline_violation_no varchar(32)`、生成列 `accepting_orders` + 索引 `(entity_no, accepting_orders)`；`status` 注释改为四个新值。
- 端点：
  - 新 `POST /ops/stores/{storeNo}/business-state` `{state: OPEN|PAUSED, reason}`，权限 `Perms.MERCHANT_BAN`（沿用解除下线 `/restore` 的码）。
  - 新 `POST /ops/stores/{storeNo}/close` `{reason}`，前置检查失败返回检查项清单；权限同上，P1 后接双人复核（O-D9-25）。
  - 改 `POST /biz/store/{storeNo}/status`：接受 `ACTIVE|DISABLED`；过渡期把 `READONLY` 当 `DISABLED` 收，响应只回新值。
  - `GET /ops/stores`、`GET /biz/stores*`：多回 `businessState`、`pauseReason`、`offline`（布尔 + 违规号）、`acceptingOrders`。
- near-pay 门店状态映射：`accepting_orders=1 → ACTIVE`；`status=DISABLED` 或 `plan_suspended=1 → READONLY`；下线、停业、待开业 → `DISABLED`；`CLOSED` → `DELETED`。与现在对 near-pay 的取值集合相同，不改对方。
- i18n：b-app / ops-web / c-app 新增「停业」「已关店」「已下线」及停业原因三语词条；`READONLY` 词条改指「已停用」。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-merchant/.../store/StoreAvailability.java` | 三个判断的唯一定义：`acceptsOrders`、`servesExistingOrders`、`visibleToCustomers`（= acceptsOrders；停业店主页显示「暂停营业」但不进附近） |
| 修改 | `MchStore.java` | 新字段与常量；删 `READONLY`/`SUSPENDED` 常量前保留一版 `@Deprecated` 读兼容 |
| 修改 | `StoreAdminServiceImpl.setStatus/create/setDefault` | 写 `DISABLED`；启用时检查下线与套餐只读 |
| 修改 | `MerchantGovernServiceImpl.recordViolation/restoreStore/searchStores` | 下线写 `offline_violation_no`；解除清空；列表按三维筛 |
| 新增 | `MerchantGovernServiceImpl.setBusinessState/closeStore` + `OpsStoreController` 两个端点 | 关店前置检查走现有订单、清分端口 |
| 修改 | 主体冻结（`recordViolation` 的 `SUSPEND` 分支与解冻） | 级联停业 / 只恢复 `ENTITY_FROZEN` |
| 修改 | `MerchantPlanServiceImpl.downgrade/restoreSuspended`、`EntityPlanPurchaseServiceImpl` 原生 SQL | 只改 `plan_suspended`，不再改 `status` |
| 修改 | `MerchantStaffServiceImpl.retireAccount` | 写 `DISABLED` |
| 修改 | 读点：C 端可达 4 处、`StoreDirectoryPortImpl`、`OrderServiceImpl.open()`、目录与价格 4 处、`BizIdentityResolverImpl`、`MchStoreMapper.selectActiveScope/lockActiveScope` 与 9 个原生 SQL 类 | 「接单类」改读 `accepting_orders=1`，「履约类」改用 `StoreAvailability.servesExistingOrders` |
| 修改 | `NearPayStoreProfile.status()`、`StoreSnapshotReader` | 按上面映射 |
| 修改 | b-app `pages/stores/index.vue`、c-app `biz-store-row.vue`、ops-web `lib/types/store.ts` + `stores-tab.tsx` + `credit-tab.tsx` | 新状态展示与按钮 |

### 迁移（存量回填，一条事务）

| 旧 | 条件 | 新 |
|---|---|---|
| `ACTIVE` | — | `ACTIVE` |
| `PENDING_OPEN` | — | `PENDING_OPEN` |
| `READONLY` | `plan_suspended=1` | `ACTIVE` + `plan_suspended=1` |
| `READONLY` | `plan_suspended=0` | `DISABLED` |
| `SUSPENDED` | — | `operational_review` 待审 / 驳回 → `PENDING_OPEN`，否则 `ACTIVE`；`offline_violation_no` = 该店最近一条 `STORE_OFFLINE` 违规号（找不到填 `LEGACY`） |

迁移前后各跑一次「每个门店的 accepting_orders 与旧规则 `status='ACTIVE'` 是否相同」，不同的行列出、整批停。
发布路径：`mch_store` 的建表在 n_platform 设计 DDL，主库 `db/migration`（V727）的 Flyway 配置已移除——**先确认这张表现在由哪个脚本集演进**（盘点未找到运行器），确认前不写迁移文件。这是动手前的第一步。

## §5 对账三 · 实现 → 需求（测试，实现时填）

| AC | 测试 |
|---|---|
| AC1–2 | `StoreAdminServiceImplTest#disable_*`、`#enable_rejects_offline_or_plan_suspended` |
| AC3 | `MerchantGovernServiceImplTest#pause_requires_reason`、`#paused_store_rejects_orders` |
| AC4 | `#offline_records_violation_no`、`#restore_clears_only_offline` |
| AC5 | `#close_blocked_by_open_orders`、`#closed_is_terminal` |
| AC6 | `#entity_freeze_pauses_stores_and_unfreeze_restores_only_entity_frozen` |
| AC7 | `MerchantPlanServiceImplTest#downgrade_keeps_status` |
| AC8 | `StoreAvailabilityTest`（真值表）+ `OrderServiceImplTest#open_uses_accepting_orders` |
| AC9 | 迁移对比查询的真实输出贴这里 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | 用户定：拆三维（n_base S4 三件事之一） |
