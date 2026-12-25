# TDD：号码生成换 CosId，并清理旧发号代码与表

> 状态：**第 1 步已实现并合入 v2，未部署**（2026-12-25）；**第 2 步已实现并合入 v2，未部署**（2026-12-25，见 §13 与 [ADR-074](ADR/ADR-074-订单号由CosId发且不再登记.md)）；**第 3 步已实现并合入 v2，未部署**（2026-12-25，见 §14 与[需求清单](./design/号码生成-需求清单与业务规则.md)）；第 4、5 步待确认。正式库没有动，**部署 v2 之前必须先跑 30 号脚本**。第 1 步见 §12。；**第二批号（收款记录、团购单）已实现，未合入 v2**（2026-12-25，见 §15）
> 前置：[号码生成：场景、需求与方案对比](./design/号码生成-场景需求与方案对比.md)

## 0. 结论

1. **引擎换成 CosId 5.1.3，只引 `cosid-core` 和 `cosid-store-jdbc`。** 两个包都不依赖 Spring，所以换发号与升级 Spring Boot 可以分开做、分开上线。
2. **新建一张计数表 `sys_number_range`**，从 `sys_sequence` 搬入现有计数，并留 10 万个号的间隔，新旧版本并存或回滚时不会重号。
3. **封装沿用现有接口 `SequenceNumbers`。** 已经用它的 4 处（终端收款、终端退款、店长授权、Pocket 离线号段）一行不改。
4. **真正能省代码的是去掉「单据号登记表」。** 一条记录只留一个号，登记表和围绕它的预留、绑定、回填就都不需要了。主代码可删 16 个类、853 行（其中 2 个类现在就没人用），另改 25 个调用文件。
5. 号码格式不变：前缀 + yyMMdd + 6 位，长度固定。**保留回绕，不按月重置**，理由见 2.7。旧号照常可查。
6. **Spring Boot 直接升到 4.2.1**，另立任务，见 §10。
7. **更正（第 3 步）**：登记类暂时还删不掉 shop-base、shop-store-mybatis 里的部分，因为 NearPay 编译时要用，见 §14.3。上面 853 行是全部删完的数字。

## 1. 需求与验收

| AC | 内容 |
|---|---|
| AC1 | OD、OS、TPA、TRA、MGA 与离线前缀的格式、长度不变 |
| AC2 | 计数搬到新表后接着发，切换、新旧并存和回滚都不重号 |
| AC3 | 多实例、重启、业务事务回滚后都不重号；允许跳号 |
| AC4 | 计数满 999,999 后回到 000001 |
| AC5 | Pocket 领号段接口的入参、返回不变，号段与在线号不重叠 |
| AC6 | 旧订单、旧售后单、旧活动仍能按原业务键查询 |
| AC7 | 业务事务内取号不依赖业务事务的提交或回滚 |
| AC8 | 主代码不再引用单据号登记表 |

不在范围：BizKey 随机号、排队号、核销码、发票字轨、门店代码规则、员工编号、库存 `InvKeys`。门店代码的规则不变，但第 3 步起也由统一工具发。

## 2. 设计

### 2.1 为什么选 5.1.3

- 5.x 是主线，4.x 只是维护分支；项目本来就要往新版本走，先上 4.x 以后还要再迁一次。
- 预取按时间算（默认提前约 1 秒的用量），时区必须显式指定，没有全局单例。
- 代价是要新表：5.x 的计数表列固定，不能沿用 `sys_sequence`。用户已同意改表。

### 2.2 结构

```text
业务代码 ──► SequenceNumbers（shop-base，接口，已有）
                 │
                 └─ CosIdSequences（shop-store-mybatis，新增，约 80 行）
                      ├─ 前缀校验：NumberPrefixRegistry（已有）
                      ├─ 格式与回绕：DocumentNumberFormatter（精简）
                      ├─ 在线取号：CosId SegmentGenerator，每前缀一个，后台预取
                      └─ 离线领段：CosId RangeStore.reserve(key, size, 1)
                               │
                               └─ n_base.sys_number_range（新建）
```

CosId 的类型只出现在 `CosIdSequences` 里，加一条架构测试守住。

新表（列由 CosId 决定，表名可配）：

```sql
CREATE TABLE sys_number_range (
  range_key  VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL PRIMARY KEY COMMENT '计数键',
  next_value BIGINT  NOT NULL COMMENT '下一个要发的值',
  sealed     BOOLEAN NOT NULL DEFAULT FALSE COMMENT '是否封存'
) ENGINE=InnoDB COMMENT='发号计数';
```

它没有本项目的公共列，是字段规范的例外，要在清单里注明。CosId 自带的 `cosid_slot`、`cosid_namespace` 只服务雪花算法，不建；试跑确认只有 `sys_number_range` 一张表也能正常发号。

### 2.3 封装层

接口只加一个方法，给门店代码用：

```java
/** 按名字领一个计数器原值；不加前缀和日期 */
long nextValue(String name);
```

实现示意（实际代码见 `CosIdSequences.java`）：

