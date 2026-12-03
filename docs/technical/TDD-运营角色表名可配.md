# TDD-运营角色表名可配：n_base 上运营账号角色读写 sys_grant

> 状态：已实现（2026-12-03）· 档位：1（新增配置项 `shop.perm.role-member-table`）
> 依据：用户 12-03「修運營端角色」；[基础功能域 T10 分类](基础功能域清单/20-任务清单.md)（n_base 没有 `sys_role_member`，对应表是 `sys_grant`）。
> 同类先例：`BookingReadTables`（预约读表改写拦截器）、[TDD-单据号登记表名可配](TDD-单据号登记表名可配.md)。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 不配 `shop.perm.role-member-table`（或配 `sys_role_member`），When 运营端读写角色成员，Then SQL 不改，仍是 `sys_role_member`（166、测试库不受影响） | `RoleMemberTable` 仅在配了键时注册；旧名时不改写 |
| AC2 | Given 配成 `sys_grant`，When 查人员角色 / 统计角色人数 / 分配角色 / 撤销角色，Then 都落在 `sys_grant`：查询只看角色类授权（`grant_type` 为 ROLE 或空，不把直授功能点当角色）；新增补 `grant_type='ROLE'`、`status='ACTIVE'`、`tenant_no='MAIN'`；撤销（逻辑删除）同时记 `status='REVOKED'`、`revoked_at` | `RoleMemberTable.rewrite` |
| AC3 | Given 配成白名单以外的值，When 装配，Then 拒绝启动 | `RoleMemberTable` 构造 |

## §1 设计

- `sys_grant` 是 `sys_role_member` 的超集：列都在、唯一键同为 `uk_role_member(end_code,subject_no,role_code,scope_no)`。
  多出 `grant_type / point_code / valid_from / valid_to / status / revoked_by / revoked_at`；`tenant_no` 非空无默认。
- .61 n_base 现状（12-03 只读）：32 行全是 `tenant_no='MAIN'`、`grant_type='ROLE'`；26 行 ACTIVE、6 行 REVOKED 且 `deleted=1`。
  所以新增补 `MAIN`，撤销与已有数据的写法一致（REVOKED + deleted=1）。
- 只改写 `PermMappers$RoleMemberMapper` 的语句（按 MappedStatement id 前缀），实体、`OpsStaffRoles`、`PermConfigServiceImpl` 不动。
- 在 `beforePrepare` 改写，覆盖查询、分页计数（`_mpCount`）、新增、逻辑删除四种形态；数据权限拦截器排在它前面，看到的仍是原 SQL。
- 查询用派生表 `FROM (SELECT * FROM sys_grant WHERE grant_type IS NULL OR grant_type='ROLE') sys_role_member`，
  保留原别名，后面的 `WHERE deleted=0 AND …` 原样可用。
- 新增 SQL 形状认不出时直接报错，不静默写错表。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `backend/shop-core/.../platform/perm/mapper/RoleMemberTable.java` | 新增：InnerInterceptor，键 `shop.perm.role-member-table`，白名单 `{sys_role_member, sys_grant}` |
| `backend/shop-store-mybatis/.../common/config/PrimaryPersistenceConfiguration.java` | `mybatisPlusInterceptor` 按名字可选接入 `roleMemberTableInterceptor` |
| `backend/shop-core/src/test/.../platform/perm/mapper/RoleMemberTableTest.java` | AC1–AC3，真跑 MyBatis-Plus 生成的 SQL（H2 MySQL 模式） |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `RoleMemberTableTest#legacyNameLeavesTheSqlAlone` | 通过 |
| AC2 | `RoleMemberTableTest#designTableCarriesSelectCountPageInsertAndRevoke`（selectList / selectCount / selectPage / insert / deleteById） | 通过 |
| AC3 | `RoleMemberTableTest#unknownTableIsRejected` | 通过 |

```
RoleMemberTableTest                tests=3,  failures=0, errors=0
perm 其余（RolePermResolverCache / ForceLogoutOutsideTransaction / GatedMenuStatus）  tests=11, failures=0
ArchitectureTest                   tests=27, failures=0, errors=0, skipped=1
```

## §6 实现记录

**偏差说明**：
- 设计时以为撤销 SQL 是 `SET deleted=1 …`；实测 MyBatis-Plus 送出的是 `SET updated_at=?,updated_by=?, deleted=1 WHERE …`，
  改为匹配 WHERE 之前的 `deleted=1`。
- `tenant_no` 非空无默认是动手后核对实库才发现的，新增时补 `MAIN`。

## 部署

1. 81 env 加 `SHOP_PERM_ROLE_MEMBER_TABLE=sys_grant`，部署含本改动的版本。
2. 166 不配（主库是旧库，有 `sys_role_member`）；166 切到 n_base 时再配。
3. 复测：运营端「员工」页能看到角色、能分配与撤销角色；登录后菜单按角色正常显示。
