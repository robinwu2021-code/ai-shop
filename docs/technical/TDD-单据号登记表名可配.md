# TDD-单据号登记表名可配：n_base 用 sys_document_number，旧库继续用 core_document_number

> 状态：已实现（2026-12-03）· 档位：1（新增配置项 `shop.numbering.register-table`）
> 依据：[基础功能域 · 81 问题分析与方案](基础功能域清单/50-81问题分析与方案.md) §2（A，方案①）；用户 2026-12-03「按这个顺序修」（商品訂單域转达）。
> 订单已不再登记（2026-12-25，[ADR-074](ADR/ADR-074-订单号由CosId发且不再登记.md)）；换号第 3 步起售后等也不再登记，本配置新包不再读取，只有回退旧包时还用。
> 上游：[TDD-业务编码统一生成](TDD-业务编码统一生成.md)（单据号登记表的由来）。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 不配 `shop.numbering.register-table`（或配空），When 发号登记，Then 仍写 `core_document_number`，行为与改动前一致（166、测试库不受影响） | `JdbcDocumentNumberRepository(owner, manager)` 与三参构造的默认值 |
| AC2 | Given 配成 `sys_document_number`，When 登记 / 按来源查 / 按单号反查，Then 都走 `sys_document_number`；同一来源重试拿回原号、不插第二行；旧名表一行不写 | `JdbcDocumentNumberRepository` 的 SQL 改用实例表名 |
| AC3 | Given 配成白名单以外的值，When 装配，Then 构造即失败（拒绝启动），不会拼进 SQL | 构造参数校验 |

## §1 设计

- 两张表列与唯一键相同（n_base 实库 12-03 核对：`uk_document_number_value(document_no)`、`uk_document_number_source(五列来源)` 为唯一键），只差名字，所以只换表名，不改 SQL 形状。
- 表名拼进 SQL 字符串，**只认白名单** `{core_document_number, sys_document_number}`；配置错误在启动时暴露，而不是在业务事务写登记时。
- CORE、PAY、会员营销三个归属共用一个键：V706 起两种归属共用一对表。
- 发号游标 `sys_sequence` 表名不变；它在 n_base 缺 `seq_name` 唯一键的问题由库上脚本处理（[11-sequence-key-and-shedlock.sql](../../deploy/ume/n-base-four-domains/11-sequence-key-and-shedlock.sql)），不在本 TDD。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `backend/shop-store-mybatis/.../numbering/store/JdbcDocumentNumberRepository.java` | 登记表名改为实例字段；新增三参构造与白名单校验；两参构造默认旧名 |
| `backend/shop-core/.../numbering/core/CoreDocumentNumberConfiguration.java` | 读 `shop.numbering.register-table`，默认 `core_document_number` |
| `backend/pay/pay-domain/.../pay/numbering/PayDocumentNumberConfiguration.java` | 支付与会员营销两个仓储同样读该键 |
| `backend/shop-store-mybatis/src/test/.../numbering/store/DocumentNumberStoreTest.java` | AC1–AC3 三个用例 |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `DocumentNumberStoreTest#registerTableDefaultsToTheLegacyName`（另有原 8 个用例全走默认旧名） | 通过 |
| AC2 | `DocumentNumberStoreTest#designRegisterTableCarriesBindFindAndResolve` | 通过 |
| AC3 | `DocumentNumberStoreTest#unknownRegisterTableIsRejected` | 通过 |

## §6 实现记录

```
 pay/pay-domain/.../PayDocumentNumberConfiguration.java              | 10 +++++---
 shop-core/.../CoreDocumentNumberConfiguration.java                  |  5 ++--
 shop-store-mybatis/.../JdbcDocumentNumberRepository.java            | 28 +++++++++++++++-----
 shop-store-mybatis/src/test/.../DocumentNumberStoreTest.java        | 30 ++++++++++++++++++++++
```

测试（2026-12-03）：

```
DocumentNumberStoreTest            tests=11, failures=0, errors=0
DocumentNumberCoordinatorTest      tests=4,  failures=0, errors=0
pay-domain *Number*（7 个类）       tests=19, failures=0, errors=0
ArchitectureTest                   tests=27, failures=0, errors=0
```

`StoreOrderMysqlTest` 本机缺模板库（`STORE_ORDER_MYSQL_TEMPLATE`），按设计跳过（上下文加载时以 assumption 报出），与本改动无关。

**偏差说明**：计划只写了 CORE 与 PAY 两个装配点，实现时发现 `PayDocumentNumberConfiguration` 里还有会员营销的仓储（`memberMarketingDocumentNumbers`）复用同一工厂方法，一并读该键。

## 部署

1. **先**在 .61 执行 `11-sequence-key-and-shedlock.sql`（要用户批准）：否则改完表名，最迟当天重启就会因 `sys_sequence` 同名两行再次失败。
2. 81 env 加 `SHOP_NUMBERING_REGISTER_TABLE=sys_document_number`，部署含本改动的版本。
3. 81 的支付组（`payTxManager`）与会员营销组若连的不是 n_base，那个库里也得有 `sys_document_number`；部署前核对它们指向的库，否则先只在指向 n_base 的环境配这个键。
4. 166 不配（主库是旧库，仍是 `core_document_number`）；166 切到 n_base 时再配。
5. 复测：建单 → 重启 → 再建单，确认第二段号能领到。