```java
public final class CosIdSequences implements SequenceNumbers, AutoCloseable {
    private final RangeStore store;                        // new JdbcStore(自己的连接池, JdbcDialects.MYSQL, 表名, 3 秒).ranges()
    private final Map<String, SegmentGenerator> generators = new ConcurrentHashMap<>();

    public String next(String prefix, Predicate<String> taken) {
        var entry = sequenced(prefix);
        for (int i = 0; i < 3; i++) {
            long raw = generators.computeIfAbsent(prefix, k -> generator(k, entry.step())).generate();
            String no = DocumentNumberFormatter.formatSeq6(prefix, LocalDate.now(clock), raw);
            if (taken == null || !taken.test(no)) return no;
        }
        throw new IllegalStateException("号码连续 3 次撞号：" + prefix);
    }

    public Range allocate(String prefix, int size) {
        var r = store.reserve("shop/" + prefix, size, 1);  // [start, end)，end 不含
        // 换算成 6 位显示值，沿用现在「不跨回绕点」的截断
    }

    public long nextValue(String name) { return store.reserve("shop/" + name, 1, 1).start(); }
}
```

必须留在封装里的点：

| 点 | 原因 |
|---|---|
| 6 位回绕 | CosId 明确不回绕；它的 6 位编码遇到 1,000,000 会直接抛错。所以只用它的 `long` 值，显示仍用现有的 `(n-1) % 999999 + 1` |
| 日期段 | CosId 不允许「按月计数、显示到日」，日期由我们自己拼 |
| 游标含义 | 旧表 `next_value` 是「已领到的最大值」，新表是「下一个要发的值」，搬数时要加 1 |

### 2.4 一条记录只留一个号

现在部分单据有两个号：内部业务键（随机）和给人看的单据号（登记在 `sys_document_number`，每次查询再补）。改成业务键就是给人看的号。

| 单据 | 现在 | 改成 | 接口的 `documentNo` |
|---|---|---|---|
| 主单、子单 | 新单的业务键已经是 OD / OS，登记表里是自己对自己 | 直接 `next("OD")` / `next("OS")` | 等于订单号 |
| 售后单 | `AS` 随机键 + `AS` 单据号 | `next("AS")` 作业务键 | 等于售后单号 |
| 开票申请 | `INV` 随机键 + `IRQ` | `next("IRQ")` 作业务键 | 等于申请号 |
| 活动 | `PT` / `FS` 随机键 + `PT` | `next("PT")` 作业务键 | 等于活动号 |
| 券模板 | `PC` 随机键 + `PC` | `next("PC")` 作业务键 | 等于模板号 |
| 发放批次 | `PI` 随机键或请求摘要 + `PI` | 不变；摘要用于防重复提交，不能换成流水号 | 等于批次号 |
| 用户券 | `PU` 随机键 + `PUC` | 保持随机，不改流水号，避免可猜 | 等于券号 |
| 库存对齐批次 | `AL` + UUID + `IAL` | `next("IAL")` 作批次号 | 等于批次号 |
| 库存同步 | 请求键 + `ISY` | 不再发 `ISY` | 返回空；B 端页面有 `v-if`，自动不显示 |
| 连锁变更 | 只有 `BRC` | `next("BRC")` | 无此字段 |

`documentNo` 字段保留，三端不用同时发版。旧格式 `AS`、`PT`、`PC` 是 16–18 位，新号 14 位，不会撞。售后业务键与单据号合一后，注册表里「AS 待改 ASD」的计划也不再需要。

**旧数据：** 旧售后单、旧活动等以后显示原业务键，不再显示登记过的单据号。没有功能按单据号反查（`resolve` 无调用方），所以只影响显示。

### 2.5 事务与连接

- CosId 的 JDBC 存储用自己的连接提交，不参加业务事务，所以订单可以在事务里直接取号，不必事先预留。
- **给 CosId 单独一个小连接池（2 个连接），不与业务共用。** 试跑证明：业务池 5 个连接全被事务占住、又是启动后第一次取号时，共用连接池 5 笔只成功 1 笔，其余 3 秒后超时；单独的池 5 笔全部成功。现有实现在同样条件下也有 1 笔超时，即上一份文档的 P1，**已复现**。
- 预取由后台线程做，平时取号不碰数据库；只有突发把号段用光才等待。
- 要传入普通数据源。CosId 5 会拒绝 Spring 的事务代理数据源（已验证）。
- 分库部署时交易库与 `n_base` 是两个连接池，互等的风险比上一份文档写的低；同库部署与测试环境仍要做压满连接池的测试。

### 2.6 当日统计行

现在每次领段都多写一行 `cnt:<前缀>:<日期>`，只为每日 80 万个的告警。实际每天不到 9,999 笔，建议去掉。

### 2.7 回绕还是按月重置

目的都是让字段长度固定。两种都是 6 位，但效果不同：

