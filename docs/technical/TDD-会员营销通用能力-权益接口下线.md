# TDD-会员营销通用能力（权益接口下线）

状态：已实现（未上线，测试待统一跑）· 2026-12-22
关联任务：接口-08、库-06（前一半）、代码-10、库-04；对齐文档 Q19、Q22、Q24、M01
依据：用户 12-22「先通用能力，后业务调用，测试最后统一跑」；次卡以后按卡券对象重做，旧接口可以下线
档位：1（删 39 个接口；`/biz/marketing-summary` 返回的指标变少；不加端点、不建表、不删表）

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 没有调用方的权益接口全部删除，连同只服务于它们的代码与登记 | §2「删除的接口」 |
| AC2 | 仍有调用方、或代码里看不出外部是否在用的接口一个不动 | §2「保留的接口」 |
| AC3 | 活动领取权益的意图链（`pmt_benefit_intent`）随领取接口删除；储值、充值赠送、发券、退款不变 | `paybridge`、`promotion` |
| AC4 | 会员营销在桥接基线里的 5 行清零 | `RechargeIntentService#pendingAfter`、`StoredValueMemberSelectionService` |
| AC5 | 会员营销的两份防重合成一份，走平台统一的防重能力：同键同内容回放同一结果，同键不同内容报冲突，失败可用原键重试 | `ActivityCommandDeduplicator` → `RequestIdempotencyPort` |
| AC6 | 单个活动的实时效果只从使用记录 `ent_usage` 算，不再读写 `pmt_effect_projection`；使用记录算不出来的不返回 | `ActivityMarketingSummaryServiceImpl`、`EntUsageMapper#activityCoupons` |

**孤立项**：没有。**不做**：按日趋势（以后放报表库）；删表（由旧表退役脚本处理，见 §2「可退役的表」）；零售侧的防重与桥接收敛（零售 T8.8）；重出全局生成文档（合并后由主会话统一重出）。

## §1 现状与影响面

- 查调用方的范围：Pocket、H5（`checkout-h5`）、`ops-web`、`c-app`、`b-app`、Flutter 商户端、`backend-plugins`、`inventory`、near-pay（本地 `v2` 与各远程分支）、`docs/api`。
- 生成文件与导出的接口文档（`packages/shared/src/generated/entitlement-backend.ts`、`docs/api/*`）是从后端导出的，不算调用方。
- 品牌券仍用支付侧的模板管理与批次发放（`EntitlementManagementAppService`、`EntitlementBatchAppService`），两者保留，只删商家端入口。
- `pmt_benefit_intent` 的写入口只有领取接口。发券、充值赠送、退款各走自己的表，不经过它。

## §2 方案

### 删除的接口（39 个）

全部查无调用方。

| 控制器 | 接口 |
|---|---|
| `BizEntitlementTemplateController`（6） | `GET`、`POST /biz/entitlement-templates`；`PUT /biz/entitlement-templates/{templateNo}/draft`、`/issue-policy`、`/status`；`POST …/{templateNo}/publish` |
| `BizEntitlementIssueController`（2） | `POST /biz/entitlement-issue-batches`；`GET …/{batchNo}` |
| `BizEntitlementQueryController`（2） | `GET /biz/entitlement-usage`；`GET /biz/entitlements/{instanceNo}` |
| `BizEntitlementUseController`（4） | `POST /biz/entitlement-uses/preview`；`POST /biz/entitlement-uses`；`GET …/{operationNo}`；`POST …/{operationNo}/cancel` |
| `MpEntitlementController`（10） | `POST /mp/entitlement-claims`；`GET …/{intentNo}`；`GET /mp/entitlements`、`…/{instanceNo}`、`…/{instanceNo}/usage`、`…/{instanceNo}/allowances`；`POST …/{instanceNo}/activation-quotes`、`…/{instanceNo}/redeem-codes`；`GET /mp/entitlement-usage`、`…/{usageNo}` |
| `OpsEntitlementController`（7） | `/ops/pay/entitlement-exceptions` 的列表、详情、处置、查来源、重试事件、重试发放；`GET /ops/pay/entitlement-dead-letters` |
| `OpsEntitlementReconciliationController`（4） | `GET`、`POST /ops/pay/entitlement-reconciliations`；`GET …/{reconNo}`、`…/{reconNo}/differences` |
| `OpsEntitlementLifecycleController`（2） | `POST /ops/pay/entitlements/{instanceNo}/freeze`；`GET …/lifecycle` |
| `MpEntitlementQuoteController`（1） | `POST /mp/entitlement-quotes` |
| `BizCardProductBindingController`（1） | `POST /biz/card-product-bindings`（清单漏记的那个） |

### 保留的接口（11 个）

| 接口 | 依据 |
|---|---|
| `GET /mp/entitlement-service-orders`、`GET /mp/entitlement-service-orders/{serviceOrderNo}`、`POST /mp/orders/{orderNo}/entitlement-authorizations` | `c-app/src/api/endpoints.ts` 登记了这三个（储值服务单的顾客确认） |
| `/internal/core/entitlement/` 下的 `audience/resolve`、`authorization/query`、`events/receive`、`source/grant`、`source/grant-decision`、`source/query`、`source/use`、`source/sale` | 给支付服务调。near-pay 的 `v2` 分支 12-04 已删掉调用代码，但若干已发布分支（如 `release/166-live-20261117`）里还有。线上跑的是哪一版，从代码看不出 |

### 契约变更

