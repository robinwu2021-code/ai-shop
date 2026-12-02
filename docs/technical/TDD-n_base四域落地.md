# TDD-n_base 四域落地（连锁拆分 · 门店状态 · 角色单一真源 · 对齐 pocket）

状态：草稿（实施中）
关联需求：[商户主数据与门店-需求](../requirements/商户主数据与门店-需求.md) · [运营端-账户商户门店渠道-功能矩阵](../requirements/运营端-账户商户门店渠道-功能矩阵.md) · [B端品牌与跨店储值-功能矩阵与原型](../requirements/B端品牌与跨店储值-功能矩阵与原型.md) · 需求矩阵 [02](design/数据库设计/n_base/02-需求矩阵-B端与运营端.md)
设计：[05 关系方案（§4 已定）](design/数据库设计/n_base/05-集团主体连锁品牌门店关系方案.md) · [08 数据库设计](design/数据库设计/n_base/08-数据库设计.md) · [09 API 设计](design/数据库设计/n_base/09-API设计.md) · 子 TDD：[门店状态三维拆分](TDD-门店状态三维拆分.md)、[B端角色授权单一真源](TDD-B端角色授权单一真源.md)
创建：2026-12-02 · 档位 2

用户 2026-12-02 定：数据来源 = `n_platform`（随合库 RENAME 进 `n_base`，不另写同步）；**先代码后库、同窗发布**（.61 合库 + 四域迁移与 166 新版本同一窗口）；05 §4 五项按草案一起做。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 连锁与品牌是两个实体；连锁用一个品牌，品牌可被多个连锁用 | 表 `mch_chain`；`/biz/management/chains*` |
| AC2 | 连锁挂经营主体收款结算，更换只经结算指定并由被指定主体确认 | `mch_chain.entity_no`、`mch_settlement_designation(CHAIN)`；`settlement-designations*`、`/accept` |
| AC3 | 门店入、退、换连锁有检查、有时效，一店同时只属一个连锁 | `mch_chain_store`；`/biz/stores/{s}/chain-changes(/check)` |
| AC4 | 直营 / 加盟按集团判，是否清分按主体判，读侧统一给出 | `StoreChainPort.Chain#ownership/clearingRequired`；`context.chain` |
| AC5 | 存量品牌全部成为连锁，储值 / 会员 / 营销引用不断 | 迁移：每个品牌生成 `chain_no = brand_no` 的连锁 |
| AC6 | 门店状态分生命周期、营业、下线三维，能否接单只读一处 | `mch_store` 新列 + 生成列 `accepting_orders`；见子 TDD |
| AC7 | 运营可停业 / 恢复、关店、解除下线；冻结主体级联停业 | `/ops/stores/{s}/business-state`、`/close`、`/restore`；`/ops/merchants/{m}/status` |
| AC8 | B 端角色只有一个来源 | `mch_role` / `mch_role_point` / `mch_grant`；删 `BizPerms.ROLE_PERMS` 兜底；见子 TDD |
| AC9 | 加盟店有合约（费用、出账日、权限开关），跨集团加盟主同意后同单入连锁 | `mch_chain_franchise`；`/biz/chain/franchises/{s}`；`chain-invitations/{no}/accept` |
| AC10 | 连锁内门店分组，用于下发范围与区域角色 | `mch_store_group(+_member)`；`/biz/chain/store-groups`；授权资源 `STORE_GROUP` |
| AC11 | 开通连锁版自动建默认品牌 + 连锁；不在连锁的门店没有品牌 | 套餐开通钩子 → `ChainService#ensureDefault` |
| AC12 | 总部下发与门店套用（pocket Z08/Z09、门店侧 updates） | `mch_hq_release(chain_no)`；`/biz/chain/dispatches*`、`/biz/chain/store-dispatches*` |
| AC13 | pocket 能切店、给已有主体加店、读建店上下文 | `POST /biz/devices/current/store`；`store-openings` 的 `sourceStoreNo` 可选；`store-creation-context` 字段别名 |
| AC14 | 运营端看连锁、品牌列表与成员 | `GET /ops/chains`、`/ops/chain?chainNo=`、`/ops/chain/stores?chainNo=`、`/ops/brands`；`/ops/stores` 加 `chainNo` 筛与 `chain` 块 |
| AC15 | 数据库在 .61 一次切到目标结构，迁移前后每店能否接单一致 | 发布包 `deploy/ume/n-base-four-domains/` |
| AC16 | 四域端点路径不带编号（09 §0.6）；外部客户端（pocket、ai-shop-bapp、near-pay）在用的旧路径留别名到切换 | `/biz` 37 条、`/ops` 46 条改路径；15 条 `@Deprecated` 别名；07 / 10 表「落地」列 |

