# TDD-打印模块迁移与受阻原因码列宽

状态：已实现（分支 `claude/adoring-sutherland-a41980`，未合入 v2；现场未执行）
关联需求：[PRD-发票开立与打印](../requirements/PRD-发票开立与打印.md)；原设计 [打印中心-完整方案与模块封装](./design/打印中心-完整方案与模块封装.md)「不能渲染的事实照样留存」；[v2 评审优化方案](./v2评审优化方案-2026-12-10.md) §1「建库只认模块 Flyway」
创建：2026-12-22 · 最后更新：2026-12-22

平台服务库 `prn_request.block_code` 是 32 位，代码会写最长 40 位的原因码，MySQL 严格模式下插入报错。本篇把它加宽到 64，并给打印表建模块自己的迁移序列 `db/print`。交付方式由用户 2026-12-22 定：打印统一用打印模块，建自己的 Flyway 序列，不出单独的手工脚本。

## 验收标准

- AC1：Given `db/print` 建出的库、严格模式 When 打印收到一张带 40 位原因码、不能渲染的退款小票 Then 打印请求入库，`status=BLOCKED`，`block_code` 是完整的原因码。
- AC2：Given 没有历史表的存量库、列宽 32、已有数据 When 跑 `db/print` Then 只记基线 V1、只执行 V2，列宽变 64，已有的行不变。
- AC3：Given 空库 When 跑 `db/print` Then 建出设计 DDL 里的 10 张 `prn_*` 表。
- AC4：Given 没有配置开关 When 应用启动 Then 不执行打印迁移。

不做：不改原因码的取值；不加宽其他错误码列（见 §1）；不连现场库。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1 | 不能渲染的事实照样留存 | `db/print/V2__print_request_block_code_width.sql` |
| AC2 | 存量库只加宽、不动数据 | 同上；`PrintSchemaConfig#migrate` 基线记 1 |
| AC3 | 建库只认模块 Flyway | `db/print/V1__print_design.sql` |
| AC4 | 应用账号没有建表权限，迁移不随启动执行 | `shop.print.flyway.enabled` 默认 `false` |

**孤立项**：没有。

## §1 现状与影响面

`block_code` 只有 `DefaultPrintFacade#generate` 写：固定的 `print.triggerNotEnabled`，以及生成过程中抛出的 `PrintFailure` 的码。小票事实自带的原因码也走后一条。超过 32 位的共 7 个，最长 40：

| 原因码 | 长度 | 来源 |
|---|---|---|
| `print.sourceRefundCompositionUnsupported` | 40 | 小票事实 |
| `print.originalTicketEvidenceRequired` | 36 | 打印模块 `DefaultPrintDocumentCompiler` |
| `print.sourcePaymentEvidenceMissing` | 34 | 小票事实 |
| `print.sourceCompositionUnsupported` | 34 | 小票事实 |
| `print.sourceRefundEvidenceMissing` | 33 | 小票事实 |
| `print.sourceAdjustmentUnsupported` | 33 | 小票事实 |
| `print.nonRenderingBindingRejected` | 33 | 打印模块 `DefaultPrintDocumentCompiler` |

旧主库迁移 V582 里这一列就是 64，32 是设计 DDL 写成的。

**同族错误码列（只核对，本篇不改）**：

| 列 | 宽度 | 会写的最长码 | 结论 |
|---|---|---|---|
| `prn_job.last_error_code` | 32 | `print.sourceControlRequiresReview`（33），`PrintJobCommandServiceImpl#applyControl`，来源单据被取消或暂停而任务未结束时写 | **超长，待处理**；读代码得出，没有在 MySQL 上复现 |
| `prn_request.last_error_code` | 32 | `SIMULATION_EXECUTION_FAILED`（27） | 够 |
| `file_export.last_error_code` | 32 | 导出路径上最长 29 | 够 |
| `prn_attempt.last_error_code`、`response_code` | 32 | 没有代码写 | — |
| `prn_printer.health_reason`、`blocked_reason`，`prn_attempt.process_error`，`prn_device_log.reason_code` | 64 | 都不超过 32 | 够 |

- 会被改到的：`prn_request` 一列的宽度；`print-core` 多两个 Flyway 依赖（应用里本来就有）。
- 明确不受影响的：打印的业务代码、接口、实体（实体不带列宽）；平台主序列 `db/migration`；发票序列 `db/invoice`。

## §2 方案

### 契约变更

