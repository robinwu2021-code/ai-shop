# TDD-小票原因码列宽

状态：已实现（分支 `claude/happy-euclid-019e32`，未合入 v2；现场未执行）
关联需求：[PRD-发票开立与打印](../requirements/PRD-发票开立与打印.md)；原设计 [打印中心-完整方案与模块封装](./design/打印中心-完整方案与模块封装.md)「不能渲染的事实照样留存」
创建：2026-12-22 · 最后更新：2026-12-22

门店交易库 `biz_print_fact.block_code` 是 32 位，代码会写最长 40 位的原因码。MySQL 严格模式下插入报错。本篇把它加宽到 64，和旧迁移 V583、V589 一致。

## 验收标准

- AC1：Given 模块迁移 `db/n_trade` 建出的库、严格模式 When 冻结一张「退款金额与商品行对不上」的退款小票 Then 事实入库，`printability=BLOCKED`，`block_code` 是完整的 40 位原因码。
- AC2：Given 只记基线的存量库、列宽 32、已有数据 When 跑模块迁移 Then 列宽变 64，已有的行不变。

不做：不改原因码的取值；不改平台服务库 `prn_request.block_code`（见 §1「同一批码还会写到哪」）；不连现场库。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1 | 不能渲染的事实照样留存 | `db/n_trade/V9__print_fact_block_code_width.sql` |
| AC2 | 存量库只加宽、不动数据 | 同上，`MODIFY COLUMN` |

**孤立项**：没有。

## §1 现状与影响面

写这一列的只有三处，都取诊断列表的第一条：`BusinessPrintFactServiceImpl#save`，`OrderPrintFactRecorder` 的付款小票、收银与拣货等小票两处。能写进去的码共 14 个，超过 32 位的 5 个：

| 原因码 | 长度 | 什么时候写 |
|---|---|---|
| `print.sourceRefundCompositionUnsupported` | 40 | 售后退款：实退金额与退款行合计不一致 |
| `print.sourcePaymentEvidenceMissing` | 34 | 付款、收银小票：没有收款凭据 |
| `print.sourceCompositionUnsupported` | 34 | 付款小票：商品 − 优惠 + 运费 ≠ 实付 |
| `print.sourceRefundEvidenceMissing` | 33 | 退款小票：缺原收款号、渠道、原因等 |
| `print.sourceAdjustmentUnsupported` | 33 | 付款小票：有称重差额 |

其余 9 个（`sourceStoreMissing`、`sourceLinesInvalid`、`sourceMoneyMissing`、`sourceCurrencyMissing`、`sourceTimeMissing`、`sourceLineIncomplete`、`sourceGoodsMismatch`、`sourceRecipientMissing`、`sourceRefundLineMissing`）都不超过 29 位。

**后果**：付款小票、售后退款小票与业务在同一个交易事务里写，插入报错会让付款确认或退款一起回滚；门店退款小票由消费者写，表现为消费一直失败。

**同一批码还会写到哪**：平台服务库 `prn_request.block_code`（设计 DDL `12-n_service.sql`）也是 32 位，**会被同样的码写到**。`DefaultPrintFacade` 遇到不能渲染的事实时，把事实的 `blockCode` 原样抛成 `PrintFailure`，再写进打印请求；它自己的 `print.originalTicketEvidenceRequired`（36 位）、`print.nonRenderingBindingRejected`（33 位）也超长。本篇加宽后，付款和退款不再受影响，但这类小票的打印请求仍会写不进去，要另行加宽。`n_service` 的打印表目前没有模块迁移，要先定用什么方式交付，所以不并进本篇。

- 会被改到的：`biz_print_fact` 一列的宽度。
- 明确不受影响的：Java 主源码、接口、实体（实体不带列宽）。

## §2 方案

### 契约变更

- 库表：`n_trade` 新增 **V9**，`biz_print_fact.block_code` 由 `varchar(32)` 改为 `varchar(64)`。**带 DDL**。2026-12-22 查过本地全部分支与远端 v2、main，最大都是 V8；合并时 V9 若被占用，顺延改号。
- 端点、权限码、i18n、配置项：无。