**孤立项**：07 中运营治理 7 个（清退、注销、整改、导出、标签、划行业）与运营账号 4 个属需求矩阵 P1/P2，本 TDD 只做 P0 的停业 / 关店 / 解除下线，其余随 WP7 另评；`brand-members*` 属会员域，不做。

## §1 现状与影响面

- 连锁现由 `mch_brand` 兼任，`mch_brand_store_binding` 记成员；约 19 个类直查（`shop-merchant/brand/**`、`port/StoreChainPortImpl`、`OpsCustomerDirectoryPortImpl`、`merchantbridge/*`、储值 / 会员 / 营销的 scope 端口）。
- 门店状态：7 个写入点、约 9 个原生 SQL 读 `s.status='ACTIVE'`（子 TDD §1）。
- 角色：运行时只读 `mch_role*` + `mch_grant`，`BizContext` 留有 `BizPerms.ROLE_PERMS` 静态兜底。
- 库：生产 `n_platform` 无 Flyway，结构变更走 `deploy/ume/*` 发布包；测试库四份：`schema-platform-test.sql`、`schema-mysql-test.sql`、`schema-test.sql`、`db/n_platform/V1/V2`。
- **不受影响**：订阅与套餐 14 张表（只加一个开通钩子）；储值 / 会员 / 营销库里存的 `brand_no` 值（迁移令 `chain_no = brand_no`，值不变，G48 改列名随各库另做）。

## §2 方案

### 契约变更

- 库表：见 08（`mch_chain`、`mch_chain_store`、`mch_store` 三维、`mch_chain_franchise`、`mch_store_group(+_member)`、约束批）。迁移 `chain_no` 取原 `brand_no`（08 SQL 已按此改）。
- 端点：见 09 与 07 TSV（新增 54、改 30、删除 2）。
- 权限码：新 `chain.manage`；`chain.goods.release`、`settlement.designate`、`settlement.accept` 登记进 `sys_function_point`；资源类型增 `CHAIN`、`STORE_GROUP`。
- 错误码：70110、70120–70122、70130（09 §0.1），三语文案。
- 配置：无新增；合库切换按 `deploy/ume/n-base-merge/README.md` 第 6 步。

### 工作包（按顺序，每包自带测试，单独提交）

| WP | 内容 | 主要路径 |
|---|---|---|
| 1 | 测试库四份 + 发布包（预检 / 扩展 / 回填 / 收缩 / 回退），本机 MySQL 演练 | `backend/shop-app/src/test/resources/**`、`deploy/ume/n-base-four-domains/` |
| 2 | 连锁核心：`StoreChainPort` 读 `mch_chain(_store)`；品牌 / 连锁服务拆分；结算指定改挂 `CHAIN`；所有 `mch_brand_store_binding` 引用改表；授权资源 `CHAIN` | `shop-merchant/brand/**`、`shop-merchant/port/**`、`shop-gateway/merchantbridge/**`、`shop-base/spi/org/StoreChainPort` |
| 3 | 门店状态三维（子 TDD WP 全部） | 子 TDD §2 |
| 4 | 角色单一真源（子 TDD） | 子 TDD §2 |
| 5 | `/biz/chain/*` 门店侧与总部侧、下发改挂连锁、切店接口、pocket 建店修正、`context` 加 `state`/`chain` | `shop-gateway/portal/biz/**`、新 `shop-merchant/chain/**` |
| 6 | 加盟合约、门店分组、入连锁邀请、默认品牌 + 连锁、`hq-roles` | `shop-merchant/chain/**` |
| 7 | 运营端 `/ops/chains`、`/ops/brands`、停业 / 关店；ops-web 页面与界面清单 | `shop-ops/**`、`ops-web/**`、`docs/technical/design/ui-catalog.json` |
| 8 | 窗口：备份 → 合库 → 四域迁移 → 166 发布 → 冒烟 | `deploy/ume/n-base-merge`、`n-base-four-domains` |