| | 回绕（建议） | 按月重置 |
|---|---|---|
| 号码长度 | 固定 | 固定 |
| 每前缀容量 | **每天** 999,999 | **每月** 999,999 |
| 用满之后 | 自动回到 000001 | CosId 抛错，发不出号；或者加一位 |
| Pocket 离线号段 | 不受影响 | **会重号，要改 Pocket** |
| 看号能否推出单量 | 较难 | 能看出本月累计单量 |
| 计数表 | 每前缀 1 行 | 每前缀每月 1 行，要定期清 |
| 实现 | 一行取余 | CosId 自带周期号段，另要处理月末跨日 |

按月重置重号的例子：Pocket 12 月领了号段 500–600，没用完，本机也没有失效时间。1 月 5 日离线开单用 500，得到 `L270105000500`；而 1 月计数已从 1 重新开始，另一台设备同一天也可能领到 500，得到同一个号。

回绕不会：只有同一前缀一天内发满 999,999 个才会重复，实际每天不到 9,999 个。旧号因为日期不同，也不会撞。

只有想把号码再缩短时按月才有好处（日期改成 yyMM，14 位变 12 位），但号码上就看不出哪一天。现在多数字段是 `varchar(32)`，不需要。

## 3. 替换清单

### 3.1 新增与改写

| 文件 | 动作 |
|---|---|
| `backend/pom.xml`、`shop-store-mybatis/pom.xml` | 加 `cosid-core`、`cosid-store-jdbc` 5.1.3（版本只写在父 pom） |
| `numbering/store/CosIdSequences.java` | 新增 |
| 新迁移 + `n_base` 执行脚本 | 建 `sys_number_range`，搬入计数 |
| `numbering/SequenceNumbers.java` | 加 `nextValue`（第 3 步改为按 `BizNumber` 取号，`nextValue` 已去掉） |
| `numbering/DocumentNumberFormatter.java` | 只留 `formatSeq6`、`display`、`SEQ6_MAX` |
| `numbering/core/CoreDocumentNumberConfiguration.java` | 只装配 `CosIdSequences`；去掉 `shop.numbering.register-table`、`segment-size` |
| `numbering/prefix-registry.tsv` | AS、IRQ、PT、PC、IAL、BRC 改 SEQ6；ISY、PUC 及无人发号的前缀改 RESERVED；订正 IVD、IVT、IVR 的说明；**与 NearPay、Pocket 同步** |
| `StoreLoginCodeAllocator` | `claimSegment` 改 `nextValue` |

### 3.2 调用方（25 个文件，约 100 处）

| 组 | 文件（处数） | 改法 |
|---|---|---|
| 建单 | `OrderServiceImpl`(4)、`IndustryOrderServiceImpl`(5)、`IndustryChannelOrderStore`(5)、`StoreOrderServiceImpl`(3) | `takeReserved` 改 `next`；删 `bindReserved` |
| 售后、开票 | `AfterSaleServiceImpl`(27)、`InvoiceRequestServiceImpl`(7)、`GroupOrderPortImpl`(1)、`PeriodOrderPortImpl`(1) | 业务键直接取号；去掉预留、绑定、回填 |
| 营销 | `ActivityServiceImpl`(6)、`ActivityVersionServiceImpl`(4)、`PlatformActivityServiceImpl`(5)、`FissionServiceImpl`(4)、`CouponTemplateServiceImpl`(4)、`TimesCardTemplateServiceImpl`(3)、`CouponGrantServiceImpl`(7)、`CouponWalletServiceImpl`(2)、`CouponUsageServiceImpl`(1)、`OpsCouponServiceImpl`(2)、`OpsCouponIssueServiceImpl`(1)、`OpsPromotionServiceImpl`(2) | 同上 |
| 连锁 | `ChainServiceImpl`(2)、`ChainDefaultServiceImpl`(2)、`ChainFranchiseServiceImpl`(2) | `bind` 改 `next("BRC")` |
| 库存 | `StockAlignmentService`(3)、`StockReconcileService`(4) | 见 2.4 |

三处容易改错：

- `transaction(...)` 除了预留号码还负责开事务，去掉预留后**事务必须留下**。
- `OrderCreationNumberReservations` 还固定了购物车选中的商品，并按参数里的买家取。`selectedCartItems()` 的后备写法取当前登录人，代客下单会取错人，删切面前要改成显式传买家。
- `ActivityVersionServiceImpl`、`FissionServiceImpl` 对已有活动不能重新取号。

## 4. 清理清单

### 4.1 代码：随替换删除

> 前两行要等 NearPay 换完（第 5 步）才能删，见 §14.3。

| 模块 | 类 | 行数 |
|---|---|---|
| shop-base | `DocumentNumberGenerator`、`DocumentNumberService`、`DocumentOwner`、`DocumentSource`、`DocumentType`、`ReservedDocumentNumber` | 97 |
| shop-store-mybatis | `JdbcDocumentNumberRepository`、`DocumentNumberCoordinator`、`SegmentDocumentNumberGenerator`、`PrefixSequences`、`DocumentNumberProperties` | 387 |
| shop-core | `CoreMarketingDocumentNumbers`、`OrderDocumentNumbers`、`OrderCreationNumberReservations` | 246 |
| shop-core，**现在就是死代码** | `OrderNoGenerator`、`SeqSegmentSource` | 123 |