- 库表：`n_service` 新增序列 `db/print`，历史表 `prn_flyway_history`。V1 = 2026-12-22 的设计 DDL 里 10 张 `prn_*` 表，去掉表级 `COLLATE`（方言闸门的要求；`utf8mb4` 的默认就是设计写的那个，建出来的表相同）；V2 把 `prn_request.block_code` 由 `varchar(32)` 改为 `varchar(64)`。**带 DDL**。共用导出表 `file_export` 不归打印，不在序列里。
- 配置项：`shop.print.flyway.enabled`（默认 `false`）、`shop.print.flyway.locations`（默认 `classpath:db/print`）。迁移跑在打印数据源上，没有单独绑定时就是主库。
- 端点、权限码、i18n：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/print/print-core/src/main/resources/db/print/V1__print_design.sql`、`V2__print_request_block_code_width.sql` | 基线与加宽 |
| 新增 | `backend/print/print-core/.../printing/config/PrintSchemaConfig.java` | 装配，写法同 `TradeSchemaConfig`；放在打印模块里，不放 `shop-app` |
| 修改 | `backend/print/print-core/pom.xml` | `flyway-core`、`flyway-mysql`；测试用 MySQL 驱动 |
| 新增 | `backend/print/print-core/.../printing/config/PrintSchemaMysqlTest.java` | AC1–AC4 |
| 修改 | `docs/technical/design/schema/ddl/12-n_service.sql`、`数据库设计/字段/12-平台服务库.md` | 设计 DDL 与字段文档（字段文档这个库没有生成器，手工改） |
| 修改 | `docs/technical/design/schema/ddl/flyway-map.json`、`flyway-drift-allowlist.tsv` | 登记序列；删掉 10 条「设计独有表 prn_*」 |
| 重出 | `print-acceptance-schema.sql`、`schema-test.sql`、`schema-mysql-test.sql`、`docs/technical/README.md` | 各自的生成器 |

### 现场执行

应用账号没有改表权限，V2 要由有建表权限的账号在 `n_service` 上执行；**V1 不要在存量库执行**，表已经在了。只加宽，新旧包都能用，换包前后执行都行。

1. 执行前只读核对：`prn_request.block_code` 的实际宽度（没有核过）、`prn_request` 行数、有没有长事务。已经是 64 就不用执行。
2. 会话里先设 `lock_wait_timeout=10`，再执行 V2。`utf8mb4` 下 32 改 64 不能原地修改（本机 9.7.4 实测 `ALGORITHM=INPLACE` 报 1846），会整表复制，期间可读、挡写。
3. 手工执行不会留下 `prn_flyway_history`。以后打开 `shop.print.flyway.enabled` 之前，基线要记到已经执行过的最大版本号。
4. 回退：不需要。已有超过 32 位的码之后不能再改回 32。

## §5 对账三 · 实现 → 需求（测试）

本机临时 MySQL 9.7.4，默认严格模式，每个测试建随机名字的库，跑完删掉。都在 `PrintSchemaMysqlTest`。

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1 | `aBlockedRequestKeepsTheLongestBlockCode` | 加 V2 之前失败：`Data too long for column 'block_code' at row 1`；之后通过 |
| AC2 | `anExistingDatabaseIsBaselinedAndOnlyWidened` | 通过 |
| AC3 | `anEmptyDatabaseIsBuiltFromV1` | 通过；另外手工比对过，10 张表的 `SHOW CREATE TABLE` 与设计 DDL 逐张相同 |
| AC4 | `theSwitchIsOffUnlessTurnedOn` | 通过 |

`Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`

同时跑过的相关测试，全部通过：`print-core` 其余 17、`PrintDatabaseAcceptanceTest` 17、`PrintOrderSoftwareFlowTest` 5、`RetailTicketPrintFlowTest` 6、`PaymentInvoicePrintEndToEndTest` 2（跳过 1）、`SchemaDriftTest` 7、`SchemaParityTest` 1、`ModuleTxManagerConventionTest` 2。

没有做的验证：没有连任何现场库；没有跑全量测试；没有打开 `shop.print.flyway.enabled` 启动完整应用（开关的两种取值由 AC4 的测试直接调用装配方法核对）。

## §6 对账二 · 设计 → 实现

改动的文件与 §2 一致。

| 闸门 | 结果 |
|---|---|
| `check-generated-docs.mjs --check` | 绿 |
| `check-ddl-vs-flyway.py --check --lib n_service` | 绿，差异由 52 处减到 42 处 |
| `sync-print-test-schema`、`gen-mysql-test-schema`、`gen-print-entities`、`gen-target-ddl`、`gen-ui-catalog` 的 `--check` | 绿 |
| `check-sql-portability.mjs --check` | 红，29 个文件，输出与改动前逐字相同 |
| `ArchitectureTest` | 35 条里 2 条红（`implsMustLiveInDedicatedPackage`、`serviceMustBeInterface`），点名的是 `StoreOrderCollection*`、`StoreOrderOpenCollections`、`OnlinePaymentService`，与本次改动无关 |
| `MapperSmokeTest` | 2 条里 1 条红，点名 3 个 Mapper：打印的 `DeviceLogMapper`（H2 测试库从来没有 `prn_device_log`，`print-test-schema.json` 没列它）和两个 `topicMappers`；改动前的建表脚本里同样没有 |
| `packages/shared` 的 `doc-standard.test.ts` | 8 条里 4 条红，没有点名本篇；与 `TDD-小票原因码列宽` 记录的改动前 4 条同数 |
