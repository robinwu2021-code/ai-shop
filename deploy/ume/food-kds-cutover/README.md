# 餐饮厨显迁移到行业库

`ADR-068` 将餐饮厨显及工位运行归到 `n_industry`。本批处理工位、运行状态、事件、门店游标、设备订阅和语音命令。两组 JDBC Mapper 和事务管理器由 `FoodKdsAutoConfiguration` 装配。独立切换采用厨显单独绑定，行业公共句柄继续服务其他餐饮能力。

## 本批实施范围

| 验收条件 | 代码落点 | 验证 |
| --- | --- | --- |
| 厨显绑定目标库后，旧库不可访问也能启动 | `FoodKdsAutoConfiguration` 选择同一具名连接池和事务管理器，独立检查六表列与唯一键 | `FoodKdsIndustryDatabaseTest.writesStationCatalogAndRunsKdsWithOnlyTheIndustrySchemaAccessible` |
| 工位目录和厨显共用行业库，保留目录写入的事务语义 | `FoodKdsAutoConfiguration.industryStationService` 复用 `StationServiceImpl`、原 Mapper 和 `RequestIdempotencyPortImpl` | MySQL 9 验证创建与改名、SKU 路由版本及重放、审计失败连带回滚、厨显读回同一工位 |
| 保留同门店的事件顺序、原授权和语音回执 | 复用 `FoodKdsServiceImpl` 与 `FoodStationRuntimeServiceImpl` 及现有业务键。事件与游标、语音回执各自在原事务提交 | 本地 MySQL 9 验证订阅重放、事件去重、工位控制、语音重复回执、重启与缺索引拒绝启动 |

### 数据源配置与切换顺序

1. 核对当前部署的行业、交易与主库实际连接。下面的单源迁移命令适用于工位、SKU 路由、门店策略、审计、回执与厨显旧表都在同一旧 schema 的环境。若已拆分过，先按实际 owner 归集并逐表核对源数据。
2. 确认工位独立发布关闭，旧库没有 `STATION` 修订，工位无发布指针。确认原商品端口在预定拓扑下能读到 SKU。盘点其他餐饮流程对旧库的依赖以及会将事件写给厨显的生产者，使用完整宿主验证实际触发链路和回滚边界。
3. 停止旧版本工位目录、厨显及相关事件写入，排空在途请求并备份两侧数据。工位目录依赖同库的 `fnb_store_policy` 行锁。切换前须确认门店策略写入已归属同一行业库，或在限定演练窗口内冻结旧库策略写入和新增门店。演练窗口结束后，若策略写入仍由旧库负责，先停工位写入再恢复策略写入。
4. 在目标应用 `01-industry-kds.sql`（已应用的环境跳过），再应用 `03-industry-station-catalog.sql`。用 `station-catalog` 组一次对账迁移六张厨显表、门店策略、SKU 路由及工位动作对应的审计与幂等回执。软删除路由也迁移，用于保留路由版本。迁移与校验中任一冲突都应阻止换绑。
5. 用同一批配置生效 `shop.food.kds.datasource=<shop.datasources 下的 n_industry 连接名>` 和 `shop.food.kds.station-catalog-enabled=true`。确认仅新版本接收请求，再验收工位增改、SKU 路由替换、请求重放、厨显授权及事件重放。
6. 目标侧尚无新增写入时，停流量后同时撤回两个配置。若已写入目标，先冻结两侧，核对并回迁工位版本、软删除路由、审计、回执以及厨显游标、事件和设备状态，再恢复旧侧流量。

执行前设置 `FOOD_SOURCE_DB` 为已核实的源 schema。迁移脚本要求显式提供源库。

```sh
mysql --defaults-extra-file="$MYSQL_CNF" n_industry < deploy/ume/food-kds-cutover/03-industry-station-catalog.sql
python3 deploy/ume/food-kds-cutover/reconcile.py apply --group station-catalog --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_industry
python3 deploy/ume/food-kds-cutover/reconcile.py verify --group station-catalog --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_industry
```

### 本批本地验证

工位目录的创建、修改和 SKU 路由替换沿用原命令作用域、版本校验和审计记录。显式开启
`shop.food.kds.station-catalog-enabled=true` 后，目录与厨显使用同一命名连接池。门店策略行锁、
工位、SKU 路由、审计和幂等回执在同一 InnoDB 事务中提交。SKU 原始商品事实在事务开始前
通过原商品端口读取。工位独立发布与目录绑定互斥，包含工位发布历史的环境须先迁移发布链路。