前 14 个类合计 730 行，加死代码 2 个类共 853 行。另删 7 个实体里不落库的 `documentNo` 字段，以及对应测试。

- **不能删 `DeferredCoreActions`**：虽然在 `trade/numbering` 包里，管的是提交后动作，与发号无关。
- `DocumentType` 36 个值里有 25 个 ai-shop 主代码没有引用，但 NearPay 还在用其中 17 个，见 §6。

### 4.2 代码：可选

| 内容 | 说明 |
|---|---|
| 未接线的下单草稿：`CreateOrderHandler`、`OrderNoGen`、`OrderPersister`、`OrderSplitter`、`OrderDraftFactory`、`PaymentDraftFactory`、`OrderWriteStore`、`CartLine`、`OrderGroup`、`OrderDraft`、`PaymentDraft` | 11 个类，主代码无入口；`StoreOrderWriteGateTest` 有它的白名单。同目录其余文件在用，不能整目录删 |
| `BizKey` 中 ai-shop 与 NearPay 的 Java 代码都没引用的 23 个常量 | 如 `CAMPAIGN`、`PAYOUT`、`SETTLE_BATCH`。删掉后 CM、PO、STB、PY、WD 的撞名随之消失；前缀留在注册表标 RESERVED |

### 4.3 数据库

| 表 / 行 | 在哪 | 处理 | 前提 |
|---|---|---|---|
| `pay_document_sequence`、`pay_document_number` | 旧全量库与测试库；正式清单里的 `n_pay` 已删 | 新增迁移 `DROP TABLE IF EXISTS` | V706 已合并，代码不再读写 |
| `sys_document_number`（旧名 `core_document_number`） | `n_base` / 旧全量库 | 先改名归档，观察一个版本后再删 | 新包稳定 |
| `sys_sequence` 里 ai-shop 的行（`doc:*`、`cnt:*`、`ord_main`、`store_login_code`） | `n_base` | 删 | 计数已搬到新表，旧包不会再回滚 |
| `nf_bak_sys_sequence_20261203` | `n_base` | 删 | 确认不再用于回退 |
| `sys_sequence` 的 `PAY_ORDER_NO`、`PLATFORM_MERCHANT:*` 行和触发器 `protect_pay_global_sequence` | `n_base` | **先不动**；NearPay 确认不用后，整张 `sys_sequence` 可以删 | NearPay 确认 |

**保留**：`ivc_number_range`（法定字轨）；`ord_points_source_counter`（积分事件顺序，代码在用）；`mkt_counter_campaign_fence`（并发锁，不是发号）。

历史迁移 V399、V542、V706 不改，只新增迁移；测试结构由 `gen-test-schema.py` 重新生成。正式库的 Flyway 没有启用，要另出执行脚本，先备份，逐条经用户批准。

### 4.4 文档与守卫

ADR-035 标为已取代，新写一篇 ADR；更新 ADR-033、`TDD-单据号登记表名可配`、`TDD-订单号序列化`；改 `CommonTableAccessTest`、`DesignTableNameTest`、`BizKeyConventionTest`、`ModuleTxManagerConventionTest`；去掉部署配置 `SHOP_NUMBERING_REGISTER_TABLE` 与 `site-check.sh` 的对应检查。

## 5. 执行顺序

| 步 | 内容 | 可独立上线 | 回滚 |
|---|---|---|---|
| 0 | 试跑，**已通过（2026-12-25）**，见 §11 | — | 不影响主代码 |
| 1 | **代码已完成，未部署**，见 §12。建表并搬计数（正式库单独批准），上线 `CosIdSequences` 换掉 `PrefixSequences`；删 2 个死代码类 | 是 | 换回旧包，靠 10 万间隔防重号 |
| 2 | 主单、子单直接取号，删订单侧的预留与登记 | 是 | 换回旧包；这期间新单没有登记行，旧包里 `documentNo` 会显示为空 |
| 3 | **代码已完成，未部署**，见 §14。售后、开票、营销、连锁、库存、门店代码切换，删 shop-core 里的登记类 | 是 | 同上 |
| 4 | 清理表和计数行 | 单独批准 | 用备份恢复 |
| 5 | NearPay 切换 | NearPay 仓库自己做 | 自己回滚 |

搬计数的脚本（示意）：

```sql
-- 单据号：旧值 + 1，再留 10 万间隔
INSERT INTO n_base.sys_number_range (range_key, next_value)
SELECT CONCAT('shop/', SUBSTRING(seq_name, 5)), next_value + 1 + 100000
FROM n_base.sys_sequence WHERE REGEXP_LIKE(seq_name, '^doc:[A-Z]{1,3}$', 'c');
-- 门店代码不留间隔，切换期间暂停开新店
INSERT INTO n_base.sys_number_range (range_key, next_value)
SELECT 'shop/store_login_code', next_value + 1 FROM n_base.sys_sequence WHERE seq_name = 'store_login_code';
```

**必须先搬数再上线新包**，否则计数从 1 开始，可能与当天已发的号重复；上线检查脚本要核对这几行存在。

旧单据号不用核对（用户 2026-12-25：不考虑旧的数据），见 §13.4。

