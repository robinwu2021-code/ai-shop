# TDD · 餐饮关帐后补记：看得到清单，同意人从主管里选

> 状态：已实现（未部署） · 2026-12-25 · 主清单 2.27 的补记部分（X58）

档位：2（新增两个接口、改一个请求字段、加两个错误码；不动库表、权限、配置）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 已关帐页看得到这份日结补记过哪几笔 | §2.1 |
| AC2 | 同意人从主管里选，不手打姓名 | §2.2 |
| AC3 | 没有别人可选时说得出原因，不只给空名单 | §2.2 |
| AC4 | 补记时后端再核一次同意人：在职、在这家店能做日结、不是提出的人 | §2.3 |
| AC5 | 记录里写明同意人是提出者选的，不当成本人已确认 | §2.4 |
| AC6 | 补记仍只有财务权限能提；任何角色的权限都不改 | §2 |
| AC7 | 单号打错时说得出「那天没有这张单」 | §2.3 |

## §1 现状

- `POST /biz/x/food/business-day/close/adjust` 能补记，但没有查询。
- 同意人是请求里的 `approvalRef`，随便填什么都收，没有核对。
- 三端与 Pocket 都还没有调用这个接口，字段可以改。
- 画面照 Pocket 原型 `fdadj`、`fdadjs`、`fdadjd`（`d812e718`）。

## §2 方案

| 接口（一律 POST） | 谁能用 |
|---|---|
| `/biz/x/food/business-day/close-adjustment/list` | 看得到订单的人（`biz:order:view`），与看日结单一样 |
| `/biz/x/food/business-day/close-approver/list` | 财务（`biz:finance`），首店只有老板 |
| `/biz/x/food/business-day/close/adjust` | 财务（`biz:finance`），不变；网址是原来就有的，也不改名 |

门店都取自登录身份。

### 2.1 已补记的清单

请求体：`closeNo`（日结单号，各币种一份，要各查一次）。返回数组，先补的在前：

| 字段 | 说明 |
|---|---|
| `adjustmentNo` | 补记编号 |
| `closeNo` | 补的是哪份日结 |
| `dayNo` | 记在哪个营业日 |
| `coreReference` | 被补记的单号，照提出时填的 |
| `reason` | 原因 |
| `proposerNo`、`proposerName` | 谁提的；查不到姓名时没有 `proposerName`，显示编号 |
| `approverNo`、`approverName` | 选的同意人；查不到姓名时同上 |
| `approvalKind` | 固定是 `CHOSEN_BY_PROPOSER`：提出者选的，本人没有确认过 |
| `createdAt` | 补记的时刻，带 `Z` |

这次改动之前写的记录，`approvalRef` 原文放在 `approverNo`，没有 `approvalKind`。

### 2.2 可选的同意人

请求体传 `{}`。返回 `approvers[]`（`staffNo` 员工编号，`name` 姓名，没填时没有）与 `unavailableReason`。

名单是在职、在这家店有财务（`biz:finance`）或门店管理（`biz:store`）权限的人，去掉提出者自己。
这两个码就是日结签核认的两个码。首店里老板提出，可选的是店长。

没有人可选时 `approvers` 是空数组，`unavailableReason` 是 `NO_OTHER_APPROVER`；有人可选时没有这一项。

### 2.3 补记

请求头带 `Idempotency-Key`。请求体：

| 字段 | 说明 |
|---|---|
| `originalCloseNo` | 哪份已签的日结 |
| `currentDayNo` | 记在今天：先调 `business-day/open` 拿今天的 `dayNo`（已开过就回原来那个） |
| `coreReference` | 单号：零售订单号、付款单号或餐饮绑定编号，要是那个营业日的单 |
| `reason` | 原因，最多 255 字 |
| `approverNo` | 上面名单里的 `staffNo`；取代原来的 `approvalRef` |

提交时重新查一遍名单，不在里面就拒绝，不看页面当时显示了什么。

| 码 | 什么时候 |
|---|---|
| 80147 | 选的人现在不能当同意人（离职、没有权限、不是这家店的，或就是提出的人） |
| 80148 | 那个营业日没有这张单 |
| 10409 | 那份日结还没签、今天这个币种已经签了，或同一张单已经用别的内容补记过 |
| 70006 | 没有财务权限 |

同一份日结、同一张单只能补记一次；内容一样再送，回原来那一笔。

### 2.4 记录怎么写

`fnb_close_adjustment.approval_ref` 存 `CHOSEN_BY_PROPOSER:员工编号`，提出的人在 `created_by`。
只看库也分得出这不是本人确认。以后要做本人确认，另用一个前缀。

### 2.5 改哪些文件

| 文件 | 改什么 |
|---|---|
| `food-web` `BizCloseAdjustmentController`（新） | 三个接口与同意人核对；补记从 `BizBusinessCloseController` 搬过来，网址不变 |
| `food-api` `BusinessCloseContracts`、`BusinessCloseService`、`BusinessCloseInternalApi` | 请求字段、清单查询 |
| `food-core` `BusinessCloseServiceImpl` | 清单查询、记录写法、查不到单的原因 |
| `food-server` `InternalBusinessCloseController`、`food-web` `RemoteBusinessCloseService` | 独立部署时照通 |
| `ErrorCode` 与四份词条 | 80147、80148 |

## §3 不在本件

- 同意人本人确认（授权码或两步）：现在不做，被选的人也不会收到通知。
- 「留到今天」的提出与同意权限：由餐饮会话改。
- 只有老板、没有店长的店用不了补记。
- Pocket 原型示例里的「老闆 同意」要改成「陳店長」：老板是提出的人，不能选自己。

## §4 需求 → 测试

| AC | 测试 |
|---|---|
| AC1、AC5 | `BusinessCloseEvidenceTest#correctionIsRecordedOnTheCurrentDayOnly`、`CloseAdjustmentApiTest#listShowsWhoProposedAndWhoWasChosen` |
| AC2、AC3 | `CloseAdjustmentApiTest#approversAreTheOthersWhoCanCloseTheDay`、`#nobodyElseSaysWhy`；真库 `FoodOperationalCloseNativeHttpIT#lateEntryNeedsAnotherManagerChosenFromTheRealStaff` |
| AC4 | `CloseAdjustmentApiTest#theChosenApproverIsCheckedAgain` |
| AC6 | `FoodRolePermissionTest#manager`、`#closingTheDay` |
| AC7 | `BusinessCloseEvidenceTest#correctionNeedsAnOrderOfThatDay`；独立部署 `InternalCloseAdjustmentApiTest`、`BusinessCloseCarryTransportTest` |