使用 MySQL 9.7.4（`127.0.0.1:3308`）。测试从仓库行业库 DDL 取三张基础表，再执行 `01-industry-kds.sql`。启动厨显的账号只获准访问本轮行业库测试 schema，连接 `ai_shop_ume` 被拒，Spring 厨显上下文没有注册主数据源。通过订阅重放、事件去重、事件和游标回滚、工位暂停、语音领取及重复回执、重启读回状态。删除门店事件序号唯一键后，启动校验按预期拒绝。

`FoodKdsIndustryDatabaseTest`、`FoodKdsSubscriptionTest`、`FoodStationRuntimePersistenceTest`、`FoodStationRuntimeTest` 共 12 项通过，0 失败、0 跳过。MySQL 以毫秒保存订阅到期时间，授权时直接使用相同精度，保证首次响应与重放一致。此次验证为本地装配，未修改线上绑定。

使用仓库餐饮验收组合 profiles 执行 `FoodEmbeddedWiringTest` 和 `FoodHostConfigurationParsingTest`，7 项通过、0 失败，1 项仅适用于独立网关构建而跳过。

## 准备与核对

1. 停止这六张表的写入并备份两侧数据。确认目标原有的 `fnb_station`、`fnb_kds_event`、`fnb_kds_subscription` 都是空表。若已有写入，先核对其业务键、来源和订阅请求号。
2. 在目标库执行一次 `01-industry-kds.sql`。它补齐三张运行表、设备订阅的原始授权与撤销请求字段，以及事件、游标和订阅的唯一性约束。
3. 使用仅有源库读取和目标表写入权限的账号运行同步。配置文件使用 MySQL `[client]` 格式。

```sh
python3 deploy/ume/food-kds-cutover/reconcile.py apply --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_industry
python3 deploy/ume/food-kds-cutover/reconcile.py verify --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_industry
```

同步逐列核对工位编号、门店事件序号、原授权请求、撤销和语音回执等原始字段。匹配行可重复执行，缺失行补齐，已有不一致时回滚本次同步。目标事件和订阅保留新库自增主键，原业务键保持唯一。

切换共享 `industry` 句柄前要补齐同句柄的其他调用，并核对交易过程触发厨显事件时的事务边界。当前餐饮启动校验仍通过主数据源验证完整旧餐饮结构，桌台、排队等其他行业 Mapper 也使用这条句柄。暂时保持当前宿主的数据源绑定。

## 本地 MySQL 演练

按 2026-11-27 的 .61 实际表结构建隔离库。源与目标在初查时对应的现有表均为零行。用每张表各一条合成数据验证首次新增 6 条、第二次新增 0 条、逐列比对 6 条。修改目标事件后，重复执行检测到冲突，之前尝试写入的工位运行状态也随同回滚。

使用只有目标访问权的账号运行现有 Java Mapper，验证了工位、订阅、事件和游标读取，门店隔离，重复事件拦截，以及事件与游标的事务回滚。

## .61 结构准备记录

2026-11-27 18:54（上海时间），核对 `ai_shop_ume` 的 139 张 `fnb_*` 表均为空。备份旧餐饮表与 `n_industry`，压缩包通过完整性检查。

- 备份目录 `/data0/mysql9/backups/food-kds-20261127T105425Z/`。
- `01-industry-kds.sql` 已在 .61 的 `n_industry` 执行，已核实六张表及五条厨显去重唯一键。
- 现场没有存量行需要导入。应用继续使用原数据源绑定，共享 `industry` 句柄尚未切换。

## 门店换绑检查

换绑时的餐饮历史检查与三个原写入 Mapper 共用 `foodTradeSqlSessionTemplate`，仍检查取消或软删除的历史和仅有导入防重记录的情况。仅更换连接归属，等待交易侧完成以下归并后再更换 SQL 表名。

| 原交易表 | .61 实际目标 | 切换前要保留的事实 |
| --- | --- | --- |
| `fnb_order_batch` | `n_trade.ord_sub_order` | 批次号、按门店防重的请求键、已进入餐饮但尚未接单的批次 |
| `fnb_channel_order_source` | `n_trade.chn_order` | 原渠道来源号、导入号、外部单号和批次绑定 |
| `fnb_channel_import_guard` | `n_trade.chn_order` | 只有准入、撤回或取消记录时也能查得，保留原文档摘要和导入请求唯一性 |

