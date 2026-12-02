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
| AC14 | 运营端看连锁、品牌列表与成员 | `/ops/chains`、`/ops/chains/{c}/stores`、`/ops/brands` |
| AC15 | 数据库在 .61 一次切到目标结构，迁移前后每店能否接单一致 | 发布包 `deploy/ume/n-base-four-domains/` |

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
| AC9–AC12 | WP5–6 `ChainOperationsTest` | |
| AC13 | WP5 `DeviceStoreSwitchTest`(2)、`StoreCreationChoicesTest`(2)、`EntityManagementFlowTest`(2) | ✅ 同上 |
| AC14 | WP7 `OpsChainControllerTest` | |
| AC15 | WP1 本机 MySQL 演练记录（发布包 README） | ✅ 本机演练；.61 真数据待窗口 |

合并记录（2026-12-02，分支 `n-base-four-domains`，基于 v2 `00d8a07a9`）：WP4 → WP5a → WP3 → WP2 依次合入，
`SHOP_TEST_DB=mysql TZ=UTC mvn -pl shop-app -am test -Dsurefire.forkCount=2` 跑 30 个类 151 条（含 `ArchitectureTest`、`BackendI18nParityTest`、`MapperSmokeTest`），0 失败；b-app / c-app `vue-tsc` 0 错。
pre-push 剩 7 条守卫红，均为 v2 基线已有、与本分支无关（mermaid、`数据库v2` 无状态行、`ops-data-scope` 死条目、`schema-lineage` 的 `sys_region`/`sort_no`、ops-web 三条）。

## §6 对账二（实现完再填）
