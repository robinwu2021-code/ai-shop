# 审查单 · 商城从 `n_base` 搬到 `n_mall`（.81）

> **2026-12-16 起暂停。** 方向改为移除内嵌商城、改用 platstore，见 [TDD-商城改用platstore](TDD-商城改用platstore.md)。建议等切换完成后再搬，届时 §2 的代码改动不用另做。`n_mall` 现有的表先不要归档。

状态：**独立审查「搬留清单与脚本可用，代码改法要重做」，已按意见修改；只在本机演练过，未批准，没有碰 .61 / .81**。用户 2026-12-15 定下方向「上线前先把商城从 n_base 搬到 n_mall」；查库、建库、搬表、改配置、部署都还要逐项批准。166 不在范围内。

**结论：不能只搬表改配置。** 搬完之后，现有代码（新包和 .81 的旧包都一样）新开门店会失败。要先做 §2 的代码改动，再搬库。

## 1 搬哪些表

逐表去向见 [tables.tsv](../../deploy/ume/n-mall-split/tables.tsv)，共三类：

| 去向 | 张数 | 内容 |
|---|---|---|
| `n_base` → `n_mall` | 30 | 商品目录与套餐 9、订单 3、线下付款 2、收款记录与履约 4、退款 2、订阅 8、商城事件 2 |
| 留在 `n_base` | 6 | `mall_recovery_cursor`、`mch_store_end_grant`、`mch_end_schedule_event`、`mch_entity_plan`、`sys_merchant_plan_def`、`mch_subscription_migration_map`；V4 的 `mch_store_end_grant_revision` 也建在 `n_base` |
| `n_mall` 现有旧表 → `n_mall_archive` | 30 | 11-26 设计草案 27 张、v2-1 UAT 遗留的 writer 3 张 |

- **两批表不重叠**：12-02 搬来的 7 张是目录表，12-06 建的 11 张是订单、付款、退款、履约、线下付款表。
- **订阅和套餐表必须一起搬。** 商城代码用同一个连接把订单、订阅、套餐表连在一起查，商城事件也和订单同一个事务。12-02 用户定过「订阅与套餐是独立领域，不归 n_base，暂住到它有自己的库」，与此一致。
- **`mall_recovery_cursor` 不搬**：恢复任务用主库连接读写它，.81 的主库就是 `n_base`。
- **`n_mall` 现有的表不能接着用。** 套餐和订阅表名不同（`plan_*`、`sub_*`，代码读的是 `sys_industry_plan`、`mch_subscription_*`）；同名的 `mall_*` 是 11-26 的设计版，字符集也不同。`V2` 用的是 `CREATE TABLE IF NOT EXISTS`，不先移走，UAT 那一行会原样留下，也不报错（本机已复现）。整批移到归档库，不删数据。

## 2 分库后代码能不能用

.81 配了 `shop.modules.mall.datasource`，现在走的就是「商城单独一个库」的那套代码，只是两个库恰好是同一个。下单、付款、开通、退款本来就按两个库写：开通先在商城库记任务，提交后再写平台库，失败可重试。没有跨库 JOIN。

要改的有四处：

| # | 位置 | 搬库后的表现 | 依据 |
|---|---|---|---|
| C1 | **新开门店**：快速开店、开分店、运营审核通过后建店。`MerchantPortImpl`、`StoreAdminServiceImpl` 在平台库事务里调 `MerchantStoreCreation.inserted` 写商城库；开分店还用平台库连接写 `commerce_event_inbox`（`HostStoreCreationAuthority.reserveBranch`） | **开店报错，整笔回滚**。`commerce.store-creation.enabled=true` 时才走这条路；12-06 的会话记录里 .81 是开的，现在的值要再查 | 本机实测：`Commerce cannot mix different DataSource transactions`；同库时正常 |
| C2 | **门店换主体**：`StoreEntityClaimServiceImpl.commitLocal` 在平台库事务里调 `relinkFree` | 换主体报错，停在 `PAY_PREPARED`。`shop.merchant.store-claim.enabled` 缺省关，.81 的值要查 | 本机实测，同上 |
| C3 | **注销商家帐号**：`MerchantDeregisterChecks` 从平台库找 `mch_subscription_period` | 表不在就当「没装套餐」，**套餐没到期也放行注销，不报错** | 读代码 |
| C4 | **图片清理**：`ShopMallEvidenceMediaRefs` 从主库找 `mall_offline_evidence` | 线下付款凭证会被判成没人引用，可能被清掉，**不报错** | 读代码 |

改法写在 [TDD §2.4](TDD-门店商城双模式.md)，本次没有改代码。C3、C4 是换连接；C1、C2 要把一个事务拆成两段、加补做，C1 还要在 `n_base` 加一张防重复表，是主要工作量，动手前要先出详细设计。

