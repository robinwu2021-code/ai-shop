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
