# TDD-同库数据源沿用主库：具名数据源与主库同库同账号时不另开池

> 状态：已实现（2026-12-03）· 档位：1（改变 `shop.datasources.*` 的装配语义，不加新键）
> 依据：81 冒烟 12-03 03:01Z 建单 10500（商品訂單域转达日志）；[TDD-n_base单句柄](TDD-n_base单句柄.md)（1d031ac5f）的后果。
> 上游：[ADR-066](ADR/) 模块数据源句柄；[TDD-单据号登记表名可配](TDD-单据号登记表名可配.md)。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 具名数据源与主库（`spring.datasource.*`）连同一个「主机:端口/库名」且账号相同，When 装配，Then 不另开池：`<名>DataSource / SqlSessionFactory / TxManager` 是主库那一组的别名；绑到它的平台/公共与主库同事务，发号登记在平台事务里通过「须加入业务事务」检查 | `ModuleDataSourceRegistrar.registerSource` + `samePlaceAsPrimary` |
| AC2 | Given 同库但账号不同，When 装配，Then 照旧另开池（权限可能不同，不替用户合并） | 同上，账号比较区分大小写 |
| AC3 | 位置比较忽略连接参数、大小写，MySQL 不写端口按 3306；端口或库名不同即视为两个库 | `placeOf` |

## §1 设计

**问题**：81 主库就是 n_base 主池；S1 让平台跟着公共绑到 `common61`（同样是 n_base，另一个池）。
建单链路 `withReservation → withStoreLock(平台事务) → writes(交易事务) → insert → takeReserved`：
发号仓储绑主库事务管理器，检查 `hasResource(主库 DataSource)`。S1 之前平台走主库，门店锁事务碰巧把主库绑进同步；
S1 之后平台是另一个池，主库不在任何事务里，检查失败 →「Bind must join the owning service transaction」→ 10500。

**为什么不改发号（商品訂單域提的 ① / ②）**：
- ① 发号改绑平台句柄：所有只开了主库事务的发号链路（商户连锁、库存对账等十余处）在 81 会反过来失败。
- ② 放宽检查：登记会在业务事务外自动提交，失去「回滚不留号」。
- 根因是**同一个库开了两个池**——注册器的类注释早就写明这会把原本同事务的写静默拆开。所以在注册器里消除这种形态：
  同库同账号就复用主库那一组 bean。81 上平台、公共、主库重新是同一个事务管理器，与 S1 之前、与 166 一致。

**边界**：只比到「主机:端口/库名」+ 账号。IP 与主机名混写会当成两个库 → 照旧另开池（不会误并，只是没修好）；
部署时让两条连接串写法一致即可。不适用于支付组（`payDataSource`），它不经过这里。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `backend/shop-store-mybatis/.../common/config/ModuleDataSourceRegistrar.java` | `registerSource` 先判同库同账号 → 注册三个别名指向主库；新增 `samePlaceAsPrimary`、`placeOf` |
| `backend/shop-store-mybatis/src/test/.../common/config/ModuleDataSourceRegistrarTest.java` | AC1–AC3 + 81 现状的反面用例（双数据源下发号检查失败） |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `ModuleDataSourceRegistrarTest#source_on_the_primary_database_reuses_the_primary_handles`（含在平台事务里 `takeReserved` 过检查） | 通过 |
| 复现 | `ModuleDataSourceRegistrarTest#separate_pool_does_not_satisfy_the_primary_bound_numbering`（主库与平台是两个 DataSource → 「Bind must join…」，即 81 的报错） | 通过 |
| AC2 | `ModuleDataSourceRegistrarTest#same_database_with_another_account_keeps_its_own_pool` | 通过 |
| AC3 | `ModuleDataSourceRegistrarTest#place_of_ignores_parameters_case_and_default_port` | 通过 |

```
ModuleDataSourceRegistrarTest      tests=13, failures=0, errors=0
DocumentNumberStoreTest            tests=11, failures=0, errors=0
DocumentNumberCoordinatorTest      tests=4,  failures=0, errors=0
```

## 部署（81）

1. 核对 81 env：`spring.datasource.url`（主库）与 `shop.datasources.common61.url` 的「主机:端口/库名」写法一致、用户名相同。
   不一致就改成一致（不需要改绑定）；`shop.modules.common / foundation` 的绑定保持现状。
2. 部署后看启动日志里只有一个 n_base 连接池（不再有 `common61-pool`），复测建单。
3. 166 不受影响：主库是旧库，与任何 n_* 具名数据源都不同址。
