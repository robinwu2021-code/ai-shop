# TDD-B端角色授权单一真源

状态：已实现（2026-12-02，n_base 四域 WP4；2026-12-02 用户定「按建议」）
档位：1 · 依据：[n_base 领域实体 §5](design/数据库设计/n_base/03-领域实体.md)、[缺口清单](design/数据库设计/n_base/04-缺口清单.tsv) G31、G32、G34 · 动了：`sys_role` / `sys_grant` 约束、`ops_staff.roles` 退役、静态权限兜底
创建：2026-12-02 · 最后更新：2026-12-02

## 一句话

B 端角色与授权只认 `mch_role` / `mch_role_point` / `mch_grant`；`sys_*` 只管运营端。老板分两层：**集团所有人**（`mch_group.owner_actor_no`）与**主体老板**（`mch_account.is_owner`），各存一处。

## 现状（2026-12-02 代码盘点）：运行时其实已经是单一真源

| 机制 | 用在哪 | 结论 |
|---|---|---|
| `mch_role` + `mch_role_point` | `MerchantRoleServiceImpl`、`RolePointStore` | ✅ B 端角色真源 |
| `mch_grant`（ROLE 行） | `StoreRoleGrants`（人 × 门店的角色） | ✅ |
| `mch_grant`（PERMISSION 行） | `ManagementScopeServiceImpl`、品牌 / 储值服务 | ✅ |
| 判权 | `BizIdentityResolverImpl.resolve*` → `BizContext.can()` | 读上面三张 |
| `sys_role` / `sys_role_point` / `sys_role_member` | `RolePermResolver`、`OpsStaffRoles` 写死 `end_code='OPS'` | 只有运营端用；**没有任何 BIZ 行、BIZ 代码路径** |
| `sys_grant` | 无任何 Java / XML 引用 | 只存在于设计 DDL（`end_code` 注释写 OPS/BIZ/MP） |
| `BizPerms.ROLE_PERMS` 静态表 | `BizContext` 在某店没有 `permsByStore` 时兜底 | ⚠ 第三个来源：库里改了角色，兜底仍按代码里的旧表放行 |
| `ops_staff.roles` JSON | 运营账号 | ⚠ 与 `sys_role_member` 重复 |
| 老板 | 门店权限看 `mch_account.is_owner`；集团 / 品牌层看 `mch_group.owner_actor_no`；授权有效性看 `authority_source_type` | 两层，各一处——与建议一致，只差写清楚换负责人怎么同步 |

所以这份 TDD 不是「迁数据」，而是**把已经成立的事实锁死**，并清掉两个旁路。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | B 端角色与授权只有一个真源（G31） | `sys_role`、`sys_role_point` 加 `CHECK (end_code <> 'BIZ')`；`sys_grant` 设计 DDL 去掉 BIZ/MP 说明 |
| AC2 | 库里改了角色权限，判权立刻按库（B-D5-04） | 去掉 `BizPerms.ROLE_PERMS` 运行时兜底：无 `permsByStore` = 无权限；静态表只留作种子与测试基线 |
| AC3 | 主体老板对本主体全部门店天然有权、不入授权表、不能被停用（B-D5-09） | 维持 `mch_account.is_owner`；`setStatus` 对老板账号拒绝停用（补测试） |
| AC4 | 集团所有人看全集团（pocket「店主 · 9 間門店」跨主体） | `mch_group.owner_actor_no` 判定；`BizIdentityResolverImpl` 对集团所有人展开集团下全部主体的门店 |
| AC5 | 换负责人双方确认，两层同步（O-D5-10） | 一个领域服务 `OwnershipTransferService` 同时改 `mch_account.is_owner`（新老两行）与（若该主体老板就是集团所有人）`mch_group.owner_actor_no`、`auth_revision+1`，撤销旧老板授出且来源为 `OWNER_ACCOUNT` 的授权需重新确认——本 TDD 只定接口与规则，端点随 O-D5-10 另做 |
| AC6 | 运营端角色只有一处（G34） | `ops_staff.roles` 停写停读，以 `sys_role_member` 为准；列保留一版后删 |

孤立项：AC5 的端点（运营替主体换负责人）需求为「要」但本次不做，只落规则。

## §1 影响面

