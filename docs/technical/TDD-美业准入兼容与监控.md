# TDD-美业准入兼容与监控

状态：已实现，未部署
档位：1（多一个明细码、多一条准入规则；任务结果多一个可空字段；多一种日志行）
关联：[美业-任务清单](美业-任务清单.md) 2.33、2.35 · [美业-功能清单](美业-功能清单.md) T01、T05 · [TDD-B端门店功能矩阵与方案准入](TDD-B端门店功能矩阵与方案准入.md) · [TDD-接口耗时与慢日志](TDD-接口耗时与慢日志.md) · [TDD-商户App问题回报与版本](TDD-商户App问题回报与版本.md)
创建：2026-12-23 · 最后更新：2026-12-23

两件事。一是不该用美业的门店、版本对不上的 App，都给一句看得懂的话。二是美业慢了、错了、停了、积压了，能从现有日志里查出来并告警。
平台已有的直接用，只补缺的。

## §0 对账一 · 要求 → 现状 → 缺什么

### 2.33 准入与版本兼容（T01）

| AC | 要求 | 现状 | 缺什么 → 落点 |
|---|---|---|---|
| AC1 | 这套部署没装美业时，美业接口整体不可用 | `IntegrationGateFilter`：`shop.beauty.enabled` 关着时 `/biz/x/beauty`、`/mp/x/beauty` 一律 404 | 已满足，不写代码 |
| AC2 | 不是美业的门店调商家端接口要被拒，并说明原因 | `/biz/x/beauty/.+` 只要求是门店成员。零售、餐饮店也能调：读到空列表，甚至能写进房间、班表 | 新增 `BeautyStoreAdmission`，回 10403 + `STORE_NOT_BEAUTY` |
| AC3 | 存量门店没填经营类型的不能误拦 | `mch_store.business_type_code` 允许为空 | 空值放行 |
| AC4 | 顾客不能在没开通美业的店预约 | `ServiceCatalogQueryServiceImpl.publicStore` 要求有启用的 `ind_store_policy`，没有就回 10404 | 已满足，不写代码 |
| AC5 | 方案没买、到期时的门店能力 | `GET /biz/stores/{storeNo}/features` 给出每项功能的状态，Pocket 据此隐藏入口或标方案 | 已满足。**不逐请求按方案拦**：11-09 已定案（读权益会锁订阅行；`END_SERVICE` 也还没登记发布） |
| AC6 | 后端先上、Pocket 旧版：要提示更新 | `ClientVersionGateFilter`：低于最低支持版本的写请求回 10426，Pocket 盖强制更新页；启动时另查一次版本 | 已满足。最低版本由运营在发版时设，见「上线步骤」 |
| AC7 | Pocket 先上、后端旧版：要说明是后台还没更新 | 接口不存在时后端回 HTTP 404，Pocket 显示「系統暫時無法回應，請稍後重試」；返回内容解析不了时也一样。操作类显示「沒有完成，請再試一次」。都会让店员一直重试 | Pocket `loadError()`、美业 `hint()` 区分这两种 |
| AC8 | 读失败不能显示成「没有」 | 美业首页的「待處理 N 筆」读不到时按 0 算，整行消失 | Pocket `BoardController` 保留旧值；没有旧值时提示读不到 |

### 2.35 慢请求、错误率、存活与告警（T05）

| AC | 要求 | 现状 | 缺什么 → 落点 |
|---|---|---|---|
| AC9 | 每个美业接口的次数、耗时、错误 | `ApiAccessLogFilter` 每个请求一行：路径模板、耗时、业务码、`outcome=OK/REJECTED/SYSTEM_ERROR`；慢的另写 `api.slow` | 数据已有，不写代码 |
| AC10 | 每个后台任务的耗时、结果 | 任务系统记在自己的库里；业务实例的日志里只有 `/internal/job/{handlerName}/run`，看不出是哪个任务 | `LockedJobs` 每轮写一行 `job.exec` |
| AC11 | 后台任务的积压 | 各任务自己算过，只拼在给人看的一句话里 | `JobResult.backlog`，写进同一行日志；不另查库 |
| AC12 | 告警规则 | 只有按接口聚合的耗时日报（`slowlog-report.py`），不判断好坏，也不认任务 | 规则文件 `deploy/alerts/beauty.json` + 判断脚本 `scripts/service-watch.py` |
| AC13 | 任务停了要能发现 | 没有 | 规则里写「多久没跑算停了」，由同一脚本判断 |
| AC14 | 存活检查 | `/actuator/health` 含全部数据源（行业库连不上就回 503）；启动时 `BeautySchemaCheck` 缺表缺列拒绝启动。美业有没有装上：未登录请求美业接口，装上回 401，没装回 404 | 已满足，不写代码；探测地址写进「上线步骤」 |

**孤立项**：无。

