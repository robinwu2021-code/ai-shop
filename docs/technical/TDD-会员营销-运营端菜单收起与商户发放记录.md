# TDD-会员营销：运营端菜单收起与商户发放记录

状态：已实现（未部署）
关联需求：[会员营销任务清单](会员营销-任务清单.md) 功能-23；需求 L03
创建：2026-12-23 · 最后更新：2026-12-23
档位：1（改了 i18n 词条和运营端调用的接口；后端、库表、权限数据都不动）

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 没有后端的菜单不再显示；有后端的一个不收 | `ops-web/lib/backend-pending.ts` → `visibleLeaves`（菜单、完整功能目录、⌘K 搜索、页签共用） |
| AC2 | 能一处恢复 | 删掉 `backend-pending.ts` 里对应的一行 |
| AC3 | 直接输网址不出现报错页 | `PhaseGuard` 显示「功能尚未开放」，页面本身不挂载 |
| AC4 | 后端补上以后有人提醒恢复 | `backend-pending.test.ts` 与 `known-mock-endpoints.txt` 对账 |
| AC5 | 运营能看到商户批量发放的记录 | 「发放记录」改读 `GET /ops/promotion/coupon-issue/list` |

**孤立项**：没有。**不做**：平台补贴明细页（`GET /ops/promotion/platform-subsidy/list`、`POST /ops/promotion/platform-subsidy/reconcile` 有后端没页面），平台侧新功能目前暂停。

## §1 核实：哪些菜单没有后端

核实日期 2026-12-23，代码基线 `7db27c1bf0`。做法：`nav.ts` 的菜单 → 页面及其引入的组件调用的 `api.*` → `lib/api/https` 里的地址 → `backend/` 全部 Controller（比对用 `scripts/check-ops-contract.mjs`，含固定地址与旧地址的对照）。查的是「会员营销」分区的全部菜单。

| 菜单 | 地址 | 有后端 | 没有后端 | 处理 |
|---|---|---|---|---|
| 会员权益 | `/marketing?tab=member` | 0（选券用的 `GET /ops/coupons` 不算） | 5：`/ops/marketing/member-cards` 的列表、保存、改状态、归档、恢复 | 收起 |
| 积分设置 | `/points/types` | 0 | 4：积分类型的列表、新建、改状态、改名 | 收起 |
| 赠送规则 | `/points/earning-rules` | 0 | 5：上下文、规则查询与修改、历史、试算 | 收起 |
| 平台预算 | `/points/budget` | 0 | 14：总览、申请与复核、账单、应收、退款修订、资金 | 收起 |
| 积分账户 | `/points/accounts` | 0 | 6：类型、账户、分录、调账与复核 | 收起 |
| 发放核销 | `/points/transactions` | 3：`/ops/points/order-integration/refunds/manual`、`/refund/close`、`/refund/retry` | 7：类型、流水列表与详情、统计、发放事件与重试、订单赠送明细 | **菜单保留**，只收流水半页 |
| 券模板、发放记录、券敞口 | `/marketing`、`?tab=issues`、`?tab=promoCoupons` | 全部 | 0 | 不动 |
| 活动、活动敞口、平台活动、报名审核、首页推荐 | `/marketing?tab=…` | 全部 | 0 | 不动 |
| 营销广播 | `/messages?tab=broadcast` | 全部 | 0 | 不动 |
| 商家团、需求指派、改价记录 | `/groups…` | 全部 | 0 | 不动 |
| 归因规则、归因审计、邀请有礼 | `/growth…` | 全部 | 0 | 不动 |
| 会员名单、人档、触达概览 | `/members…` | 全部 | 0 | 不动 |

- 「发放核销」与任务清单的说法不同：清单说积分除「订单积分接入」外没有后端，而「退款人工处理」用的正是订单积分接入的接口，并且这一页是它唯一的入口，所以不收菜单。
- 订单积分接入另有 4 个接口（策略查询与修改、门店待结清、单笔检查）有后端，界面上没有任何地方调用。
- 财务只持有 `finance:settle:read` 时，「会员营销」分区里现在只剩「发放核销」。

## §2 方案

### 契约变更

- **端点**：后端不动。运营端「发放记录」从 `GET /ops/coupon-issues` 换成 `GET /ops/promotion/coupon-issue/list`。旧接口只有平台发给个人的那部分，新接口两种都有。旧接口从此没有页面调用，记在 `ops-web/known-orphan-endpoints.txt`，可以由后端删除。
- **权限码**：不动。新接口与原菜单都是 `marketing:coupon:read`。
- **i18n**：`phase.pendingDesc`（简、繁、英）；营销页文案（简、英，繁体由转换得到）；积分页一条说明。
- **库表、配置**：不动。权限种子与角色授权不变，菜单叶子仍在 `nav.ts`。

### 收起的规则

- `backend-pending.ts` 一行对应一个菜单，值是缺的接口。`路径#ledger` 这种写法表示页面里的一块。
- 与 `soon` 的区别：`soon` 是灰显加「待建」，这里是不出现。
- 后端补上接口时，契约检查会提示从 `known-mock-endpoints.txt` 删行；删了之后测试变红，提示删 `backend-pending.ts` 的那一行。
- 收起后没有可用菜单的分区一起不出现。

### 发放记录

- 筛选：商家编号、券编号，都是完整编号精确匹配（接口只支持这两项）。原来的关键词搜索框去掉：后端从来没有这个参数，只在演示数据里有效。
- 列：发放单号、券、商家、发放方式、发放对象、已发 / 计划、跳过（带原因）、最多优惠、操作人、时间。
- 接口的数据域在后端：只负责某些商家的运营，只看得到那几家。
- 标签、人群只显示编号，接口不返回名字。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1、AC2 | `lib/backend-pending.test.ts`「菜单」两条；`lib/nav.test.ts` 的角色可见性基线 |
| AC3 | `lib/backend-pending.test.ts`「直接输网址看到说明」「发放核销只留退款人工处理」 |
| AC4 | `lib/backend-pending.test.ts`「清单」 |
| AC5 | `lib/coupon-issues-tab.test.ts` |

原型：`prototypes/ops-coupon-issues.html`（3 屏）。没有接真后端走过界面，留给第五批统一测试。
