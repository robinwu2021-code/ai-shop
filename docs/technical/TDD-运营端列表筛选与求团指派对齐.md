# TDD-运营端列表筛选与求团指派对齐

状态：已实现
关联需求：docs/technical/运营端-任务清单.md §2.2（B1、B2、B4）
创建：2026-12-24 · 最后更新：2026-12-24

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 求团需求页在真后端下显示正确，征集中 / 已有报价的能指派，有效期由运营填天数，商家必须自己选 | `ops-web/lib/api/https/group.ts` 字段换名；`app/groups/demands-tab.tsx` |
| AC2 | 需求、报价两页的搜索框真的筛数据 | `GET /ops/demands`、`GET /ops/quotes` 加 `keyword` |
| AC3 | 记毁约要写事实（后端本来就必填，页面没送） | `app/groups/quotes-tab.tsx` 确认框收说明 |
| AC4 | 已通过的评价可以下架，已下架的可以恢复 | `app/reviews/review-tab.tsx`；后端不改 |
| AC5 | 违规处置能翻页，类型与搜索对全部记录生效 | `GET /ops/merchants/violations` 加 `type`、`keyword`；`app/merchants/ban-tab.tsx` |

**孤立项**：
- 评价审核的「只看有风险」筛选**撤下**：后端没有任何地方写 `riskFlags`，加了参数也永远筛出空，会被读成「没有风险」。等敏感词 / 刷评识别落地再加回。

## §1 现状与影响面

- 会被改到的：运营端求团撮合、评价审核、违规处置三页；信用档案抽屉也用违规列表（只传 `merchantNo`，行为不变）。
- 明确不受影响的：C 端与商家端的求团、报价、评价接口；库表。

## §2 方案

### 契约变更
- 端点（全部是可选查询参数，不传时行为与原来一致）：
  - `GET /ops/demands`：`keyword`（需求单号 / 标题 / 发起人昵称）
  - `GET /ops/quotes`：`keyword`（报价单号 / 需求标题 / 商家名）
  - `GET /ops/merchants/violations`：`type`、`keyword`（违规单号 / 商家编号 / 商家名 / 事实说明）
- i18n 词条：`demandStatus.*` 改成后端的状态值 `COLLECTING / QUOTED / LOCKED / CONFIRMED / CLOSED`
- 库表 / 权限码 / 配置项：无

### 模块设计
| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base` `common/Keywords.java` | 拼成 VO 之后的关键字匹配；商家名、昵称不在主表上，且这三个列表本来就是全取后切页 |
| 修改 | `OpsQuoteController`、`GroupRequestService(Impl)` | 透传 `keyword` |
| 修改 | `OpsMerchantAuthController`、`MerchantGovernService(Impl)` | 透传 `type`、`keyword` |
| 修改 | `ops-web` 对应页面、契约、mock | 见 §0 |

前端先于后端上线时，多送的参数会被忽略（等于没筛），不会报错。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC3 | `ops-web/lib/ops-b-fixes-ui.test.ts`、`lib/mock/db/group.test.ts`、`lib/marketing-service-actions-ui.test.ts` |
| AC2 | `M6cGroupFlowTest#opsListsFilterByKeyword` |
| AC4 | `ops-web/lib/ops-b-fixes-ui.test.ts`、`lib/mock/db/review.test.ts` |
| AC5 | `OpsStoreGovernFlowTest`（门店级处置用例里的检索断言）、`ops-web/lib/ops-b-fixes-ui.test.ts` |