## §1 现状与影响面

- **会改到的公共件**：`LockedJobs`（所有任务都多一行日志）、`JobResult`（多一个可空字段，原来的三参构造和工厂方法不变）、`StoreDirectoryPort`（多一个带默认实现的只读方法）；Pocket 的 `loadError()`（全部页面共用）。
- **不受影响**：任务系统的 HTTP 协议（`RunResp` 不变，worker 不用换包）；顾客端接口；零售、餐饮的接口。
- **不改 Pocket `FailureMapper` 的分类**：收款流程按 `Unsupported` 判断走不走别的路，把 404 改成 `Unsupported` 会影响收款，所以只改展示。

## §2 方案

### 契约变更

- **端点**：不增不减。`/biz/x/beauty/**` 多一种拒绝：当前门店的经营类型已知且不是 `SERVICE` → `code=10403`，`data.reason=STORE_NOT_BEAUTY`。
- **明细码**：`STORE_NOT_BEAUTY`。补 `beauty-reasons.txt`、ops-web、Pocket 词条；只有商家端会遇到，H5 不用补。
- **任务结果**：`JobResult` 多 `Integer backlog`，表示这一轮跑完还没处理完的条数；`null` 表示这个任务没有积压的说法。
- **日志**：新 logger `job.exec`，一行：`job n=<任务名> st=<SUCCESS|FAILED|SKIPPED> ms=<耗时> [left=<积压>] run=<runId>`。不写 detail（可能带业务标识）。
- **库表、权限码、配置项**：不动。

### 取舍