`utf8mb4` 下 64 位是 256 字节，长度前缀从 1 字节变 2 字节，MySQL 不支持原地修改（本机 9.7.4 实测 `ALGORITHM=INPLACE` 报 1846），会整表复制，期间挡写。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-core/src/main/resources/db/n_trade/V9__print_fact_block_code_width.sql` | 加宽 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/config/PrintFactBlockCodeMysqlTest.java` | AC1 |
| 修改 | `backend/shop-app/src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java` | 迁移条数加一；AC2 |
| 修改 | `docs/technical/design/schema/ddl/05-n_trade.sql`、`retail-ddl/print-fact-tables.sql` | 设计 DDL 与它的来源 |
| 修改 | `backend-plugins/shop-industry-beauty/beauty-core/src/test/resources/db/n_trade/V1__trade_design.sql` | 设计 DDL 的测试副本，手工同步 |
| 重出 | `ddl-target/05-n_trade.sql`、字段文档 05、`schema-trade-design-mysql-test.sql`、`schema-test.sql`、`schema-mysql-test.sql`、`print-acceptance-schema.sql`、`docs/technical/README.md` | 各自的生成器 |

### 现场执行

应用账号没有改表权限，V9 要由有建表权限的账号执行，先执行再换包或后执行都行（只加宽，新旧包都能用）。

1. 执行前只读核对：`biz_print_fact.block_code` 的实际宽度（没有核过）、`biz_print_fact` 行数、有没有长事务。已经是 64 就不用执行。
2. 会话里先设 `lock_wait_timeout=10`，再执行 V9。整表复制，表大时挑业务低峰。
3. `.61` 的 `n_trade_full` 没有 `ord_flyway_history`，是手工执行的。以后打开 `shop.trade.flyway.enabled` 之前，基线要记到已经执行过的最大版本号。
4. 回退：不需要。已有超过 32 位的码之后不能再改回 32。

## §5 对账三 · 实现 → 需求（测试）

本机临时 MySQL 9.7.4，默认严格模式，每个测试建随机名字的库，跑完删掉。

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1 | `PrintFactBlockCodeMysqlTest#aRefundThatCannotBeRenderedIsStillFrozenWithTheLongestBlockCode` | 加 V9 之前失败：`Data too long for column 'block_code' at row 1`；之后通过 |
| AC2 | `TradeSchemaMysqlTest#emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined` | 通过 |

同时跑过的相关测试，全部通过：`BusinessPrintFactServiceTest` 9、`OrderPrintFactRecorderTest` 4、`PrintDatabaseAcceptanceTest` 17、`PrintOrderSoftwareFlowTest` 5、`RetailTicketPrintFlowTest` 6、`PrintSnapshotJsonMysqlTest` 1、`SchemaDriftTest` 7、`CashShiftMysqlTest` 8、`PosHoldSchemaMysqlTest` 1。

没有做的验证：没有连任何现场库；没有跑全量测试；美业插件的测试没有跑（只改了它的建表副本里这一列的宽度）。

## §6 对账二 · 设计 → 实现

改动的文件与 §2 一致。

| 闸门 | 结果 |
|---|---|
| `check-generated-docs.mjs --check` | 绿，29 个生成器 |
| `gen-trade-design-test-schema`、`gen-trade-entities`、`gen-mysql-test-schema`、`sync-print-test-schema`、`gen-target-ddl`、`gen-general-retail-inventory` 的 `--check`，`check-v2-docs.mjs` | 绿 |
| `check-sql-portability.mjs --check` | 红，29 个文件，改动前相同，名单里没有 V9 |
| `check-ddl-vs-flyway.py --check --lib n_trade` | 红，5 处未登记（挂单表与班次四张表），改动前相同 |
| `packages/shared` 的 `doc-standard.test.ts` | 8 条里 4 条红，改动前是同样 4 条 |