- 改：`BizContext`（兜底）、`BizIdentityResolverImpl`（集团所有人展开）、`ops_staff` 读写点、两条约束迁移。
- 不受影响：`mch_role` / `mch_grant` 的读写、B 端角色管理页面、运营菜单与 `sys_function_point`。
- 风险点：去掉兜底后，**没有 `mch_role_point` 行的预置角色**会突然无权。上线前跑一次「每个在用角色码在 `mch_role_point` 都有行」的检查（V642 已回填预置角色，需在 .61 / 166 实查）。

## §2 方案

### 契约变更

- 库表：`sys_role`、`sys_role_point` 加 `CHECK (end_code <> 'BIZ')`（先查存量，有 BIZ 行则停）；`ops_staff.roles` 标废弃。`sys_grant` 无代码引用：保留表（n_base 已搬），设计 DDL 注释改为仅 OPS；运营授权现走 `sys_role_member`（不在 n_base 97 张内，所在库待查），两者谁是运营授权真源另记一条缺口，不在本 TDD 定。
- 端点（09 §6；新增端点按 09 §0.6 路径不带编号）：新增 `POST /biz/staff/login`（`Idempotency-Key` 头，体 `{mchAccountNo, loginPhone?, loginEmail?, employeeCode?}`）、`PUT /ops/biz-role/points`（`iam:role:grant`，体 `{roleCode, points[]}`）；删除 `POST /ops/staffs/{staffNo}/role`（改用已有的 `/roles`）。行为修正：`/biz/role/{roleCode}` 改删预置角色由 10400 改为 10403；`/biz/role-perms` 只返回功能点目录里 B 端、后端已实现的点。B 端登录后下发的权限集合可能变小（兜底去掉后）。已有路径（`/biz/staff/{mchAccountNo}/store`、`/biz/role/{roleCode}` 等）本次不改名，合并后另有一次清扫。
- 权限码、i18n、配置：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-base-auth/.../BizContext.java` | 去掉 `BizPerms.ROLE_PERMS` 兜底 |
| 修改 | `shop-merchant/.../BizIdentityResolverImpl.java` | 集团所有人：`mch_group.owner_actor_no` 命中时展开集团下全部主体门店，权限 `*` |
| 新增 | `shop-merchant/.../OwnershipTransferService`（接口 + 实现） | 两层同步的唯一入口（AC5） |
| 修改 | `OpsStaff` 实体与 `OpsServiceImpl` | 不再读写 `roles` |
| 新增 | 迁移脚本（`n_base` 补充） | 两条 CHECK |
| 修改 | `docs/technical/design/schema/ddl/02-n_common.sql` | `sys_grant` 注释 |

## §5 对账三

测试类 `backend/shop-app/src/test/java/ai/neargo/shop/scenario/BizRoleSingleSourceFlowTest.java`（MySQL 测试库，`SHOP_TEST_DB=mysql`）。

| AC | 测试 |
|---|---|
| AC1 | `#biz_rows_are_rejected_by_check`：插 `sys_role` / `sys_role_point` 的 BIZ 行、`mch_grant` 角色行带权限码，分别被 `ck_sys_role_not_biz` / `ck_sys_role_point_not_biz` / `ck_grant_kind` 拒绝；OPS 行照常 |
| AC2 | `#builtin_role_points_in_db_decide_access`：运营 `PUT /ops/biz-role/points` 把 COURIER 改成只有 `biz:ship`，持有者下一个请求 `/biz/order` 即 70006、`/biz/context.perms` 只剩 `biz:ship`；OWNER 10403、`biz:store:admin` 70015。另 `BizPermsTest#noRoleMeansNoPermission`（无 `permsByStore` = 零权限） |
| AC3 | `#owner_cannot_be_disabled`：停用老板 10400，状态仍 ACTIVE |
| AC4 | `#group_owner_sees_all_entities_stores`：两主体挂同一集团、所有人 `USER:` 甲老板；甲老板带乙门店号 → 乙主体、`owner=true`、`perms` 含 `*`；乙老板带甲门店号仍回落自己主体 |
| AC5 | `#updates_both_layers_and_bumps_revision`：`is_owner` 新老两行对调、`owner_actor_no` 改为 `MCH:新老板`、`auth_revision` 3→4；重复调用幂等 |
| AC6 | `#roles_come_from_role_member_only`：`POST /ops/staffs` 后 `ops_staff.roles` 为 NULL，角色只在 `sys_role_member`；旧 `/ops/staffs/{no}/role` 不再成功 |
| 09 §6 | `#roles_list_and_builtin_guards`（预置 + 本主体自定义、不含别家；预置改删 10403；在用的删 10409，收回后可删）、`#store_grant_adds_and_revokes_one_grant_row`（一条 STORE 级 ROLE 授权，收回 REVOKED）、`#role_perms_only_done_biz_points`（功能点改 NOT_IMPLEMENTED 后不下发）、`#staff_login_update`（缺头被拒、同键重放同结果、撞号 10409、老板 10409） |

