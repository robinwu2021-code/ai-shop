# TDD-零售验证缺陷六-后端

状态：已实现（未部署）
关联需求：[零售-核心链路验证-2026-12-23](零售-核心链路验证-2026-12-23.md) §14.6 的 D72；`permLabels` 与两件只读查证见 [零售-任务清单](零售-任务清单.md) §110.2 #2、§111.4 #3
创建：2026-12-26 · 最后更新：2026-12-26

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1（D72） | `GET /biz/roles` 的店主角色名跟随请求语言 | 词条 `role.platform.owner` |
| AC2（D72） | 其余内建岗位逐个核过，平台脚本起过的名字都能翻译 | `PlatformRoleNames` |
| AC3 | `GET /biz/roles` 的 `permLabels` 跟随请求语言 | `MerchantRoleServiceImpl#toVO` → `BizPerms#labelOf` |

**孤立项**：两件只读查证（交易库结构差异、`prd_spec_value_usage`）只出结论，见附注一、附注二，没有代码。

## §1 现状与影响面

- 内建岗位名由 `PlatformRoleNames` 翻译：库里的名称与简体词条一致，才换成请求语言。没有词条的，原样给库里的简体。
- 内建岗位的来源有三处，逐个核对如下。

| 岗位 | 平台起过的名称 | 简体词条 | 核对 |
|---|---|---|---|
| `OWNER` | 老板 | 没有 | **漏**，本次补 |
| `MANAGER` | 店长 | 店长 | 对 |
| `CLERK` | 收银员（模板、`18-role-p0.sql`）；店员（`05-seed-biz-roles.sql`、V642） | 收银员 | **「店员」漏**，本次补 |
| `PICKER` | 理货员；仓管（`18-role-p0.sql`） | 理货员 | 对，「仓管」上一拨已补 |
| `COURIER`、`CS`、`ORDER_TAKER`、`TECHNICIAN` | 各只有一个名称 | 一致 | 对 |
| `FINANCE`、`PRODUCT_MANAGER`、`MARKETING`、`RECEPTIONIST` | 只在模板（V7） | 一致 | 对 |
| `FNB_WAITER`、`FNB_CASHIER`、`FNB_MANAGER` | 只在模板（V8） | 一致 | 对 |
| `BEAUTY_MANAGER` | 只在模板（V12） | 一致 | 对 |

- `CLERK` 叫「店员」的情形：跑过 `05-seed` 而没跑 `18-role-p0` 的库。后者会把它改成「收银员」。
- `toVO` 同时给 `GET /ops/biz-roles` 用，它的 `roles[].permLabels` 会一起跟随语言。运营端页面显示的是另一个字段 `points[].label`，不受影响。
- 不受影响：登录时的身份名（`auth.identity.role.*`）、员工日志里的权限名。日志是存下来的文字，仍记简体。

## §2 方案

### 契约变更

- 端点：不新增。`GET /biz/roles`（以及复用同一结构的建、改角色与 `GET /ops/biz-roles`）的 `name`、`permLabels` 跟随请求语言。
- i18n 词条：新增 `role.platform.owner`，简「老板」、繁「老闆」、英「Owner」、阿「المالك」，与 Pocket 的 `role_owner` 一致。
- 库表、迁移、权限码、配置项：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-app/…/i18n/messages*.properties` | 四份各加 `role.platform.owner` |
| 修改 | `PlatformRoleNames` | `CLERK` 的旧名「店员」也算平台起的 |
| 修改 | `MerchantRoleServiceImpl#toVO` | 权限名改用 `BizPerms#labelOf` |
| 修改 | `RoleVO` | 字段说明改成跟随请求语言 |
| 修改 | `BackendI18nParityTest` | 店主岗位的名称取自 V642，与简体词条对账 |

### 口径

- 店主的权限是通配 `*`，它不是一个权限码，没有名称，`permLabels` 仍是 `["*"]`。Pocket 不显示这一行。
- 商家自己起的岗位名、运营改过的内建岗位名，照旧原样显示。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | `RoleLabelsTest#theOwnerIsNamedInTheRequestLanguage`、`BackendI18nParityTest`（7 条） | ✅ |
| AC2 | `RoleLabelsTest#everyNameThePlatformGaveIsTranslated`、`PlatformRoleNamesTest`（2 条） | ✅ |
| AC3 | `RoleLabelsTest#permissionsAreNamedInTheRequestLanguage` | ✅ |