**.81 的旧包 `88477b92f-beauty` 应该也有这些问题**：它的基线 `82509bb84` 里相关写法相同，但这个提交本身不在本机，没有直接核对。所以旧包按不能接在 `n_mall` 上处理，回退时必须把表搬回 `n_base`。

## 3 脚本

目录 [deploy/ume/n-mall-split](../../deploy/ume/n-mall-split/)，由 `gen.py` 生成，用 DBA 账号执行，遇错即停，不要加 `--force`。

| 序 | 脚本 | 做什么 | 预期结果 | 重跑 |
|---|---|---|---|---|
| 0 | 手工：`CREATE DATABASE n_mall_archive DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci` | 建空的归档库 | — | — |
| 1 | `01-preflight.sql` | 只检查，不改表；列出连接、权限、各表行数 | `preflight passed` | 可以，02 之前随时 |
| 2 | `02-archive.sql` | `n_mall` 的 30 张旧表移到归档库 | `archived 30`，`n_mall` 为空 | 第二次停在 `nm_ok_archive_empty`，不改数据 |
| 3 | `03-move.sql` | 30 张商城表一条 `RENAME TABLE` 搬到 `n_mall`，逐表比对行数 | `moved 30` | 第二次停在 `nm_ok_mall_free`，不改数据 |
| 4 | `V2__mall_store_writer.sql`，**连 `n_mall`** | 建 3 张 writer 表并回填 | 行数 = `mall_order` 里的门店数；12-15 是 0，0 行是正确结果 | 可以 |
| 回退 | `04-rollback.sql` | 30 张表搬回 `n_base`，数据一起回去 | `rolled back 30` | 第二次停在 `nm_ok_foundation_free`，不改数据 |

遇到没结束的事务占着表，脚本等 60 秒后报错停下，一张表都不动。视图和程序的引用按文字查找，名字里碰巧含同样片段也会拦，这时人工看列出的对象。

`RENAME TABLE` 要么全部成功，要么一张都不动；行数比对不通过时表已经搬完，按回退处理。

## 4 执行前要查清（都要先批准）

1. **.61 上还有谁在用这两个库：.80 和 166。** `beauty81/run.sh` 写明 .81 与 .80 的 ai-shop-v2 共用库；166 的应用也连 .61，旧清单写它的商城库是 `n_mall`。只要其中一个读写 `n_base` 或 `n_mall` 里的这些表，02 和 03 就会影响它，**必须先停下来重新定方案**。`01` 会列出当时的连接，但空闲的应用看不到，还要查 .80 和 166 的实际配置。
2. 应用账号在 `n_mall` 有没有增删改查权限，没有就要授权。`01` 列出的权限只供参考，以应用账号实连为准；缺权限时报 `SELECT command denied`。
3. .81 的 `commerce.store-creation.enabled`、`shop.merchant.store-claim.enabled`、`shop.modules.foundation.datasource` 现在的值。
4. `commerce_event_inbox` 里 `source_system='STORE_CREATION'` 的行数，用于 TDD §2.4 的 C1b。
5. `01` 的检查是否全过。`V2` 误跑到 `n_base`、任一库多表少表、有视图或触发器引用，都会停下来。

## 5 .81 配置

只改 `beauty81/run.sh`，命令行参数优先于 `SPRING_APPLICATION_JSON`，环境文件不动：

```
$(ds mall81 n_mall) --shop.modules.mall.datasource=mall81
```

- 账号沿用 `run.sh` 现有的应用账号，连接池最多 4 条。
- `shop.modules.foundation.datasource` 不改，仍是 `common61`（`n_base`）。
- `platform` 不改，仍跟随 `n_base`。
- `shop.commerce.mall.provider` 保持缺省 `embedded`，不配 `store-providers`。

## 6 在上线步骤里的位置

编号对应[上线清单](上线清单-订单改造与商家登录-2026-12-15.md)：

| 时间 | 步骤 |
|---|---|
| 1.1 之前 | §2 的代码改完、测过，并进新包 |
| 1.2 | §4 的核对，跑 `01` |
| 1.3 | `n_base` 跑 `V4`。§4 第 1 条确认没人用 `n_mall` 后，`02` 也可以提前跑 |
| 2.2 | 备份加上 `n_mall` |
| 2.12 之后 | 跑 `03`，再在 `n_mall` 跑 `V2` |
| 2.13 | 核对 30 + 3 张表在 `n_mall`、`mch_store_end_grant_revision` 在 `n_base`；改 `run.sh` |
| 2.14 | 起新包。加验：开一家分店、浏览商城商品、看订阅页 |
| 3.5 | 在 `n_mall` 再跑一次 `V2` |

