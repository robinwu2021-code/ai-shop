# TDD-店长门店可售量对齐

状态：已实现（读接口的权限待用户定，见 §3），未合并、未部署
关联：[TDD-商品纳入进销存开关](design/TDD-商品纳入进销存开关.md) §18.4；Pocket 仓库 `docs/NearShop-Pocket门店可售量与盘点后对齐-2026-12-23.md` 第五节（J15）
创建：2026-12-23 · 最后更新：2026-12-23

盘点过账后，要按库存把全店的线上可售量重算一遍。原来只有店主能做；用户 2026-12-23 定：店长也可以。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 店长在有授权的门店，可以预览差异、确认对齐 | 新码 `biz:stock:align`；`BizStockSyncController` 三个写接口 |
| AC2 | 理货员、店员调这三个接口回 `70006` | 同上；理货员的 `biz:stock` 不够 |
| AC3 | 店长对没有授权的门店操作，回 `10403` | 原有的 `BizContext.requireStoreAccess`，没改 |
| AC4 | 店主照旧 | 店主走通配 |
| AC5 | 同步开关、可售规则、单品对账仍只有店主能改 | 仍是 `biz:store:admin`，没改 |

**孤立项**：店长看对齐清单、总览、批次结果还没有权限，见 §3。

## §1 现状与影响面

- 三个写接口原来要 `biz:store:admin`。这个码不能分派，只有店主有。
- 不用 `biz:stock`：理货员也有它，会变成理货员能一次改掉全店的线上可售量。
- 店长预置原来只有 `biz:order:view`、`pos:shift:others`。
- 「以商城为准」（`MALL`）要改库存服务的实存，服务还没有这个口，谁调都回 403。将来开放前，要重新决定店长能不能用。

## §2 方案

权限码 `biz:stock:align`，名称「盘点后对齐全店可售量」。店长预置带有，店主可以在自定义角色里勾。

| 接口（写法相同的不带编号路径一并生效） | 权限 |
|---|---|
| `POST /biz/store/{storeNo}/stock-alignment/preview` | `biz:stock:align` |
| `POST /biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm` | `biz:stock:align` |
| `POST /biz/store/{storeNo}/stock-alignment/confirm`（旧的一步确认） | `biz:stock:align` |
| `GET /biz/store/{storeNo}/stock-alignment`、`GET …/stock-alignment/batch/{batchNo}` | `biz:stock`，没改 |
| `GET /biz/store/{storeNo}/stock-sync` | `biz:stock`，没改 |
| `GET /biz/store/{storeNo}/stock-overview`、`POST …/stock-overview/batch` | `biz:stock`，没改 |

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `BizPerms`、`BizStockSyncController` | 新码、店长预置、三个写接口 |
| 新增 | `db/migration/V787__stock_align_perm.sql` | 登记功能点，不建表 |
| 新增 | `deploy/ume/n-base-four-domains/28-stock-align-perm.sql` | 共享预置店长（`entity_no='*'`）补码 |
| 新增 | `db/n_base/V10__manager_stock_align.sql` | 店长模板另发一版，由触发器投影到 `@SYSTEM` 店长 |
| 修改 | `18-role-p0.sql`、`scripts/check-biz-p0.py` | 岗位基线多一项；不改的话，重跑 18 号会把新码删掉 |
| 修改 | b-app 三份语言包、`stock-align` 页 | 权限说明；确认按钮改看新码 |

### 上线顺序

V784–V786 和 n_base V9 已被其他分支占用，所以这里用 V787 和 V10。三份脚本都没有在任何环境执行，须用户批准。

1. 部署认识新码的包。
2. 执行 V787（或由 28 号补登功能点）。
3. 执行 28 号。
4. 确认 `25-shared-roles.sql` 已装，再执行 V10。

V10 不能早于新包：角色分配会核对模板里的码是否都可用，旧包不认识新码，店长会从可分配的角色里消失。

商家自己改过的店长副本不会自动得到新码，由店主在角色页勾上，或接受模板更新。

## §3 待用户定 · 店长怎么看对齐清单

现在店长只有 `biz:stock:align`，能预览和确认，但打不开对齐清单、同步状态、总览和批次结果。

| 做法 | 改动 | 影响 |
|---|---|---|
| 甲（建议） | 对齐页要用的四个读接口同时接受 `biz:stock` 和 `biz:stock:align` | 店长只多看到这一页的数据。预览的返回里本来就有这些差异 |
| 乙 | 给店长预置加 `biz:stock` | 店长还能改库存、改可售量、开进出库和盘点单、看全部商品 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 |
|---|---|
| AC1、AC4 | `BizStockAlignPermTest#managerAndOwnerCanAlign` |
| AC2 | `BizStockAlignPermTest#pickerAndClerkCannotAlign` |
| AC3 | `BizStockAlignPermTest#managerCannotAlignAnotherStore` |
| AC5 | `BizStockAlignPermTest#managerCannotTouchOwnerOnlySettings` |
| 角色基线与脚本一致 | `BizRoleSeedTest`、`packages/shared/tests/biz-role-seed.test.ts` |
| 28 号与 V10 可重跑、不动商家副本 | `scripts/test-role-catalog.sh`（MySQL 9） |

2026-12-23 已跑并通过：上表各测试类，加 `BizPermsTest`、`BizEndpointPermTest`、`MerchantRoleFlowTest`（共 48 条）；`test-role-catalog.sh`（临时 MySQL 9）。
没跑：后端全量、`ArchitectureTest`、`SchemaDriftTest`、推送前的闸门、真实部署上的接口。
