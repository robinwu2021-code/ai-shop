# TDD-零售验证缺陷五-后端

状态：已实现（未部署）
关联需求：[零售-核心链路验证-2026-12-23](零售-核心链路验证-2026-12-23.md) §13.9 的 D58、D59、D62、D63；排法见 [零售-任务清单](零售-任务清单.md) §108
创建：2026-12-26 · 最后更新：2026-12-26

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1（D58） | 线上单操作纪录里，店里的人做的一律记员工号，`operatorName` 给得出姓名 | `StatusLogStore#row` → `StatusLogOperators` |
| AC2（D59） | 同一秒内建单又收款，先「建立訂單」后「收款成功」 | `StoreSaleDetail#operations` |
| AC3（D62） | 70006 里的权限名跟随请求语言 | `BizPerms#labelOf` + 词条 `perm.*` |
| AC4（D62） | 权限名不会是空的 | `PermChecker#canAnyBiz` |
| AC5（D63） | 内建岗位 `PICKER` 按语言显示 | `PlatformRoleNames` |

**孤立项**：D64（退现金的原因没有存下来）只查清，没有做，见 §2 末。

## §1 现状与影响面

- **D58**：确认收款、备货、送达、售后同意 / 驳回 / 确认退货 / 确认退款，入口只把商家号带给服务层；发货、取消、核销、改履约带的是登录号，店员的登录号就是员工号，店主的不是。所有写入点最后都经 `StatusLogStore#row` 造行（`StatusLogStoreTest` 守着）。
- **D59**：柜台单详情的动态按时刻排。建单存到毫秒，收款只到秒，所以同一秒内收款的时刻看着更早。
- **D62**：
  - 权限名为空的不是交班，是 `POST /biz/store/end-sessions`（签发业务端凭证）。App 请求没登记准入权限的端（如 `END_MARKETING`）时，可放行的权限是空清单，提示就带了一个空名字。
  - 权限名只有 `BizPerms.LABELS` 里的简体。
- **D63**：现场脚本 `18-role-p0.sql` 把共享岗位 `PICKER` 的名称写成「仓管」，模块迁移和词条里都是「理货员」。名称与词条对不上，就被当成运营改过的名原样给出。
- 不受影响：柜台单动态的操作人、收款记录、班次归集，本来就是员工号。

## §2 方案

### 契约变更

- 端点：不新增。变化三处：
  - `GET /biz/order/full` 的 `operations[].operatorNo`：线上单由店里的人做的，新写的行都是员工号。
  - `POST /biz/store/end-sessions`、端准入查询：请求的端没有登记准入权限时，由 `70006` 改回通用的「没有操作权限」`10403`。没有哪个权限能放行，让他找店主加角色也没用。
  - `GET /biz/roles` 的 `name`、`/biz/context` 的 `staffRoleNames`：`PICKER` 由「仓管」改为按语言给「理货员 / 理貨員 / Stock clerk / موظف المخزون」。
- 库表、迁移：无。
- 权限码：无。
- i18n 词条：新增 `perm.*` 86 条，简、繁、英、阿四份都有。键由权限码把冒号换成点拼出，简体与 `BizPerms.LABELS` 一字不差（测试守着）。
- 配置项：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-core/…/order/transition/impl/StatusLogOperators` | 操作人是商家号或当前登录号时，换成当前这个人的员工号；明写了别人的号、没有登录的人、不是店里做的，原样 |
| 修改 | `StatusLogStore#row` | 唯一造行处调上面这个，各入口不改 |
| 修改 | `StoreSaleDetail#operations` | 按秒比较，同一秒保持放入次序：建单、按流水号的收退款、异常收款。`at` 的值不变 |
| 修改 | `BizPerms#labelOf` | 先取词条，没有再退回 `LABELS` |
| 修改 | `PermChecker#canAnyBiz` | 空清单返回 `false` |
| 修改 | `PlatformRoleNames` | 平台脚本起过的旧名也按词条翻译 |

### 口径

- **历史行不回填**：改之前写的行仍是商家号，姓名仍为空。商家号本身分不出当时是谁做的，回填不了。
- 没有员工帐号的人（如总部登录）沿用柜台单的做法，见 `CounterOperator`。
- 离线补传的单，收款时间可能比建单早几分钟，仍按时间排，不在 D59 之内。
- 库里的「仓管」不改；运营或商家自己取的名仍原样显示。
- **Pocket 认岗位用角色码 `PICKER` / `SYS_PICKER`**，对应它自己的 `role_picker`，不要按中文名比对。

### D64 查清的结论（没有做）

店员填的原因到了 `StoreOrderRefundServiceImpl`，只进了请求指纹 `input_hash`。刷卡退款（`ord_terminal_refund.reason`）与线上原路退会把原因存下来；**现金、外接收款、储值这三支没有往下传**，`ord_refund_obligation` 也没有放原因的列，运营端查那张表时给的是 `NULL`。要存就得加列、加迁移，等用户定。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | `StatusLogOperatorsTest`（3 条） | ✅ |
| AC2 | `StoreSalePaymentsTest#thingsInTheSameSecondStayInTheOrderTheyHappened` | ✅ |
| AC3 | `PermLabelTest`、`BackendI18nParityTest#everyMessageBelongsToAnErrorCode` | ✅ |
| AC4 | `PermLabelTest#whenNoPermissionCouldHelpItIsAPlainRefusal` | ✅ |
| AC5 | `PlatformRoleNamesTest`（2 条） | ✅ |

没有跑：全量、场景大套件、真 MySQL；没有在运行中的服务上验证。

## §6 对账二 · 设计 → 实现

与 §2 一致。另外改了 `AfterSaleServiceImpl` 的一行注释（原注释写「时间线上商家的操作人记商家号」，已不成立）。