### WP5 连锁部分（门店侧 + 总部下发，09 §5.2 / §5.3）

端点（路径不带编号）：门店侧 `GET /biz/chain/overview`、`GET /biz/chain/peer?storeNo=`、`POST /biz/chain/peer-stock`、
`GET /biz/chain/store-dispatches`、`GET /biz/chain/store-dispatch?dispatchNo=`、`POST /biz/chain/store-dispatches/apply`；
总部侧 `GET/POST /biz/chain/dispatches`、`POST /biz/chain/dispatches/preview`、`GET /biz/chain/dispatch-progress?dispatchNo=`、
`POST /biz/chain/dispatches/nudge`、`POST /biz/chain/dispatches/withdraw`。

| 项 | 决定 |
|---|---|
| 代码位置 | `shop-gateway/portal/biz/BizChainStoreSideController`（门店侧 6 条）、`BizChainDispatchController`（总部侧 6 条）；`shop-merchant/merchant/chain/ChainPeerService(+Impl)`、`ChainDispatchService(+Impl)`。不动 `BizChainController` / `ChainServiceImpl` |
| 当前门店 / 连锁 | 门店侧 = `X-Store-No`（BizContext 已核成员），所在连锁经 `ChainScopeResolver`（只给门店头，不认 `X-Chain-No`）；总部侧同 `BizChainController`：`X-Chain-No` → `X-Store-No` 所在 → 唯一可管 |
| 权限 | 门店侧 overview / peer：`@perm.memberOfSelectedStore`（门店成员）；peer-stock、store-dispatch*：`biz:goods`。总部侧：`@managementAccess.authenticated()` + 连锁资源 `chain.goods.release`（集团所有人天然有） |
| 同连锁他店 | 只认本连锁 `mch_chain_store(ACTIVE)` 成员，非成员 → 70126；今日数字只在本店与他店都是直营（同集团）时给，加盟店的经营数字不互看；今日成交走 `TradeStatsPort#storeTotals(from, storeNos)`、偏低库存数走 `GoodsQueryPort#lowStockCount`、他店库存走 `GoodsQueryPort#snapshot(skuNos, {主体: 门店})`，不直查订单 / 商品表 |
| 下发对象 | 本连锁 ACTIVE 成员且门店生命周期 `ACTIVE`（不用 `accepting_orders`）：停业、下线、套餐只读是暂时不接单，恢复营业时价格 / 新品应已对齐；待开业、停用、关店不收 |
| 下发范围 | `ALL` / `STORES`（所选门店须都是下发对象，否则 70124）；`GROUPS` 先拒（70123），门店分组表由 WP6 建，合并后接 |
| 持久化 | `mch_hq_release(+_store)`；补列 `payload`、`dispatch_scope`、`keep_local_price`、`_store.kept`、`_store.nudged_at`（发布包 `08-hq-dispatch.sql`）。沿用 `ManagementRepository`（JdbcTemplate）：下发与连锁命令共用集团行锁、统一防重重放与统一审计，同 WP2 的理由 |
| 幂等 | 新建下发、门店套用带 `Idempotency-Key`（统一防重，同键异体 → 409）；催办、撤回天然幂等（重复撤回返回当前状态） |
| 套用 | 记录门店确认（`APPLIED`、套用人、保留项 `keep[]`）；`keep[]` 只在下发 `keepLocalPrice=true` 时可填。把内容写进商品 / 营销 / 会员域留待各域端口（见 §6） |
| 错误码 | 70123 按分组下发暂未开放；70124 所选门店不能接收本次下发；70125 下发已撤回或已套用，不能再操作；70126 该门店不在本连锁 |