- **端点**：上面 39 个删除，不留跳转。
- **库表**：不建、不改、不删。
- **权限码**：不删权限码本身，角色授权数据里还引用着；只去掉删除接口的登记。
- **消息**：`ACTIVITY_BENEFIT_DECIDED` 不再产生，从默认投递名单里去掉。
  `ENTITLEMENT_USE_REVERSED` 没有消费者了，也从名单里去掉；事件本身保留，支付侧还会发。
- **活动效果** `GET /biz/marketing-summary`：路径、参数、返回结构不变，`metrics[].effectKind` 的取值变了。

  | 取值 | 现在怎么算 |
  |---|---|
  | `ORDER_DISCOUNT` | 不变：活动在订单上减的钱 |
  | `COUPON_DISCOUNT` | 活动送出的券抵扣的钱，按币种分开 |
  | `RIGHTS_USED` | 活动送出的券用了几次；没有金额 |
  | `COUPON_RESTORED` | 不再返回：退回的使用记录直接不计入上面两项 |
  | `RECHARGE`、`CREDITED`、`CONSUMED` | 不再返回：储值的充值、入账、消费不在使用记录里 |

  券归哪个活动看发放来源（`ent_grant.source_type=ACTIVITY`，`source_no` 就是活动号）。顾客自己领的、商家直接发的券不算任何活动的效果。
  下单抵扣的使用记录没有门店号，按门店查时 `COUPON_DISCOUNT` 为空，`RIGHTS_USED` 只含到店核销。
- **支付内部接口**：商城不再调 `POST /internal/pay/entitlement/marketing/usage-effects`。
- **防重行为**（活动保存、发布、上下线、停用，品牌分摊）：
  - 记录改存平台的 `sys_idempotent`，唯一键是「请求键 + 操作」。同键同内容回放首次结果；同键但内容或主体变了，报 `CONFLICT`；同键换了操作人，报 `NOT_FOUND`（原来是 `CONFLICT`）。
  - 同键并发时，后来者等首次提交后拿到同一份结果，与原来一样；读到未完成的记录时报 `REQUEST_IN_PROGRESS`。
  - `pmt_command_dedup` 里的旧记录不搬。上线之前用过的键，之后重发会当成新请求，由版本号与状态校验挡住；新建活动草稿没有版本可校验，跨上线那一刻重发可能多出一份草稿。
  - 防重记录在主库，活动数据在会员营销库，两边不是一个事务。活动已提交而主库还没提交时进程退出，记录会随主库回滚，同键重发会再执行一次，同样由版本号与状态校验挡住。

### 模块设计

- **防重**：只留 `ActivityCommandDeduplicator`，调 `RequestIdempotencyPort`，在主库事务里执行。会员营销库的事务开在动作**里面**：业务失败时主库事务带着占位一起回滚，原键可以重试。`saveDraft`、`publish`、`changeStatus`、运营停用都按这个顺序。
- **草稿直接上线**：`changeStatus` 里的发布挪进同一个会员营销库事务，发布与状态变更一起成功或一起回滚。
- **扫描待处理的充值意图**：由 `RechargeIntentService#pendingAfter` 提供，桥接层不再碰它的表。
- **储值按手机号找会员**：改用会员服务现有的列表查询，再核对人员号，不改 `member` 包。

### 没有调用方但留下的代码

- 支付客户端契约里 `EntitlementUsePort` 的 `quote`、`preview`，`EntitlementManagementAppService` 的 `list`、`get`、`draft`：所在接口的其他方法还在用。
- 商品规格上的卡绑定列 `prd_sku.entitlement_*`：写入口（卡商品绑定）已删，读的一方（售卡发放）还在，存量绑定照常生效，新绑定要等次卡按卡券对象重做。

### 可退役的表

| 表 | 库 | 说明 |
|---|---|---|
| `pmt_benefit_intent` | 主库 | 代码里已没有读写 |
| `pmt_command_dedup` | 主库、会员营销库各一份 | 同上。会员营销库那份的退役脚本是 `backend/scripts/retire-member-command-dedup.sql`（2026-12-24 写，没执行）；主库那份在旧正式主库，只当只读来源，不删 |
| `pmt_effect_projection` | 主库 | 同上 |

## §5 对账三 · 实现 → 需求（测试，均未运行）

| AC | 测试 | 状态 |
|---|---|---|
| AC1、AC2 | `EntitlementApiContractCoverageTest`（文档与在线接口互相对得上）、`BizEndpointPermTest`、`MpEndpointAuthTest`、`ops-perm-matrix.test.ts` | 已改，未跑 |
| AC3 | `EntitlementDomainBrokerTest`、`OutboxUnifiedFlowTest`、`PayBridgeOutboxBoundaryTest` | 已改，未跑 |
| AC4 | `ArchitectureTest#bridgesMustNotReachIntoDomainPersistence`、`StoredValueMemberSelectionTest`、`RechargeIntentPendingScanTest`（新） | 未跑 |
| AC5 | `ActivityCommandDeduplicatorTest`（新）、`ActivityCommandDedupSeparateDatabaseTest`（由 `MemberCommandDedupSeparateDatabaseTest` 改写）、`ActivityVersionManagementTest`、`BrandPromotionCostNativeMysqlTest` | 未跑 |
| AC6 | `ActivityMarketingSummaryServiceTest`、`UnifiedOrderActivityTransactionTest#couponsGivenByTheActivityAreCountedFromUsageAndRevertedOnesAreNot`（新） | 未跑 |

只做过编译（主代码与测试代码）和静态清单检查。
