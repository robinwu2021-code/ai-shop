# TDD-违禁词换到服务库：违禁词读写 n_service 的 risk_banned_word

> 状态：已实现（2026-12-03）· 档位：1（新增模块句柄 `shop.modules.risk.datasource` 与配置项 `shop.risk.banned-word-table`）
> 依据：81 零售上架 `POST /biz/goods/:no/submit` 10500「Table 'n_base.sys_banned_word' doesn't exist」（rid `45ad1a517269492ca6b96af35dc22684`，商品訂單域转达）；
> 设计：`db-module-tables.csv` / 分库清单把违禁词放在平台服务库 `n_service`，表名 `risk_banned_word`。
> 同类先例：[TDD-运营角色表名可配](TDD-运营角色表名可配.md)（表名按配置改写）、[TDD-同库数据源沿用主库](TDD-同库数据源沿用主库.md)（模块句柄）。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 绑 `shop.modules.risk.datasource=<服务库数据源>` 且 `shop.risk.banned-word-table=risk_banned_word`，When 商品提交审核、店招/公告校验、运营端违禁词增删改查，Then 都读写服务库的 `risk_banned_word` | `RiskTableMapper` 标记 + `ModuleMapperScanConfig` 收到 `risk` 句柄；`BannedWordTable` 改写表名 |
| AC2 | Given 都不配，Then 行为不变：主库 `sys_banned_word`（本机、测试库） | `risk` 未绑定时句柄是主库；拦截器只在配了键时注册 |
| AC3 | Given 表名配成白名单以外的值，Then 拒绝启动 | `BannedWordTable` 构造 |

## §1 设计

- 新模块 `risk`（`ModuleDataSources.RISK`），与 `notification` 同在服务库，但不混进通知句柄：风控不是通知，以后黑名单、风险规则也归这里。
- `PlatformMappers.BannedWordMapper` 改继承标记 `RiskTableMapper`：全局扫描按标记排除，风控扫描按标记收（与 `CommonTableMapper` 同一做法），调用方与包都不动。
- 新旧两表列完全相同（12-03 核对：`id, tenant_no, word, reason, enabled` + 审计列），两边都是 0 行，不搬数据；只改写 `BannedWordMapper` 语句里的表名。
- 写操作没有声明式事务（运营端单条增删改），换库不涉及跨库事务。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `shop-store-mybatis/.../common/config/ModuleDataSources.java` | 新增 `RISK` 与三个 bean 名，加入 `MODULES` |
| `shop-store-mybatis/.../common/config/RiskTableMapper.java` | 新增标记 |
| `shop-store-mybatis/.../common/config/PrimaryPersistenceConfiguration.java` | 可选接入 `bannedWordTableInterceptor` |
| `shop-app/.../config/MybatisPlusConfig.java`、`ModuleMapperScanConfig.java` | 全局扫描排除标记；风控扫描收到 `risk` 句柄 |
| `shop-core/.../platform/mapper/PlatformMappers.java` | `BannedWordMapper` 继承 `RiskTableMapper` |
| `shop-core/.../platform/mapper/BannedWordTable.java` | 新增：表名改写拦截器，白名单 `{sys_banned_word, risk_banned_word}` |
| `shop-core/src/test/.../platform/mapper/BannedWordTableTest.java` | AC1–AC3 |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `BannedWordTableTest#designTableCarriesInsertSelectUpdateAndDelete`（insert / selectList / updateById 带乐观锁 / deleteById） | 通过 |
| AC2 | `BannedWordTableTest#legacyNameLeavesTheSqlAlone`；`ModuleDataSourceRegistrarTest`（逐个模块未绑定时指主库）13 个 | 通过 |
| AC3 | `BannedWordTableTest#unknownTableIsRejected` | 通过 |

```
BannedWordTableTest            tests=3,  failures=0
ModuleDataSourceRegistrarTest  tests=13, failures=0
ModuleTxManagerConventionTest  tests=2,  failures=0
ArchitectureTest               tests=27, failures=0, skipped=1
DesignTableNameTest            tests=1,  failures=0
```
（在 HEAD 的临时工作树跑：主工作区当时有别的会话未提交的改动，shop-core 测试编译不过。）

## 部署

1. 81：`shop.modules.risk.datasource=service61`、`shop.risk.banned-word-table=risk_banned_word`（env：`SHOP_MODULES_RISK_DATASOURCE`、`SHOP_RISK_BANNED_WORD_TABLE`）。`service61` 已是发票、通知在用的数据源，账号已有 `n_service` 权限。
2. 166（v2 构建）：同样两项，数据源照 81 的服务库绑定。见 RUNBOOK-166 §5。
3. 复测：商家端提交商品审核成功；运营端违禁词页能增删；`n_service.risk_banned_word` 有新行。