`03` 要求停写：.81 的应用已停，且没有别的程序读写这 30 张表。`02` 只要求没人用 `n_mall`。

## 7 回退

| 情况 | 做法 |
|---|---|
| 只跑了 `02` | 不用处理，旧包不读 `n_mall` |
| 跑了 `03`，没起新包 | 跑 `04`，还原 `run.sh` |
| 新包已运行 | 停新包 → 做下面的确认 → 跑 `04` → 还原 `run.sh` → 起旧包。新包期间写入的商城数据会一起回到 `n_base` |

新包已运行时，跑 `04` 前要确认三件事，旧包都不会自己补：

- `n_mall.mall_store_writer` 没有 `provider='PLATSTORE'` 的行。
- 没有缺订阅账户的 `STORE_V1` 门店，也没有停在新中间状态的换主体单。
- 新包记在 `n_base` 的开分店防重复记录，已抄回 `commerce_event_inbox`。

回退后 `n_mall` 只剩 3 张 writer 表，归档库不动。再次搬库从 `03` 开始，不跑 `01`、`02`。这里只管商城；订单改名、帐号迁移的回退按上线清单。

## 8 本机演练（2026-12-15，MySQL 9.7 临时容器）

用仓库里的建表脚本建 `n_base` 的 30 张商城表，用 `04-n_mall.sql`（去掉 .61 上没有的 `mall_recovery_cursor`）加 `V2` 建 `n_mall` 的 30 张旧表。`n_base` 里要留下的表是简化的替身，业务数据只有几行，**没有用生产结构和数据量演练过**。

| 验证 | 结果 |
|---|---|
| 02 → 03 → V2 两遍 | `n_base` 剩 7 张（6 张留下的加 `mch_store`），`n_mall` 33 张，归档库 30 张；writer 0 行 |
| 搬前、搬后、回退后的列、索引、检查约束 | 三次完全一致（851 行，同一个校验值） |
| 搬后写一行再回退 | 那一行回到 `n_base` |
| 回退后从 03 再搬一次 | 成功 |
| 7 种不该继续的情况：误跑 V2、缺表、`n_mall` 多表、归档库不空、待搬表被视图引用、旧表被视图引用、有触发器 | 全部停在对应的检查 |
| 没跑 02 就跑 03 | 停在 `nm_ok_mall_free`，表没动 |
| 有事务占着表时跑 03 | 61 秒后报锁等待超时，表没动；事务结束后重跑成功 |
| 开店、换主体放在另一个库的事务里 | 都报 `Commerce cannot mix different DataSource transactions`；同库时都成功 |

## 9 独立审查

2026-12-15，独立审查子代理，先看脚本和代码，再对照本单。结论：**搬留清单和脚本主流程可用；C1、C2 的第一版改法行不通；查清 .80、166 之前不能跑 02、03。** 意见已逐条核对，全部采纳：

| # | 意见 | 级别 | 处理 |
|---|---|---|---|
| B1 | 开着 `plan-confirmation` 时新店是 `PENDING_OPEN`，提交后再初始化会永远失败 | 阻断 | TDD §2.4 C1 已改 |
| B2 | 在商城事务里另开平台事务、或放在 `afterCommit`，一样会被拒；漏列两处外层事务 | 阻断 | TDD §2.4 C1 已改 |
| B3 | C2 移到 `LOCAL_COMMITTED` 之后，核对条件全不成立，重跑也会冲突 | 阻断 | TDD §2.4 C2 已改 |
| B4 | 漏了 .80 | 阻断 | §4 第 1 条已补 |
| S1–S3 | 防重复旧记录没搬；回退缺条件；补做入口不够 | 应修 | TDD §2.4、本单 §7 已补 |
| S4 | 权限报告漏掉转义写法的授权 | 应修 | 脚本已改，本机复测能列出 |
| S5 | 上线清单和 `precheck-order-login.sql` 还按 `n_base` 写 writer 表 | 应修 | 归上线清单的会话改，已转告 |
| — | 锁等待上限；02 不查旧表引用；演练去掉的表没写明 | 建议 | 脚本与 §8 已改，重新演练通过 |

C1、C2 改写后的方向**还没有再审**，留到详细设计时一起审。

## 10 用户批准

待批准，逐项：

1. §4 的只读核对（.61 和 .81 的配置，加 .80、166 连哪个库）。
2. 建 `n_mall_archive`、给应用账号授权（缺的话）、跑 `02`。
3. 停写窗口里跑 `03` 和 `V2`，改 `run.sh`。
4. 部署新包。