## 6. NearPay 与 Pocket

- **ai-shop 现在就删登记类，NearPay 会编译失败。** 它的 `shop-base` 固定在 0.1.1，但 `shop-store-mybatis` 用的是 0.1.0-SNAPSHOT，会跟着变；7 个主代码文件用到这些类。所以先保留，等它切换后再删（2026-12-25 更正，原文写成「不会马上影响」）。
- NearPay 自己的 `SegmentAllocator`、`SegmentSequence`、`DocumentNumbers` 可用同样方法换，在它自己的库里建 `sys_number_range`。
- 待 NearPay 核实：`PayDocumentNumberConfiguration` 使用的公共仓储按 `seq_name / next_value` 读写，与 `n_pay_acquiring` 的列名对不上，可能已经不在用。
- Pocket 不用改。

## 7. 测试

| AC | 测试 |
|---|---|
| AC1、AC4 | 每个前缀的格式；计数器设到 999,998 后连续取 4 个 |
| AC2 | 旧实现发一批 → 搬数 → 新旧同时发 → 换回旧实现，全程无重复 |
| AC3、AC7 | MySQL 9 上两实例并发；业务事务回滚；关闭后重建 |
| AC5 | 离线领段与在线取号并发，区间不重叠 |
| AC6 | 旧格式订单、售后、活动的查询 |
| AC8 | 架构测试：主代码不出现登记表名；CosId 只被封装类引用 |

只跑相关测试类，不跑全量。

## 8. 决定

已定（2026-12-25 用户）：可以改表；可以升级 Spring Boot，并希望用较新的版本；号码保留 6 位回绕。

待确认：

1. 旧售后单、旧活动改显示原业务键（建议），还是保留登记表只读。
2. §4.2 的下单草稿与 23 个常量是否一起删。

## 9. 依据