实跑（2026-12-02，`SHOP_TEST_DB=mysql mvn -o -pl shop-app,shop-core -am test -Dsurefire.forkCount=4`）：

```
Tests run: 10, Failures: 0, Errors: 0 -- in B 端角色授权单一真源
Tests run: 12, Failures: 0, Errors: 0 -- in MerchantRoleFlowTest
Tests run: 11, Failures: 0, Errors: 0 -- in BizPermsTest
Tests run: 6,  Failures: 0, Errors: 0 -- in CourierOrderViewTest
Tests run: 4,  Failures: 0, Errors: 0 -- in BizRoleSeedTest
Tests run: 8,  Failures: 0, Errors: 0 -- in PricingManualAuthorityTest (shop-core)
Tests run: 27, Failures: 0, Errors: 0, Skipped: 1 -- in ArchitectureTest
Tests run: 6,  Failures: 0, Errors: 0 -- in BackendI18nParityTest
Ops*FlowTest / OpsNotifyFlowTest / StoreAndStaffFlowTest / Print*Test 等共 395 条：唯一失败 OpsDataScopeFlowTest#reviewQueueIsScopedByMerchant
  —— rvw_review.like_count NOT NULL 无默认值，HEAD 上的测试建表即如此，与本 TDD 无关
```

## §6 偏差与遗留

- 预置角色用 `entity_no='*'`（`MchRole.BUILTIN_ENTITY`，库里现状），不是空串。
- 「后端已实现」按 `backend_status IN ('DONE','IMPLEMENTED')`：库里现值是 IMPLEMENTED，目标注释写 DONE（G37），两者都认。
- 预置角色在库里缺行会零权限：生产补种 `deploy/ume/n-base-four-domains/05-seed-biz-roles.sql`（幂等 `INSERT … SELECT … WHERE NOT EXISTS`，只补一个码都没有的预置角色，并登记 B 端功能点）；测试库同一份种子在 `schema-test-extra.sql`。
- 配送员「只看自己的单」改由库里权限推出（店内角色只有 COURIER、其余角色无 `*` / `biz:order:view`），`BizContext` 新增 `courierOnlyStores`，不再按静态表判。
- 集团所有人（AC4）：带集团内任一门店号即按那个主体的老板解析；`storeNos` 仍是当前主体的门店（同主体判定不变），没有做「一次列出全集团门店」的跨主体列表。
- `/biz/staff/login` 的幂等靠「写绝对值」：同键重放结果相同，未落幂等键表。
- AC5 只有领域服务、无端点（随 O-D5-10 另做）；旧老板以 `OWNER_ACCOUNT` 为来源授出的授权按现有 `ManagementScopeServiceImpl` 实时校验自然失效，未另写撤销。
- `PUT /ops/biz-role/points` 未写运营审计日志（遗留）。
- `StoreFeatureMatrix.forBusinessType` 展示矩阵仍读 `BizPerms` 静态表（只用于展示，不判权；遗留）。
- 测试建表：`gen-platform-test-schema.py` 的 `DROP INDEX` 现会同时去掉对应 `UNIQUE KEY` 行（`mch_role` 唯一键改为 `(tenant_no, entity_no, role_code)` 才能让每个主体有同名自定义角色）。
- v2 上 `PrdServiceDefinition` / `PrdFulfillmentRequirement` 被一次文档提交误删，后端不编译，单独提交恢复。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | 用户定：B 端以 `mch_*` 为真源、老板两层（n_base S4 三件事之一） |
| 2026-12-02 | 实现（n_base 四域 WP4）：AC1–AC6 与 09 §6 员工/角色端点，测试见 §5 |