## §3 选型

| 方案 | 结论 |
|---|---|
| 迁移连锁号 = 原品牌号 | ✅ 储值 / 会员 / 营销库里存的值不用动，读端口换表即可 |
| 新生成连锁号并回写各库 | ❌ 跨 4 个库的回写与回退成本高，无收益 |
| 改名期保留同名视图 `mch_brand_store_binding` | ❌ 先代码后库、同窗发布，不需要双读 |

## §4 风险

| 风险 | 缓解 |
|---|---|
| 新代码先于库上线即报错 | 同窗：库迁移完成后才启动新版本；回退 = 03 回退脚本 + 旧 jar |
| 存量品牌无总部主体 | 预检 a 列出，人工指定后再跑 |
| 门店状态映射改变能否接单 | 回填后逐店对比，有差异整节回滚 |
| 共享工作区他人改同文件 | 每包提交前 `git diff HEAD -- <file>` 只提交自己的行 |

## §5 对账三（实施中逐包填）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1–AC5 | WP2 `ChainServiceTest`(17)、`ChainManagementAdmissionFlowTest`(4)、`ManagementOrganizationHttpFlowTest`、`BrandPromotionAuthorityTest`、`MemberBrandScopeTest`、`StoreRelinkPrecheckFlowTest` | ✅ 2026-12-02 合并后 MySQL：30 类全绿（见下） |
| AC6–AC7 | 子 TDD §5：`StoreStateSplitFlowTest`(5)、`StoreCloseGuardTest`(3)、`OpsStoreGovernFlowTest`、`OpsMerchantPlanFlowTest` | ✅ 同上 |
| AC8 | 子 TDD §5：`BizRoleSingleSourceFlowTest`(10)、`BizEndpointPermTest` | ✅ 同上 |
| AC9–AC11 | WP6 `ChainOperationsTest`(4：分组整组替换 + 区域授权覆盖成员店、跨集团邀请 → 加盟主接受同单入连锁、拒绝后不可接受、开通连锁版建默认品牌 + 连锁且只建一次) | ✅ 2026-12-02 WP6 本机 MySQL：`ChainOperationsTest` 4、`ChainServiceTest` 17(1 skip)、`ChainManagementAdmissionFlowTest` 4、`BizEndpointPermTest` 12、`ArchitectureTest` 27(1 skip)、`BackendI18nParityTest` 6、`MapperSmokeTest` 2、`ManagementOrganizationHttpFlowTest` 1、`ManagementAccountRoutePolicyTest` 5 —— 78 条 0 失败 |
| AC12 | WP5 连锁部分：`ChainDispatchServiceTest`(9)、`ChainPeerServiceTest`(5)、`ChainDispatchHttpFlowTest`(2)；守卫 `BizEndpointPermTest`(12)、`ManagementAccountRoutePolicyTest`(5)、`ArchitectureTest`、`BackendI18nParityTest`(6)、`MapperSmokeTest`(2)；回归 `ChainServiceTest`(17)、`ChainManagementAdmissionFlowTest`(4)、`DeviceStoreSwitchTest`(2) | ✅ 2026-12-02 MySQL 13 类：shop-app 55 条（1 跳过）、shop-merchant 31 条（1 跳过），0 失败；按分组下发待 WP6 合入后接 |
| AC13 | WP5 `DeviceStoreSwitchTest`(2)、`StoreCreationChoicesTest`(2)、`EntityManagementFlowTest`(2) | ✅ 同上 |
| AC14 | WP7 `OpsChainControllerTest`(3：连锁列表四个筛选 + 详情带生效结算指定 + 成员直营 `DIRECT`/不清分与加盟 `FRANCHISE`/要清分；品牌列表带商标主体与连锁数 + `/ops/stores?chainNo=` 只列成员且带 `chain` 块、退出连锁后 `chain=null`；`GET /ops/biz-roles` 不含 OWNER）；回归 `OpsStoreGovernFlowTest`(6)、`StoreStateSplitFlowTest`(5)、`BizRoleSingleSourceFlowTest`(10)、`ChainServiceTest`(17，1 skip)、`ArchitectureTest`(27，1 skip)、`BackendI18nParityTest`(6)、`MapperSmokeTest`(2)；ops-web `customer-read-tabs`/`customer`(https)/`platform-nav` 27 条；packages/shared `ops-perm-matrix`、`ops-data-scope` G1/G3/G4、`nav-function-point`、`enum-registry`、`perm-doc-fresh` | ✅ 2026-12-02 WP7 本机 MySQL：shop-app 8 类 66 条 + shop-merchant `ChainServiceTest` 17 条，0 失败（跳过：`CustomerReportingMysqlTest` 7、`ArchitectureTest` 1、`ChainServiceTest` 1）；ops-web 上述 27 条全过；shared 守卫只剩基线已有的 G2 死条目 |
| AC15 | WP1 本机 MySQL 演练记录（发布包 README） | ✅ 本机演练；.61 真数据待窗口 |
| AC16 | 路径清扫：`BizNoIdPathAliasTest`（别名仍通）、`StoreRelinkPrecheckFlowTest`、`StoreAndStaffFlowTest`（旧员工状态路径 + 显式他店 `storeNo` → 10403）；守卫 `BizEndpointPermTest`、`CommerceRoutePolicy`/`ShopStoreMemberRoutes` 路由策略测试、`check-app-contract`、`check-app-backend-orphan`（88 条不变）、`check-ops-orphan`、`ops-perm-matrix` | ✅ 2026-12-02 合入 v2 后：MySQL 276 条（只剩 v2 自带的 `ArchitectureTest` 全限定名一条，随后 v2 已修）、`shop-merchant` H2 全过、b-app / c-app `vue-tsc` 0 错、vitest 418 / 642 全过；补 categories 别名后相关 68 条全过 |

合并记录（2026-12-02，分支 `n-base-four-domains`，基于 v2 `00d8a07a9`）：WP4 → WP5a → WP3 → WP2 依次合入，
`SHOP_TEST_DB=mysql TZ=UTC mvn -pl shop-app -am test -Dsurefire.forkCount=2` 跑 30 个类 151 条（含 `ArchitectureTest`、`BackendI18nParityTest`、`MapperSmokeTest`），0 失败；b-app / c-app `vue-tsc` 0 错。
pre-push 剩 7 条守卫红，均为 v2 基线已有、与本分支无关（mermaid、`数据库v2` 无状态行、`ops-data-scope` 死条目、`schema-lineage` 的 `sys_region`/`sort_no`、ops-web 三条）。

WP5 连锁部分 pre-push（2026-12-02，HEAD `f4926e880`）：文档 / 契约 / 孤儿端点守卫全过；最后一道全量测试闸 233 红，均与本包无关 —— 192 条 commerce-persistence 与 64 条 `InvoiceServiceMysqlTest` 因干净副本未设 `COMMERCE_MYSQL_URL` 报「Real MySQL required」；shop-merchant `BrandFinancialChangeTest`/`BrandFinancialActivationTest`/`IssuerAuthorityTest`/`StoredValuePolicyAuthorityTest`/`MemberOperatingScopeLockTest` 在 H2 下缺 `mch_store.accepting_orders`（WP4 门店状态合入后 H2 夹具未补，单跑同样红）；本包新测试在该次运行中通过，shop-app 因上游失败被跳过，以上表 MySQL 结果为准。

## §6 对账二（实现完再填）

### WP5 连锁部分（分支 `worktree-agent-a73b1b581e6af16d1`）

与 §2「WP5 连锁部分」的偏差：

| # | 偏差 | 原因 / 后续 |
|---|---|---|
| 1 | 门店「套用」只把 `mch_hq_release_store` 记为 `APPLIED`（含 `kept`、`applied_at`），**不回写**商品价、上下架、活动、会员规则 | 写进商品 / 营销 / 会员域要各域端口，超出本包；套用执行器另立包 |
| 2 | 「催一下」只记 `nudged_at`，不推送消息 | 推送通道（门店消息 / 设备推送）未接 |
| 3 | ~~`scope=GROUPS` 一律 70123~~ **已接（WP6 合入后）**：取本连锁这些分组的成员并集，只发能收的店，写 `group_nos`；分组不属本连锁 → 10404；70123 未发布即删除 | `ChainDispatchServiceTest#storesScopeAcceptsOnlyTargetsAndGroupsResolveToMembers` |
| 4 | `mch_hq_release` 无 `tenant_no` | 沿用原表；按 `chain_no` 隔离，`release_no` 全局唯一 |
| 5 | 他店库存的 `codes` 按对方主体的 SKU 编号匹配 | 跨主体没有统一商品编码；条码匹配待商品域给端口 |
| 6 | `TradeStatsPort.storeTotals(from, storeNos)`、`GoodsQueryPort.lowStockCount(entityNo, storeNo, threshold)` 两个端口新方法 | 他店数字经端口取，不读别域表；低库存阈值暂定 10 |
| 7 | 持久层用 `ManagementRepository`（JdbcTemplate）而非 MyBatis-Plus | 同 WP2：要复用其命令重放、作用域锁与提交后事件 |

改动文件：`git show --stat` 见该分支 WP5 连锁部分提交；库改动 `deploy/ume/n-base-four-domains/08-hq-dispatch.sql`（回滚语句在文件头）。

### WP6 偏差（2026-12-02）

| 计划 | 实际 | 原因 |
|---|---|---|
| `ChainService#ensureDefault` | 独立 `ChainDefaultService#ensureDefault(entityNo)` | 编号预留须在事务外，`ChainServiceImpl` 按包边界只做最小改动 |
| 套餐开通钩子 | 只挂在运营端 `OpsMerchantPlanController.grant`（服务事务提交后）；付费购买 `EntityPlanPurchaseServiceImpl`（待退役）与商城交付未挂 | 商城交付落地时直接调 `ChainDefaultService`；钩子本身无独立测试，`ChainOperationsTest` 直接调服务 |
| 错误码 70110、70120–70122、70130 | 另增 70127–70129、70131–70134（三语 + 响应格式规范 §3）；70135 未用 | 加盟 / 分组 / 邀请的业务失败需可区分 |
| 授权资源 `STORE_GROUP` | `ManagementScopeServiceImpl.can`、`BizIdentityResolverImpl.storePermissionGrants`、`ManagementAuthorityBridge.canAny` 三处把分组授权展开到成员店（仅 ACTIVE 连锁成员） | 区域角色挂分组即覆盖成员店 |
| `PUT /biz/chain/store-groups` 请求体 | 裸数组 `[{groupNo?, name, storeNos, rule, floatBp?}]` | 整组替换语义；不带 `groupNo` 为新建，未列出的分组连成员硬删 |
| 入连锁写法 | 抽出 `ChainMembership`（`ChainServiceImpl.submit` 与邀请接受共用），持久层沿用 `ManagementRepository` | 与改连锁同一事务 / 锁 / 幂等 / 审计模型，Javadoc 已说明 |
| 跨集团授权 | 接受时在连锁集团下授 `STORE/<店> store.read`，来源 `OWNER_ACCOUNT` = 加盟主账号 | 总部读加盟店走既有 `valid()` 校验 |
| 端点路径 | `GET/PATCH /biz/chain/franchise?storeNo=`、`POST /biz/chain/franchise-invitations`、`POST /biz/store/chain-invitations/accept|decline {franchiseNo}` | §0.6 路径不带标识 |
| 前端 | 无界面；登记 `docs/api/backend-ui-delivery-chain-franchise.json` + `docs/api/chain-franchise.openapi.json`（消费方 pocket） | pocket 166 发布后切换 |

未完成：加盟店退出连锁时未同单结束合约、撤销跨集团授权；分组被删后其 `STORE_GROUP` 授权留为悬空（不再覆盖任何店）；
`dispatches` 的 `scope=GROUPS` 已在合并时接上分组表。

### WP7 偏差（2026-12-02）

| 计划 | 实际 | 原因 |
|---|---|---|
| `GET /ops/chains/{c}/stores` | `GET /ops/chain?chainNo=`（详情，新增）与 `GET /ops/chain/stores?chainNo=` | 09 §0.6 路径不带编号 |
| `/ops/customers/chains` 「没有后端」 | 后端其实有（`OpsCustomerController#chains` → `CustomerReportingService#brands` → `OpsCustomerDirectoryPort#brands`），ops-web 改调 `/ops/chains` 后它成孤儿端点，连同服务 / 端口方法与 `CustomerReportingMysqlTest` 里那条断言一起删 | 09 §7「替代 `/ops/customers/chains`」 |
| 运营数据域 | `mch_chain` 按**连锁主体** `entity_no` 登记 MERCHANT；成员门店按 `mch_store` 门店主体裁；`mch_brand` 不登记（无归属列，品牌列表对配了商家域的运营不收窄）；`mch_role` 写进 G4 豁免（只读 `entity_no='*'` 预置行） | 查询走新 `OpsChainMapper`（MyBatis，过拦截器），不用 `executeWithoutScope`；B 端连锁读写走 `ManagementRepository`（JdbcTemplate）不受登记影响 |
| 直营 / 加盟 | 成员与门店 `chain` 块都构造 `StoreChainPort.Chain` 取 `ownership()` / `clearingRequired()`，不另写规则；门店列表一页一次批量取（`OpsChainMapper#chainsOfStores`，口径同 `StoreChainPortImpl`） | 避免逐行调端口 |
| 菜单「商户区」加连锁、品牌 | 一级菜单「客户管理 · 门店连锁」组里：沿用已有 `/customers?tab=chains`（换成新接口 + 详情抽屉），新增 `/customers?tab=brands`「品牌数据」（`V728__ops_customers_brands_menu.sql`，授权照连锁页签复制）；没有加到 `lib/nav.ts` 的旧商户中心目录 | 商户中心不在一级菜单投影里，加进去只进兼容目录；连锁页签与功能点已存在 |
| B 端预置角色权限页 | 放在 `/iam?tab=roles`（同一权限码 `iam:role:grant`）运营角色表下方；新增 `GET /ops/biz-roles`（角色 + 可授码表）；删掉暂存清单 `backend-ops-ui-delivery-biz-role.json` 与 `biz-role-ops.openapi.json` | 不另开功能点 |
| 迁移号 | V728 | 与并行分支可能撞号，合并时按顺序改名 |

生产注意：`V728` 是 Flyway 迁移（`sys_function_point` / `sys_role_point`）；若 166 的运营库不跑 Flyway，窗口里照这三条 INSERT 手工执行。


### 路径清扫（2026-12-02，09 §0.6）

| 计划 | 实际 | 说明 |
|---|---|---|
| 07 里四域 `/biz` 端点改路径 | 37 条：GET/DELETE 编号进查询串，POST/PUT 进请求体；`storeNo` 缺省取 `X-Store-No`（`BizContext.requestedStore()`，显式值照样过门店权限），`managementNo` 缺省取本人集团（`ChainScopeResolver.group`） | 提交 `3b1d14a9a`、`a769fb1cb`、`ace86d26e`、`4edf2e098` |
| 07 里四域 `/ops` 端点改路径 | 46 条；`OpsApiKeyRoutes` 白名单 8 条同改；`ApiResourceAdmin` 自保护补上单数前缀 `/ops/api-resource` | 提交 `1fab4af0c` |
| 外部客户端旧路径 | 留 `@Deprecated` 别名（同服务、同权限码），客户端切换后删：07 内 pocket 8、ai-shop-bapp 6、near-pay 1，另加下行 10 条，共 25（`GET /ops/customers/operating-entities/{id}`，`AiShopBizIdentityClient`） | 系统 API 清单「仍撞名」15 条即这 15 个别名，不是新撞名 |
| 07 之外 | 主体资料 8 条（`/biz/entities/{entity}/…` → `/biz/entity/…`，上传的 `entityNo` 走 multipart 表单字段）+ `GET /biz/entity/create-result` + `GET /biz/merchant/store-opening`：pocket 在调却不在 07 行里，首轮漏掉后补扫；10 条旧路径全留别名（pocket + ai-shop-bapp 6、仅 ai-shop-bapp 4） | 提交 `c44b09d49`、`6d4b161c5`（cherry-pick 后号不同）；`EntityProfileAccountFlowTest` 新增新旧路径同调 pay 的用例；开店结果新旧路径只有 `StoreOpeningRoutePolicyTest` 覆盖（`FoundationQueryMysqlTest` 本机跳过） |

行为变化：显式传他店 `storeNo` 由 10404 改 10403（不存在的店同样 10403，不泄露门店是否存在）；b-app 不再给 pay-setting 传 `storeNo="default"`。
部署脚本 `deploy/ume/oscar-sync/sync.py`、`deploy/ume/store-codes/import.py`、`scripts/automation/verify_v2_store_writes.py` 已改调新路径 —— **新版本部署到 166 之前不要对 166 跑**。
未改：`GET /biz/store/{storeNo}/ship-setting`（不在 07）；`docs/api` 下手写的对接说明（如 `B端基础链路-对接文档.md`）与 `gateway-prod-index` 快照仍是旧路径。
旁改：`docs/technical/TDD-活动卡券储值-API契约.md` P135 换新路径、新增 P140（`EntitlementApiContractCoverageTest` 要求 `/biz/stored-value/` 下的端点都登记）。

### 合入 v2（2026-12-02）

| 事项 | 处理 |
|---|---|
| v2 的 pocket 别名表 `biz-noid-aliases.tsv`（`NoIdPathAliasFilter` 在安全链前把新路径改写成旧路径） | 删 15 行新路径已有真处理器的（其中 `/biz/store/categories` GET/POST 旧处理器已删，留着会 404）；`NoIdPathAliasFilterTest` 加断言：别名表的新路径不准已有处理器 |
| pocket 现版本仍调 `GET/POST /biz/store/{storeNo}/categories`（10 表漏列） | 恢复为 `@Deprecated` 别名，同权限、同门店校验；登记 `pocket-alignment`；`NoIdPathAliasFlowTest` 覆盖本店可读、他店拒 |
| 合并冲突 | `CommerceRoutePolicy` 同时要 `HostRoute.storeInPath()` 与 `NOT_A_STORE`；`BizStaffController`/`BizMerchantController` 保留无编号路径与别名，并把 v2 的请求体校验带到新路径（空 body 不再停用员工、清空角色或授权） |
| v2 自带的闸门红 | 补 `10410 REQUEST_IN_PROGRESS` 进响应格式规范；`plan-status`、`staff-roster` 登记为 pocket 消费（`backend-ui-delivery-handheld-offline-sync.json`） |
| 系统 API 清单的 pocket 列 | 生成器按 `<checkout>/../pocket` 找 pocket 的 `api-catalog.json`，在 worktree 里找不到会把 `pocket页面.tsv` 清空；已带上 pocket 目录重生成（1023 行，pocket 缺口只剩 v2 原有的 `store-orders/offline-import`） |
| pre-push | 只剩 v2 基线已有 6 条守卫红（doc-standard ×2、ops-data-scope G2、schema-lineage、ops-web 两条），与本域无关 |

推送：`origin/v2` `c35ee58b2`（商品訂單域会话推送，含本域 `dd19eefdc`），之后 `f6ff508f2` 加窗口执行单；`release/166-live-20261117` 快进到 `f6ff508f2`，166 包已干净构建（`shop-app` SHA-256 `f314a7afd8e73ddd…`）。

### 上线窗口（未执行）

执行单 [`RUNBOOK-166.md`](../../deploy/ume/n-base-four-domains/RUNBOOK-166.md)。`.61` `n_platform` 同时是线上 .80 与测试机 81 的主库：`origin/v2` 自 `c35ee58b2` 起的任何构建都只能跑在迁移后的库上。
81 由商品訂單域会话备好（`shop-app-v2-f6ff508f2-beauty.jar`，切换脚本改 4 项 5 处，未切换）；.80 上哪些容器连这两个库未确认，负责人待用户指定；以第 0 步预检的连接与授权名单为准。