- **为什么按经营类型，不按 `ind_store_policy` 判**：那张表是进美业之后才配的，新开的美业店还没有这一行，按它判会让店长永远进不去。
- **为什么用拦截器，不放进 `BookingStoreScope`**：有三个控制器不走 `BookingStoreScope`，新加的控制器也可能忘。按路径挂一处，全部覆盖。代价是每个请求多一次按门店号的查询。
- **为什么用 10403**：旧版 Pocket 不认识新明细码，但会显示「沒有使用權限，這家門店的方案或你的角色還不能用這個功能」，仍然看得懂。
- **为什么用日志，不加 Micrometer 指标**：业务拒绝都是 HTTP 200，Boot 自带的指标分不出来；进程内的指标重启就清零；对外的 nginx 会转发 `/actuator`，不能随便多开端点。访问日志已经有全部字段。将来装了监控系统，也可以直接采这两种日志行。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-web/…/api/biz/BeautyStoreAdmission.java` | 准入拦截器 |
| 修改 | `beauty-web/…/config/BeautyWebAutoConfiguration.java` | 挂到 `/biz/x/beauty/**` |
| 修改 | `beauty-api/…/BeautyReasons.java`、`beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts` | 新明细码与词条 |
| 修改 | `shop-base/…/spi/user/StoreDirectoryPort.java`、`shop-merchant/…/StoreDirectoryPortImpl.java` | `businessTypeOf(storeNo)` |
| 修改 | `job-api/…/JobResult.java`、`shop-base/…/job/LockedJobs.java` | 积压字段与 `job.exec` 日志 |
| 修改 | `beauty-core/…/job/` 四个任务 | 填积压 |
| 新增 | `scripts/service-watch.py`、`scripts/tests/service_watch_test.py`、`deploy/alerts/beauty.json` | 告警判断、测试、规则 |
| 修改（Pocket） | `core/designsystem Feedback.kt`、`core/ui Failures.kt`、`core/common AppResult.kt`、`feature/beauty` | AC7、AC8 与词条；`endpointMissing` 从 `core/backend` 挪到 `core/common`，三处引用跟着改 |

### 各任务的积压怎么算

| 任务 | 积压 |
|---|---|
| `beauty-appointment-recovery`、`beauty-reception-recovery` | 还没结果的 + 失败的 |
| `beauty-store-sale-recovery` | 挑到的 − 前进的（含售后退款）。顾客还没付款的单也算在内，所以阈值不能设成 0 |
| `beauty-trade-exception-notice` | 现在没处理的收退款异常条数 |
| `beauty-appointment-reminder`、`beauty-service-overdue` | 没有积压，不填 |

### 告警规则

`deploy/alerts/beauty.json` 是美业的初始值，上线后按实际水位调。脚本不写死美业，别的行业另写一份规则就能用。

| 规则 | 初始值 | 级别 |
|---|---|---|
| 系统错误（`SYSTEM_ERROR`） | 窗口内 ≥ 1 次 | WARN；占比 ≥ 5% 且请求数够 → CRIT |
| 慢请求（≥ 1000 ms） | 请求数 ≥ 20 且占比 ≥ 10% | WARN |
| 很慢（≥ 3000 ms） | ≥ 3 次 | WARN |
| 被拒绝（`REJECTED`） | 请求数 ≥ 20 且占比 ≥ 30% | WARN |
| 任务失败 | 最近连续 ≥ 3 轮 | CRIT |
| 任务没在跑 | 超过各任务自己的分钟数 | CRIT |
| 任务单轮耗时、积压 | 超过各任务自己的上限 | WARN |

窗口内一条访问日志和任务日志都认不出来时，脚本报「日志读不到」并退出 2，不当成健康。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | 平台已有的 `IntegrationRegistryTest` | 没有改到，没重跑 |
| AC2、AC3 | `BeautyStoreAdmissionTest`（3 条）；`BeautyPolicyControllerTest#rejectsStoresOfOtherIndustries`（经真实过滤器链，确认拦截器挂上了） | ✅ |
| AC2、AC3 | `StoreBusinessTypeIT`：从库里读经营类型，空白、没填、查无此店都回空 | 已编译，没跑（连数据库） |
| AC2 词条 | `BeautyReasonsTest`（5 条）；Pocket `BeautyReasonTextTest` | ✅ |
| AC4–AC6 | 已有实现，没有改到 | 没重跑 |
| AC7 | Pocket `FailuresTest`、`BeautyReasonTextTest#storeAndVersionMismatchesAreExplained` | ✅ |
| AC8 | Pocket `ScheduleExceptionsTest#homeSaysWhenTodoCannotBeRead` | ✅ |
| AC9、AC12、AC13 | `scripts/tests/service_watch_test.py`（9 条） | ✅ |
| AC10 | `JobHandlerEndpointTest#每轮写一行job_exec_…` | ✅ |
| AC11 | `BeautyJobBacklogTest`（4 条，含告警规则覆盖全部美业任务） | ✅ |
| AC14 | 没有新代码。两个探测地址没有起实例实测 | — |

`service-watch.py` 只用照两种日志格式造的样例测过，没有喂过现场日志。

## §6 对账二 · 设计 → 实现

与 §2 模块设计一致，另外多改了这些：

| 差异 | 说明 |
|---|---|
| Pocket `Staffing.kt` | 班表、请假页的失败提示走 `staffFailure`，不经 `hint()`，同样要区分版本不一致 |
| `RecoveryScanResult`、`StoreSaleCheckout.RecoveryRound` | 各加一个算积压的方法，任务里不重复算 |
| 生成物 | Pocket API 清单、文档目录重出；美业接口清单、网关接口清单、界面清单重出后没有变化 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-23 | 已实现。后端相关模块编译通过，单元测试通过；Pocket 调试包编译通过，相关单元测试通过。没有部署 |

## 上线步骤

都没有执行，由部署时做。

1. **先核对会不会误拦**。在平台库查配过美业、但经营类型不是服务业的门店。`ind_store_policy` 在行业库，两个库同实例时可以直接联查：

   ```sql
   SELECT s.store_no, s.name, s.business_type_code
   FROM n_base.mch_store s
   JOIN (SELECT DISTINCT store_no FROM n_industry.ind_store_policy WHERE industry_code = 'BEAUTY' AND deleted = 0) p ON p.store_no = s.store_no
   WHERE s.deleted = 0 AND s.business_type_code IS NOT NULL AND s.business_type_code NOT IN ('', 'SERVICE');
   ```

   查出来的门店，换包后商家端美业接口会全部被拒。先确认它们该不该是美业门店，再换包。
2. **发版顺序**：后端先上，再发 Pocket。Pocket 发版后，运营端把各平台的「最低支持版本」设到能用的最低一版，旧 App 的写操作就会提示更新。
3. **存活探测**（加到现场的巡检里）：
   - `GET /actuator/health` 期望 200。
   - `GET /biz/x/beauty/service/list` 不带登录，期望 401。回 404 说明这个包没装美业，或 `shop.beauty.enabled` 没开。
4. **告警**：每 10 分钟跑一次，有输出就发给收件人。以容器部署为例：

   ```bash
   docker logs --since 1h ai-shop-v2-beauty 2>&1 | python3 scripts/service-watch.py --rules deploy/alerts/beauty.json -
   ```

   - 输出可以直接接 `deploy/tencent/logwatch-mail.py` 发邮件。同一项隔多久再发，由巡检外层控制，脚本不记状态。
   - .81 只跑 `api,ops`，不跑后台任务，要加 `--no-jobs`；跑任务的实例不能加。
   - 前提：`shop.obs.access-log` 开着（默认开）。
   - 上线一周后，按实际水位调 `deploy/alerts/beauty.json`。

## 没做的

- 按方案逐请求拦截：沿用 11-09 的决定，等 App 接入端令牌后按行业灰度。
- 监控系统、看板、值班安排：属于部署。
- 设备（打印机、屏）存活：不在这次范围。
- 事件投递的积压：由平台的消息与 outbox 负责，美业不另做。