- CosId：[号段与周期号段说明](https://github.com/Ahoo-Wang/CosId/blob/main/documentation/docs/en/guide/concepts/segment.md)、[JDBC 存储](https://github.com/Ahoo-Wang/CosId/blob/main/documentation/docs/en/guide/backends/jdbc.md)、[源码](https://github.com/Ahoo-Wang/CosId/tree/main/core/src/main/java/me/ahoo/cosid/segment)。
- Spring Boot：[4.1 说明](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.1-Release-Notes)、[4.2 说明](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes)、[支持期限](https://endoflife.date/spring-boot)。
- 本仓与 NearPay 的统计口径：2026-12-25 工作区主代码。
- 正式库没有连接；CosId 在 ai-shop 里的装配、数据库中断与 H2 的验证见 §12。

## 10. Spring Boot 升级（另立任务）

**目标 4.2.1。** 现在是 4.0.7，4.0 的开源支持 2026-12-31 结束；4.1 到 2027-07-31，4.2 到 2027-12-31。只升到 4.1，明年中又要再升。CosId 的 Spring starter 也要求 4.2.1，但本方案不用它，所以两件事没有先后依赖，**不要放在同一次上线**。

| 项 | 现状 | 要做的 |
|---|---|---|
| 公共 BOM | 版本写在 `neargo-bom` 2.0.0-SNAPSHOT，NearPay、inventory、platstore 等共用 | 发新版本号，各仓分别切换，**不要直接覆盖现有快照** |
| RabbitMQ | ai-shop、NearPay 各 1 个 pom 命中 | 4.2 把相关包改名；ai-shop 直接引 `spring-rabbit`，影响要编译确认 |
| MyBatis-Plus | 3.5.16 | 升 3.5.19；它按 Boot 4.1.0 构建，没有查到支持 4.2 的说明，**这是主要风险** |
| ShedLock | 6.9.0 | 升 7.x；官方写支持 Boot 4.x，没有单独列 4.2 |
| 测试工具 | ai-shop 1 个、NearPay 2 个文件用到将弃用的测试类 | 暂时可用，顺手替换 |
| Flyway、HikariCP | 随 Boot 升到 12.11、7.1 | 重点验证迁移与连接池 |
| OpsKit | 自己写着 Boot 4.0.7 | 单独升级 |

若 MyBatis-Plus 在 4.2.1 上跑不通，退到 4.1.4。

## 11. 试跑结果（2026-12-25）

环境：本机 MySQL 9.7.4 的临时库（已删除）、Java 21、CosId 5.1.3。程序直接调用 CosId 和现有的 `PrefixSequences`，没有启动 ai-shop，也没有改主代码。

| 验证 | 结果 |
|---|---|
| 只建 `sys_number_range` 一张表 | 通过，首号 `OD261225000001` |
| 旧实现发号 → 搬数 → 新旧各 8 线程同时发 → 换回旧实现 | 32,750 个号，无重复 |
| 回绕 | 999998、999999、000001、000002 |
| 离线号段遇到回绕点 | 截到 999999，下一段正常 |
| 两个实例，各 16 线程 | 160,000 个号，无重复 |
| 业务事务回滚 60 次 | 号不退回，无重复 |
| 连续重启 20 次 | 无重复 |
| 离线领段与在线取号并发 | 16,800 个号，不重叠 |
| 事务代理数据源 | 被拒绝，符合预期 |
| 连接池占满时首次取号 | 共用池 1/5 成功；单独的池 5/5 成功 |
| 顺序取 5,000 个号 | 现有 705 毫秒，CosId 14 毫秒 |

**代价是跳号更多**：突发时 CosId 会加大预取，5,000 个号用掉约 12,200 个计数；每次重启丢弃约 20 个。按每天不到 9,999 笔算，离 999,999 仍很远，也没有要求连号。

## 12. 第 1 步实现记录（2026-12-25）

### 12.1 改了什么

| 类别 | 内容 |
|---|---|
| 依赖 | `cosid-core`、`cosid-store-jdbc` 5.1.3；版本只写在 `backend/pom.xml` |
| 新增 | `CosIdSequences`；迁移 `V793__sys_number_range.sql`；正式库脚本 `deploy/ume/n-base-four-domains/30-number-range.sql`（**未执行**） |
| 改写 | `SequenceNumbers` 加 `nextValue`；`CoreDocumentNumberConfiguration` 给发号单独建 2 个连接的池；`StoreLoginCodeAllocator` 改用 `nextValue`；`SegmentDocumentNumberGenerator` 的 OD、OS 改走新引擎；`JdbcDocumentNumberRepository` 去掉新格式领段和当日统计行 |
| 删除 | `PrefixSequences`、`OrderNoGenerator`、`SeqSegmentSource`、`OrderNoGeneratorTest`；`OrderServiceImpl` 里没用到的注入 |

登记表、预留、绑定都没动；旧格式单据（PT、AS 等）仍按天用 `sys_sequence` 计数。这些是第 2、3 步。

### 12.2 与方案的差异

- 第 1 步只能删 3 个主代码类；§4.1 的其余类要等第 2、3 步。
- §3.1 里 `DocumentNumberFormatter`、`prefix-registry.tsv` 和去掉登记表配置都留到第 2、3 步，因为现在还在用。
- ADR 留到第 2 步再写：那时订单才不再依赖登记表，ADR-035 才算被取代。

### 12.3 测试结果

| 测试 | 库 | 结果 |
|---|---|---|
| `CosIdSequencesTest`：格式、回绕、两实例并发与重开、离线号段、业务池占满、数据库中断后恢复、真实迁移脚本搬数 | MySQL 9.7.4 | 9 个通过 |
| 同上 | H2 | 8 个通过，1 个跳过（迁移脚本是 MySQL 方言） |
| `StoreOrderMysqlTest`、`IndustryServiceOrderMysqlTest` | MySQL 9.7 | 200 个通过 |
| `ConsumerOrderFlowTest`（整个应用启动并下单） | MySQL 9.7 | 8 个通过 |
| `30-number-range.sql` 在本机临时库连跑两次 | MySQL 9.7.4 | 计数正确，第二次不改变结果 |
| 架构测试 | — | 新增「CosId 只被 `CosIdSequences` 引用」，通过 |

相关守卫里有 4 个测试类失败，失败信息指到的文件和表都不在本次改动里：`CommonTableAccessTest`（`InvoiceRefundAdjustConsumer`、`PaymentCollectionPush`）、`DesignTableNameTest`（`fnb_fee_contract_claim`）、`OrphanModuleTest`（`deploy/ume/food-release/api-check/Shapes.java`）、`TableHasProducerTest`（`chn_*` 等表的登记过期）。没有改基线。合并时在未改动的 v2（`d352c4badb`）上重跑对照，失败完全相同，是 v2 原有的问题。

### 12.4 上线时要知道的

- **顺序**：先跑 30 号脚本，核对 `missing`、`behind` 都是 0，再换新包。搬数到换包之间暂停开新店。
- **数据库中断**：已预取的号发完后取号报错；数据库恢复后不用重启，最长约 5 秒（CosId 的重试间隔上限）恢复。
- **多 2 个数据库连接**：每个应用实例的发号池最多 2 个，空闲时会释放。

## 13. 第 2 步：主单、子单直接取号（2026-12-25 用户要求开始）

### 13.1 做法

| 位置 | 改成 |
|---|---|
| `OrderServiceImpl` 建单 | 事务里直接 `next("OD")`、`next("OS")`；不再预留、不再写登记行 |
| 购物车下单 | 读购物车改为显式传买家，与建单同一处、同一事务，只读一次；代客下单不会取到登录人的购物车 |
| `StoreOrderServiceImpl` 建单 | `next("OS")`；事务边界不变（`withStoreLock` 包住交易库事务，并拒绝外层已有事务） |
| `IndustryOrderServiceImpl`、`IndustryChannelOrderStore` 建单 | `next("OD")`、`next("OS")`；事务改为 `withStoreLock` 包住交易库事务，见 13.2 |
| `OrderVO` 的 `documentNo`、`payDocumentNo` | 恒等于 `orderNo`、`payOrderNo`，由构造时给出，不再查登记表 |
| `OrderDocumentNumbers` | 删 |
| `OrderCreationNumberReservations` | 只剩顾客取消时预留售后单号，改名 `OrderCancelNumberReservations`，第 3 步再删 |

### 13.2 顺带修正：行业单建单的事务

原来借发号工具的 `transaction(...)` 开事务，开的是**主库**事务。交易库单独部署时，建单意图、来源绑定、渠道导入、渠道报价这几张交易表的写入不在同一个事务里，中途失败会留下半套数据。改为与门店单相同的写法：主库锁住门店归属，里面开交易库事务。

### 13.3 验收

| # | 内容 |
|---|---|
| S1 | 四条建单路径发出的 OD / OS 格式不变，登记表不再新增 OD / OS 行 |
| S2 | 订单接口的 `documentNo`、`payDocumentNo` 等于订单号、主单号，含子单与列表 |
| S3 | 同一幂等键重复提交购物车下单，只有一张单 |
| S4 | 代客下单、指定买家下单读的是该买家的购物车 |
| S5 | 行业单建单中途失败，交易库的写入全部回滚 |
| S6 | 顾客取消仍能领到售后单号 |

### 13.4 旧单据号不处理

用户 2026-12-25 定：**不考虑旧的数据**。旧单若登记过另外的号，换包后一律显示业务键，不核对、不补显示、不迁移；第 3 步的售后单、活动、券同样处理。按业务键查旧单不受影响（AC6）。

30 号脚本仍要跑：它建新的计数表，并让计数接着往下发，免得换包当天与已发的号重复。这不是为了保留旧数据。

### 13.5 实现记录（2026-12-25）

- 与方案的差异：建单类没有整个删掉 `OrderCreationNumberReservations`，因为它还替顾客取消预留售后单号，见 13.1。
- 请求指纹仍按顾客原始提交的内容算，所以购物车清空后用同一幂等键重试、换包前后重试，都认得出同一单。
- 测试（均在本机）：

| 验收 | 测试 |
|---|---|
| S1、S3 | `ConsumerOrderFlowTest`（MySQL）：同键只出一单，登记表没有 OD / OS 行 |
| S2、S4 | `ConsumerOrderFlowTest.orderForAGivenBuyerReadsThatBuyersCart` |
| S5 | `IndustryUntrackedOrderTest.aFailedPlacementRollsTheTradeTransactionBack`、`IndustryChannelStockLifecycleTest.anImportIsNotLeftBehindWhenItsQuoteCannotBeWritten` |
| S6 | `OrderCancelNumberReservationsTest` |
| 回归 | shop-core 建单相关 688 个、`StoreOrderMysqlTest` 与 `IndustryServiceOrderMysqlTest` 200 个、餐饮守门 7 个；合入 v2（Spring Boot 4.2.1）后重跑全过 |

## 14. 第 3 步：统一工具与其余各种号（2026-12-25 用户要求）

用户要求：先开发发号工具，再基于工具整理需求清单和各自的业务规则，然后替换，包含门店代码和各种订单号。
每种号的规则见[需求清单与业务规则](./design/号码生成-需求清单与业务规则.md)，这里只写怎么做。

### 14.1 工具

- 新增 `BizNumber`：能发的号都列在这一个枚举里，每种号的格式、时区、步长都由它回答。取号从 `next("AS")` 改为 `next(BizNumber.AFTER_SALE)`，写错前缀编译不过。
- `CosIdSequences` 启动时逐个检查，漏在 `prefix-registry.tsv` 登记为 `SEQ6` 就启动失败。
- 门店代码也是其中一种（`STORE_CODE`），只是格式、时区、步长不同；原来 `StoreLoginCodeAllocator` 自带的计数和格式代码去掉，撞码重试留在原处。

### 14.2 替换

| 组 | 改成 |
|---|---|
| 售后、开票、活动（含平台、裂变）、券模板（含次卡、品牌券）、连锁变更、库存对齐 | 业务键直接 `next(...)`；`documentNo` 恒等于业务键 |
| 主单、子单、终端收款与退款、店长授权 | 只把字符串前缀换成枚举 |
| 券发放批次、用户券 | 不再登记，`documentNo` 等于原来的批次号、券号 |
| 库存同步 | 不再发号，`documentNo` 为空，页面不显示这一行 |
| 顾客取消订单 | 不再预先计算要几个售后单号，`OrderCancelNumberReservations` 删除 |

`CoreMarketingDocumentNumbers`、7 个实体上不落库的 `documentNo`、`BizKey` 里被取代的 7 个常量一并删除。配置 `shop.numbering.register-table`、`shop.numbering.segment-size` 新包不再读取。

**注册表改动**（三端共用，合入后要知会 NearPay、Pocket）：AS、IRQ、PT、PC、IAL、BRC 改为 `SEQ6`；ISY、PUC、ASD 改为 `RESERVED`。

### 14.3 为什么登记类没有全删

NearPay 的 `pay-domain` 用 `shop-store-mybatis` 快照里的 `JdbcDocumentNumberRepository`、`SegmentDocumentNumberGenerator`、`DocumentNumberCoordinator` 等类，删掉它就编译不过。所以这些类留下，`DocumentType` 只剩 NearPay 用的值，并由 `ArchitectureTest.legacyDocumentNumbersAreNotUsed` 禁止 ai-shop 自己再用。NearPay 切换后（第 5 步）整批删除。

### 14.4 事务

原来的 `transaction(...)` 除了预留号码还负责开**主库**事务，去掉后逐处处理：

| 位置 | 处理 |
|---|---|
| 券模板、次卡模板、发券 | 外层主库事务保留（门店归属锁需要） |
| 活动、平台活动、裂变的保存 | 改为会员营销库的事务。**顺带修正**：原来开的是主库事务，会员营销库单独部署时，活动、规则、范围几张表的写入不在同一个事务里 |
| 活动新版本 | 去掉外层，`ActivityCommandDeduplicator` 自己有事务 |
| 开票申请 | 方法上标事务 |
| 库存对齐 | 主库事务，批次与明细同进同退 |
| 库存同步登记 | 只有一条插入，不需要事务 |

### 14.5 验收

| # | 内容 | 测试 |
|---|---|---|
| T1 | 每种号的格式、回绕，门店代码 1000–9999 循环 | `DocumentNumberFormatterTest`、`NumberPrefixRegistryTest` |
| T2 | 门店代码按台湾月份、接着旧值发、不预取；多实例并发不重复 | `CosIdSequencesTest`、`SequenceSegmentLockMysqlTest`（MySQL） |
| T3 | 已有代码不重发，撞码取下一个，用尽不挡建店 | `StoreLoginCodeAllocatorTest` |
| T4 | 活动改版沿用原号 | `LegacyCampaignNumberingTest`、`ActivityVersionManagementTest` |
| T5 | 库存对齐的单据号就是批次号，中途失败不留批次 | `StockAlignmentNumberTest` |
| T6 | ai-shop 自己不再引用登记类 | `ArchitectureTest.legacyDocumentNumbersAreNotUsed` |

### 14.6 实现记录（2026-12-25）

均在本机；流程测试用 MySQL。

| 范围 | 结果 |
|---|---|
| shop-core 售后、营销、建单、开票 | 845 个全过 |
| 发号工具、数据层、商户 | 92 个，全过或按环境跳过；跳过的发号用例已另用 MySQL 跑过 |
| `StoreOrderMysqlTest`、`IndustryServiceOrderMysqlTest` 等 | 206 个全过 |
| 餐饮守门 | 7 个全过 |
| 售后、退款、活动、券、连锁流程 | 426 个，16 个失败；同样 16 个在改动前的代码上失败得一样 |
| 架构守卫 | `CommonTableAccessTest`、`DesignTableNameTest`、`OrphanModuleTest`、`TableHasProducerTest`（2）、`MapperSmokeTest` 失败，内容都与发号无关，未改基线 |

### 14.7 上线要点

- 与前两步同一次换包即可，**仍须先跑 30 号脚本**。
- 30 号脚本不搬 AS、PT 这类旧号的按天计数，新号从 1 开始。新号 14 位、旧号 16 位以上，不会重复。
- 旧售后单、活动、券的单据号不核对，见 §13.4。
- 部署配置 `SHOP_NUMBERING_REGISTER_TABLE` 与 `site-check.sh` 的检查先不动：新包不读，回退到旧包时还要用。第 4 步清表时一起去掉。

## 15. 第二批号：收款记录与团购单（2026-12-25 用户要求）

| 号 | 改成 | 取号处 |
|---|---|---|
| 收款记录 OFR | `BizNumber.OFFLINE_RECORD`，每次领 100 个 | 12 处：线下收款与退款、门店单收款与退款、合并支付分摊、储值充值与冲正 |
| 团购单 GB | `BizNumber.GROUP_BUY`，每次领 10 个 | 2 处：商家开团、买家开团 |

- 格式从「前缀 + yyMMdd + 10 位随机」变为「前缀 + yyMMdd + 6 位」，只影响新记录；旧记录不动。
- **`OFR` 前缀保留**：Pocket 有 4 处按它判断是不是现金记录。
- 不改库表、不改接口字段。注册表：OFR 由 `LEGACY` 改 `SEQ6`，新增 GB。30 号脚本不用改，新前缀没有旧计数，第一次取号时自动建行。
- **团号可猜**：`GET /mp/group-buy/{groupNo}` 匿名可看，这是分享链接需要的。免登录的列表接口本来就列出全部拼团中与已成团的团；连续号多暴露的只有失败、待审核的团，且这些团的门牌是遮住的。签收、核销、看订单都另查是不是发起人。
- **顺带修复**（用户 2026-12-25 定）：已成团的团，原先不登录也能从上面两个接口看到发起人的完整门牌。改为买家参了团才给，没参团的只到楼栋；发起人、商家端与平台端不变。测试 `GroupViewAddressTest`。

| 验收 | 测试 |
|---|---|
| 收款记录为 `OFR` + 12 位数字，退款、冲正行也取号 | `BizOfflineRecordFlowTest`、`StoreOrderMysqlTest` |
| 两种开团都为 `GB` + 12 位数字 | `GroupOrderFlowTest` |
