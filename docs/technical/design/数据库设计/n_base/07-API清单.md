# n_base API 清单 · 先做的四个域

状态：草稿（2026-12-02）。逐条明细：[`07-API清单.tsv`](07-API清单.tsv)（271 行：现有 215 + 新增 56）。按业务模块的契约见 [09 API 设计](09-API设计.md)，连锁路径已按 pocket 改为 `/biz/chains` + `/biz/chain/*`，**编号不进路径**（连锁取 `X-Chain-No` / 当前门店，对象编号走查询串或 body，09 §5.0）。
现有端点来自 [现状宽表](02-现状-端点宽表.tsv) 与 [需求矩阵](02-需求矩阵.tsv) 的现状映射；处置依据 [关系方案](05-集团主体连锁品牌门店关系方案.md)、[TDD-门店状态三维拆分](../../../TDD-门店状态三维拆分.md)、[TDD-B端角色授权单一真源](../../../TDD-B端角色授权单一真源.md)、[缺口清单](04-缺口清单.tsv)。

列：域、端、方法、路径、功能、**处置**（保留 / 改 / 新增 / 删除 / 待定 / 移出）、改什么、需求编号、写表、权限码、依据、**新路径**（路径不放编号，09 §0.6；100 个）。

旧列说明：域、端、方法、路径、功能、**处置**（保留 / 改 / 新增 / 删除 / 待定 / 移出）、改什么、需求编号、写表、权限码、依据。

## 总数

| 域 | 保留 | 改 | 新增 | 删除 | 待定 | 移出 |
|---|---:|---:|---:|---:|---:|---:|
| 1 商户组织 | 40 | 22 | 28 | 2 | 6 | 14 |
| 2 门店 | 53 | 8 | 18 | — | 1 | 16 |
| 5 B 端角色与授权 | 16 | 5 | 6 | — | — | — |
| 9 运营端账号与权限 | 30 | 1 | 4 | 1 | — | — |
| **合计** | **139** | **36** | **56** | **3** | **7** | **30** |

「移出」= 读写了四个域的表，但业务属入驻、套餐、进销存、评价、商品订单等其他域（如开店申请、库存对账、评价裁决）；保留原样，不在本清单展开。

## 改（36）

品牌接口 10 个去掉路径里的编号（`/biz/management/brands/{brandNo}/*` → `/biz/brands`、`/biz/brand/*`，`brandNo` 走查询串 / body），其中 7 个由「保留」转「改」；`…/{brandNo}/stores` 删除。

09 对齐 pocket 后另改 7 个：`/biz/entities`（GET、POST）、`identities/mine`、`role-perms`、`/biz/auth/session`、`/biz/stores/{storeNo}/context`、`store-creation-context`、`store-openings`（自「移出」转入）；`operating-context` 改为删除。下表为原 23 个。

| 主题 | 端点 | 改什么 |
|---|---|---|
| 连锁与品牌分开 | `/biz/management/brands/{brandNo}/stores` | 改为 `/biz/management/chains/{chainNo}/stores` |
| | `/biz/management/brands/{brandNo}/legal-entity*`（3 个） | 语义改为商标权利人；连锁主体移到结算指定 |
| | `/biz/stores/{storeNo}/brand-changes(/check)` | 改名 `chain-changes`，补审核工单 |
| | `/biz/stores/{storeNo}/operating-context` | 返回连锁、品牌、门店主体、连锁主体、直营 / 加盟、是否需清分 |
| | `/biz/management/spaces/{managementNo}/grant*`（4 个） | 授权资源增 `CHAIN`；`brand.manage` 拆出 `chain.manage` |
| | `/ops/customers/chains` | 改为 `/ops/chains` |
| 门店状态三维 | `POST /biz/store/{storeNo}/status` | `ACTIVE \| DISABLED` |
| | `POST /ops/stores/{storeNo}/restore` | 只清下线记录号 |
| | `POST /ops/merchants/{merchantNo}/violations`、`/status` | 下线写记录号；冻结主体级联停业 |
| | `GET /ops/stores`、`/ops/stores/{storeNo}`、`/biz/store`、`/biz/store/list`、`/biz/stores/mine` | 响应加营业状态、下线、能否接单；运营列表加筛选 |
| | `POST /ops/stores/nearpay-sync` | 按新映射同步 near-pay |
| 角色单一真源 | `POST /ops/staffs` | 不再写 `ops_staff.roles` |

## 新增（56）

另加加盟邀请 2 个：`POST /biz/chain/franchise-invitations`、`POST /biz/store/chain-invitations/decline`。

09 对齐 pocket 后另增 11 个：切店 `POST /biz/devices/current/store`、`DELETE /biz/devices/current`；连锁 `/biz/chain/overview`、`stores`、`stores/{storeNo}`、`stores/{storeNo}/stock`、`store-dispatches/{dispatchNo}`、`dispatches` 列表、`preview`、`nudge`、`hq-roles`。下表为原 43 个（下发、分组、加盟合约路径已改到 `/biz/chain/*`）。

| 主题 | 数 | 端点（前缀省略见 TSV） |
|---|---:|---|
| 连锁 | 12 | B 端 `chains` 增查改停、成员、主体候选、`chain-changes(/check)`；运营 `/ops/chains`、`/ops/chains/{chainNo}/stores`、`/ops/brands` |
| 结算指定 | 3 | 查版本、发起更换连锁主体、被指定主体确认（生效时写 `mch_chain.entity_no`） |
| 总部下发 | 5 | 建、撤回、各店结果、门店待套用、门店套用 |
| 加盟与分组（待定 05 §4.3–4.5） | 5 | 加盟合约查改、接受入连锁邀请、门店分组查改 |
| 门店状态 | 2 | 运营停业 / 恢复、关店 |
| 运营治理 | 7 | 主体划行业、主体 / 门店导出、门店标签、整改通知、清退、注销 |
| 授权协助 | 5 | 设默认主体、维护预置 B 端角色、移除离职员工、换负责人（发起 + 确认） |
| 运营账号 | 4 | 编辑资料；待定：管理员重置密码、按人强制下线、登录日志 |


## 删除与待定

- 删除：`POST /ops/staffs/{staffNo}/role`（旧单角色接口，无页面）；`GET /biz/stores/{storeNo}/operating-context`（并入 `context`）；`GET /biz/management/brands/{brandNo}/stores`（品牌不关联门店）。
- 待定：`PUT /ops/stores/{storeNo}/basics`（与「平台不代改门店资料」相反，删或改需求）；`/biz/app/operating-entities*` 与 `/biz/app/legal-subjects` 共 6 个（写过渡表，G41）。

## 权限码变化

| 新 / 改 | 码 | 挂在 |
|---|---|---|
| 新 | `chain.manage` | 连锁增查改停、成员、入退连锁 |
| 改义 | `brand.manage` | 只管品牌资料 |
| 已在设计、未登记 | `chain.goods.release`、`settlement.designate`、`settlement.accept` | 下发、结算指定（挂 `CHAIN` 资源） |
| 沿用 | `merchant:merchant:ban` | 运营停业、关店、清退、注销、整改（与解除下线同码） |
