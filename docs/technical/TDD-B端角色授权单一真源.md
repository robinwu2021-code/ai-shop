# TDD-B端角色授权单一真源

状态：草稿（2026-12-02 用户定「按建议」，方案待确认）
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
- 端点：无新增。B 端登录后下发的权限集合可能变小（兜底去掉后），属行为修正。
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

## §5 对账三（实现时填）

| AC | 测试 |
|---|---|
| AC1 | 迁移后插 BIZ 行被 CHECK 拒绝（集成测） |
| AC2 | `BizContextTest#no_store_perms_means_no_access` |
| AC3 | `StaffServiceTest#owner_cannot_be_disabled` |
| AC4 | `BizIdentityResolverImplTest#group_owner_sees_all_entities_stores` |
| AC5 | `OwnershipTransferServiceTest#updates_both_layers_and_bumps_revision` |
| AC6 | `OpsServiceImplTest#roles_come_from_role_member_only` |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | 用户定：B 端以 `mch_*` 为真源、老板两层（n_base S4 三件事之一） |