另跑了 `BuiltinRolePointsTest`、`PermLabelTest`、`BizRoleSeedTest`，合计 6 个类 20 条全过（2026-12-26）。
没有跑：全量、场景大套件（含 `MerchantRoleFlowTest`、`BizRoleSingleSourceFlowTest`）、真 MySQL；没有在运行中的服务上验证。

## §6 对账二 · 设计 → 实现

与 §2 一致。没做、留给以后的：

- `GET /ops/biz-roles` 的 `points[].label` 仍是简体，运营端预置岗位页显示的就是它。
- `GET /biz/role-perms` 的 `label` 取自功能点目录表里的名称，也仍是简体。Pocket 先用它，岗位自己带的权限再用 `permLabels` 盖过去，所以没勾上的权限仍可能显示简体。

## 附注一 · 交易库从零建与本机存量库的结构差异（只读查证，2026-12-26）

**结论：1035 行全部看完，按默认配置没有一行会影响运行，也不用补迁移。那次对比没有比检查约束，这里补比，查出 1 处会影响运行：存量库拒收没有会员号的餐饮散客单。**

比法：另起一个临时 MySQL 9.7.4 实例，按顺序执行 `db/n_trade` 的 V1–V25，得到 83 张表（加历史表是 84 张，与验证文档 §13.2 一致）；本机 `ai_shop_rv_trade` 只读导出，140 张表（含历史表）。两边比列、索引、检查约束、外键、表注释。

**1035 的来历**：两边的列清单（类型、可空、默认值、附加属性）逐行对比，正好 1035 行，等于下面前两类之和。

| 类别 | 数量 | 影响运行吗 | 归哪类 |
|---|---|---|---|
| 多表：存量库多 56 张 | 961 行（每列一行） | 不影响，见下 | 存量库自己的历史 |
| 默认值不同 | 37 列、74 行 | 不影响，见下 | 存量库自己的历史 |
| 检查约束不同 | 1 处（不在 1035 里） | **影响** | 存量库没跑 53 号脚本，见下 |
| 检查约束只是名字不同 | 1 处（不在 1035 里） | 不影响 | 存量库自己的历史 |
| 注释不同 | 2 张表的表注释、`ord_status_log` 8 列的列注释（不在 1035 里） | 不影响 | 存量库自己的历史 |
| 少表、多列、少列、类型或长度、可空、列顺序、排序规则、索引、外键 | 0 | — | — |

### 多出的 56 张表

来自本机脚本 `~/.local/var/ai-shop-rv/addtabs.sql`：用 `CREATE TABLE … LIKE` 从旧主库整批复制来的，不是迁移漏建。

- 23 张代码会经交易库读写，已在 `backend/known-trade-tables-not-migrated.txt` 逐张登记不建的理由（功能没启用、缺表时读作空表等）：`ord_channel_admission_guard`、`ord_channel_import`、`ord_channel_policy`、`ord_channel_quote`、`ord_ent_authorization`、`ord_ent_order_use`、`ord_ent_payment_seal`、`ord_ent_service_order`、`ord_ent_source_decision`、`ord_external_certificate_use`、`ord_manual_price_adjustment`、`ord_manual_service_admission`、`ord_points_binding`、`ord_points_refund_binding`、`ord_points_refund_execution`、`ord_points_source_fact`、`ord_pricing_fee_advice`、`ord_pricing_fee_application`、`ord_pricing_fee_reconciliation`、`ord_pricing_fee_scope`、`ord_pricing_funding_source`、`ord_refund_coupon_scope`、`ord_refund_execution`。
- 33 张没有代码经交易库读写（`TradeTablesInMigrationTest` 守着这一点）：`ord_channel_after_sale`、`ord_channel_after_sale_line`、`ord_channel_fulfillment_evidence`、`ord_channel_funding_history`、`ord_channel_preparation`、`ord_express_pickup`、`ord_industry_amendment`、`ord_industry_amendment_line`、`ord_industry_fee_line_adjustment`、`ord_industry_fulfillment`、`ord_industry_fulfillment_progress`、`ord_industry_receivable_adjustment`、`ord_invoice_data_fill`、`ord_invoice_request`、`ord_manual_price_policy`、`ord_points_command`、`ord_points_earn_rule`、`ord_points_earn_rule_revision`、`ord_points_integration_policy`、`ord_points_placement`、`ord_points_recovery_cursor`、`ord_points_refund_retry`、`ord_points_source_counter`、`ord_points_work_cursor`、`ord_pricing_fee_revision`、`ord_pricing_fee_rule`、`ord_pricing_template`、`ord_pricing_template_revision`、`ord_store_pricing_config`、`ord_store_pricing_revision`、`prd_stock_restore`、`prd_stock_sync_log`、`prd_store_stock_sync`。
- 56 张里只有 `ord_refund_coupon_scope` 有数据（26 行）。它只在 `shop.refund.closure.enabled` 打开时读写，默认关，用户 2026-12-24 定不建。**在从零建的库上打开这个开关之前，要先建这张表。** 这 26 行都是 12-24 写的。