.61 现有两个目标表均无上述原业务键唯一索引。代码测试验证主库无餐饮表时，换绑检查会读取独立交易模板，并拒绝把其他 tenant 或门店的记录算入当前门店。另在本地 MySQL 断开旧库后验证相同行为。移植原查询契约的独立演练库可以查询，使用 .61 实际 `n_trade` 表结构的副本仍因缺少归并后的查询契约而失败。

同一环境直接调用厨显生产服务类，设备授予、语音领取、重复回执和事件重放均通过。完整餐饮启动校验采用当前实现时，交易库缺少 `fnb_flyway_history`，行业库缺少被旧校验要求的 `prd_goods`。后续须由各真实数据源验证其独立契约，再用两个独立本地连接池验证订单、库存和厨显等跨域流程。

## 门店交易库的批次与渠道准入

在隔离的 `n_trade` 副本执行 `02-trade-admission.sql`。它按 .61 旧表真实定义准备 `fnb_order_batch`、`fnb_channel_order_source` 和 `fnb_channel_import_guard`。三张表是餐饮提交、渠道补查与撤回所需的过程记录。该批保留尚未形成正式订单的独立记录，既有的 `ord_sub_order` 和 `chn_order` 继续承担正式订单及渠道订单职责。后续归并这些过程记录时，须保留前置状态、原请求快照和重放约束。

```sh
mysql --defaults-extra-file="$MYSQL_CNF" n_trade < deploy/ume/food-kds-cutover/02-trade-admission.sql
python3 deploy/ume/food-kds-cutover/reconcile.py apply --group trade-admission --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_trade
python3 deploy/ume/food-kds-cutover/reconcile.py verify --group trade-admission --config "$MYSQL_CNF" --source "$FOOD_SOURCE_DB" --target n_trade
```

本地使用实际结构，验证待接单批次、已登记渠道来源和仅有撤回凭证的导入记录。首次导入 3 条，重复执行新增 0 条。去掉导入唯一键或改动原状态都会导致校验失败。

这三张过程表已由现有 Trade Mapper 和交易事务管理器读写。上线绑定前还须迁完同一事务内的购物车、堂食会话、订单绑定及明细。旧 SQL 中横跨交易与行业的厨显和服务事件查询也须改用各域接口。当前这批 SQL 只在本地副本执行。

启动校验在独立交易连接检查这三张表的必需列和九条业务唯一键。主库中即使还有同名表，也不能代替交易库校验。完整的 v37 旧结构校验仍用于尚未迁移的部分。

本地 MySQL 的 FoodFirstTradeMapperDatabaseTest 使用正式 MyBatis 扫描和交易事务管理器，在关闭主库连接池后，验证三张表分别写入和查询，并验证三个状态更新在同一事务内回滚。

其余 25 张表的逐项建议见 [落点与退役路径](legacy-table-dispositions.md)，包含拟新增的物理表、归属其他服务的事实和每条退役条件。建议尚未部署。

## 全餐饮宿主切换预检 · 2026-11-27

[餐饮 Mapper 和数据库资源盘点](food-datasource-review.md)提供装配、SQL 方法及表到调用方的逐项反查。

- 线上只读一致性快照核对旧库 139 张 `fnb_*` 表，精确行数均为 0。按设计清单对照现场目录，87 张指向改名或归并的目标，24 张的所有候选目标均缺失，14 张无已选物理表，14 张有同名目标。合并、退役和原始字段兼容均须按各自业务契约验收。
- 本地打包通过，制品包含餐饮和商务模块。用现场 DDL 在本地 MySQL 9.7.4 重建关键表，测试用户无法进入旧库模拟 schema。生产 `FoodSchemaValidator` 指向交易库结构时报告 `missing fnb_flyway_history`，指向行业库结构时报告 `missing primary fact: prd_goods`。该探针覆盖宿主的首个数据库启动前置条件。
- 共享策略表 `n_industry.ind_store_policy` 现场唯一一行的行业标识为空。它尚不能作为已迁移餐饮策略使用。当前策略发布与日历、审计、回执、事件均有同事务依赖，应随对应业务事务迁移后再启用宿主。