### 默认值不同的 37 列

- 36 列是 `tenant_no`，存量库有默认值 `MAIN`，从零建的没有。这是测试库以前手工补的。现在的代码不靠它：实体插入由 `AuditMetaObjectHandler` 填 `MAIN`，手写的插入语句都写了 `tenant_no`（36 张逐张查过主代码）。以后绕过这两条路写数据（如手工脚本）要自己写上：可空的列会留下空值，按租户查的语句就看不到那一行。
- 1 列是 `ord_cart_item.selected`，存量库默认 1，从零建的没有。两处加购（`CartServiceImpl`、`CartWritePortImpl`）都明写已选中。

### 影响运行的 1 处：餐饮散客建单约束

- `ord_create_intent` 的客户归属约束，从零建的库（V23）收没有会员号的餐饮单，存量库不收。在临时实例上用两边的表结构各插一行验证过：从零建的写入成功，存量结构报 3819。
- 原因：放宽的条文只写进了 V23 的建表语句，V23 遇到已有的表就跳过。已有的库要另跑 `deploy/ume/v2-166-release/53-trade-food-party-intent.sql`（结构已批准，执行另批）。
- **本机存量库连 53 号脚本也跑不动**：表是用 `LIKE` 复制的，约束名变成了 `ord_create_intent_chk_1`，脚本按 `ck_counter_intent_party` 找不到就停。要先把这两条约束改回原名。两边对其余来源（含零售）的条文相同，零售不受影响。
- **正式交易库**：仓库里没有 53 号脚本的执行记录，本次没有连正式库。照 `TDD-交易库迁移补齐在用表.md` §2.3 的只读查询核对，`allows_food` 为 0 就是还没跑。

### 该不该补迁移

从零建的库不缺东西，不用补。已有的库差的只有上面这条约束，现行做法是手工脚本；要不要改成一份迁移让两边自动对齐，由用户定，本次没有加。

## 附注二 · `SplitSpecTemplateReads` 与 `prd_spec_value_usage`（只读查证，2026-12-26）

**结论：默认不会调到，从零建的库与现场按现有配置都不会报错。这张表不该建，这段代码可以删。**

- **什么时候调到**：只有配置 `shop.product.split-spec-template-reads=true` 时才装配。默认没有这项，字段为空，规格都走合并后的 `prd_spec_usage`。全仓库的配置、部署目录、本机启动脚本都没有打开它，只有 2026-11-28 旧候选库的验收记录写着开过。
- **表该在哪**：不该在任何库。它是旧候选交易库（`n_trade`）的表，2026-11-27 定并入 `prd_spec_usage`（加 `value_no` 列），该表由 `db/n_trade/V1` 建。所以没有迁移建它，`known-trade-tables-not-migrated.txt` 已登记理由；本机五个库没有它是对的。
- **现场会不会报错**：现场用的是 `n_trade_full`，按仓库里的对账记录没有这张表，开关也没有开，不会报错。本次没有连现场核对实际环境变量与 Nacos。
- **万一误开**：下面这些会直接报 500，没有兜底（合表路径的「读失败按没有覆盖处理」不包括它）。
  - `GET /biz/spec-templates`（选了类目时）、`GET /biz/spec-props`、`GET /biz/store-spec-dims`、`POST /biz/spec-override/{categoryNo}`；
  - 商品保存、预览、发布、运营审核里的规格归一；
  - 运营端 `GET /ops/category-specs`。
- **建议**：删掉这个类、两处字段与分支、`SplitSpecTemplateReadsMysqlTest` 和它的建表稿，同时从名单里去掉那一行。旧候选库 `n_trade` 已删（正式数据库清单），留着只多一个误开就坏的开关。要用户点头，本次没有动。
