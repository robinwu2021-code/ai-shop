# 首店定时任务：任务库 `n_job` 与调度进程

**状态（2026-12-24）：只备好，没有执行。** 建库、部署各要用户另行批准。
用户已定：`.61` 新建 `n_job`，不用试跑库 `ai_shop_ume_job_pilot`；`.81` 另起一个调度进程。

任务代码在商城里，调度进程只负责到点用 HTTP 叫它。所以三样缺一不可：任务库、商城打开任务、调度进程。
**不要给商城加 `worker` profile**，否则同一个任务会触发两次。

## 0 开工前要先定的

1. **首店没有 Windows 电脑**（用户 12-24），厨房票改由固定一台安卓机代打，要先开发，见 §5。
2. `n_job` 除了 V1、V2 的三张表，还多建一张 `job_cursor`（设计稿 `14-n_job.sql` 里有）。没有它，门店一启用打印场景，`print-lifecycle` 就每轮记失败。**批准建库时请一起批准这张表。**

## 1 谁用哪个帐号

| 帐号 | 用在哪 | 权限 |
|---|---|---|
| 执行人：`.61` 容器 `mysql9` 的 root | 只跑 `db.sh`，建库建表建帐号 | 全部 |
| 应用：`job_app@192.168.3.81` | 商城与调度进程共用 | 只有 `n_job` 的增删改查，不能建表 |

口令和令牌都在现场生成，不进仓库、不打印。

## 2 步骤

### 2.1 打包（开发机）

`backend/` 下，商城和调度进程要出自同一个提交：

```bash
mvn -o -pl shop-app,job/job-worker -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded,food-embedded
```

```bash
bash ../deploy/ume/food-job/pack.sh /tmp/food-job
```

`db/` 带到 `.61`，`app/` 带到 `.81`，各自先 `sha256sum -c`（`db.sh` 自己会查）。

### 2.2 建库（`.61`，要批准）

```bash
bash db.sh check
```

```bash
bash db.sh create
```

```bash
bash db.sh account
```

```bash
bash db.sh verify
```

任何一步对不上就停。`create` 不能重复跑：库已经在就停。做完把 `n_job` 加进 `.61` 的每日备份清单，并把[正式数据库清单](../../../docs/technical/reference/正式数据库清单.md)里的「待建」去掉。

### 2.3 环境文件（`.81`）

在 `app/` 目录，用 bash。第一行会等着贴上 `.61` 的 `job_app.pw`，不回显：

```bash
read -rs P; E=$(cat conf/food-job.env.example); E=${E//'<现场生成>'/$(openssl rand -hex 32)}; printf '%s\n' "${E//'<job_app 的口令>'/$P}" | sudo sh -c 'umask 077; cat > /data0/app/ai-shop-v2-beauty/conf/food-job.env'; unset P E
```

写好后删掉 `.61` 上的 `job_app.pw`。商城和调度进程读同一份文件，令牌不会对不上。

### 2.4 商城带上任务（`.81`，会重启）

由 [`food-switch.sh`](../food-release/README.md) 做，它看到这个文件会检查键名并一起带上：先 `check`，再 `on`。
只是让任务可以被调用，不会有任务自己跑起来。

### 2.5 调度进程（`.81`，要批准）

```bash
sudo mkdir -p /data0/app/ai-shop-v2-job/releases && sudo cp job-worker-*.jar /data0/app/ai-shop-v2-job/releases/ && sudo cp run.sh try-job.sh /data0/app/ai-shop-v2-job/ && ls job-worker-*.jar | sed 's/job-worker-//;s/\.jar//' | sudo tee /data0/app/ai-shop-v2-job/release-ref
```

```bash
sudo bash /data0/app/ai-shop-v2-job/run.sh start
```

看到「已启动，能问到商城」才算成。它不占端口，内存上限 320MB（本机实测约 134MB）。只走内网 `http://192.168.3.81:18190`。

然后在 `.61` 跑 `bash db.sh runs`，应当是「开着 0 个」：任务第一次落库一律是停的。

### 2.6 平时看什么

| 看什么 | 怎么看 |
|---|---|
| 进程在不在、最近的警告 | `sudo bash run.sh status` |
| 日志 | `sudo bash run.sh logs 200`，每个文件 20MB，留 5 个 |
| 任务有没有按时成功 | 运营端「运行监控」，或 `.61` 上 `bash db.sh runs`：看「上次几秒前」和「连续失败」 |

调度进程没有健康检查地址，以 `runs` 里的时间为准。

## 3 第一天开哪些

**每个任务的做法**：先用 `try-job.sh` 跑一次，回「跑成了」（状态 `SUCCESS`）→ 运营端启用 → `db.sh runs` 看它自己跑了两三轮都成功 → 再开下一个。

```bash
sudo bash /data0/app/ai-shop-v2-job/try-job.sh job-selftest
```

**运营端的「立即执行」对停着的任务无效**，会回「没有操作权限」。所以启用前只能用 `try-job.sh`。

| 顺序 | 任务 | 间隔 | 对 `.81` 上的美业、零售 |
|---|---|---|---|
| 1 | `job-selftest` | 每天 03:50 | 没有。只验链路和令牌 |
| 2 | `print-lifecycle` | 10 秒 | 处理全站的打印任务。美业、零售没启用打印就没有东西可处理 |
| 3 | `food-transaction-recovery` | 2 分钟 | 没有，只读写餐饮的表和餐饮来源的单 |
| 4 | `food-table-recovery` | 1 分钟 | 没有 |
| 5 | `food-return-amendment-recovery` | 15 秒 | 没有 |
| 6 | `industry-non-payment-recovery` | 15 秒 | **有**：美业做到一半的履约也会接着做完。不收款、不建单，一轮 100 笔 |
| 7 | `industry-transaction-recovery` | 2 分钟 | **有**：美业付款结果没定的单会去 near-pay 查结果，查到已付就记已付。下单没做完、已经过期的会放掉占用。不发起收款，一轮最多 200 笔 |
| 8 | `store-order-late-collection-return` | 5 分钟 | **有，全站生效，会真的退钱**，见下 |
| 9 | `order-auto-close` | 1 分钟 | **有，全站生效**，见下 |

`food-production-recovery`、`food-batch-stock-recovery` 首店用不到（不建配方、「后付不建零售订单」关着），先停着；以后打开那两项时一起启用。
其余任务（包括全部美业任务、其他退款类、群发、发券类）第一天都不开。`store-terminal-payment-recon` 商城自带线程已经在跑，也不要开。

商城与调度进程的 JVM 都必须是 UTC，否则「立即执行」会失灵；`run.sh` 已写死。

### `store-order-late-collection-return` 单独说

订单取消后，或店员已收齐后，钱才从收款码、付款链接、线上付款到账的，由它向 near-pay 原路退回。刷卡机收的不归它管。
不启用，这些钱会一直挂着，「异常收款」待办里也看不到。每轮收款码与付款链接、线上付款各最多 100 笔，同一笔重跑不会重复退。

启用前在 `.61` 用只读帐号跑 [`backlog.sql`](backlog.sql) 第 6 段，它把待退的逐笔列出来：

- 是 0 笔：可以启用。
- 不是 0 笔：逐笔核对有没有在渠道后台人工退过。退过的先处理好再启用，否则可能退两次，或一直报退款失败。
- 都看过、用户批准了，再 `try-job.sh store-order-late-collection-return`。这一下就会真的退钱，不是试算。

### `order-auto-close` 单独说

过了付款期限还没付的单，第一轮会**一次全部关掉，没有数量上限**，而且在一个事务里。每张会放回库存、券、积分、活动名额、预约时段，并去关 near-pay 的付款单。
不会关的：后付单、点菜批次、线下手工单、当面收款进行中或已收一部分的单。

启用前在 `.61` 用只读帐号跑 [`backlog.sql`](backlog.sql)（只有 SELECT）：

- `1a` 按商家列出会关掉几张、多少钱、占着几个预约时段；`1b` 会放回几条库存占用。
- 有美业的单，先请美业会话确认；数量多就先挑几张核对，选没生意的时段。
- 都看过再 `try-job.sh order-auto-close`。这一下就是真的关，不是试算。

第 2、3、4、6 段对应 `industry-transaction-recovery`、`industry-non-payment-recovery`、`print-lifecycle`、`store-order-late-collection-return`。

## 4 停止与退回

| 要做什么 | 怎么做 | 影响 |
|---|---|---|
| 停一个任务 | 运营端停用 | 30 秒内生效 |
| 停全部任务 | `sudo bash run.sh stop` | 商城照常，不用重启。再起不会补跑停掉那段 |
| 换回旧的调度进程 | 改 `release-ref` 再 `run.sh restart` | 同上 |
| 商城关掉任务 | `food-switch.sh` 不会把这一份拿掉，要手工从商城 `run.sh` 删掉 `--env-file …/food-job.env` 再重启 | 中断约一分钟 |
| 删库 | 前面几步都做完，再 `bash db.sh rollback` | 还有连接时会停下不删。库里只有任务开关与运行记录 |

**任务库连不上时**（本机把帐号锁住实测）：

- 登录后的查询、下测试单照常；任务停住，运营端任务页 30 秒后报错。
- `/actuator/health` 约 60 秒后回 503；`/actuator/health/liveness` 和 `/readiness` 仍是 200。**盯着 `/actuator/health` 的监控会误报商城挂了。**
- **这时商城重启会起不来**，因为 `job_cursor` 的连接在启动时就要用。应急：把 `food-job.env` 里 `SHOP_DATASOURCES_JOB61_*`、`SHOP_MODULES_JOB_DATASOURCE` 六行注释掉就能起（实测），代价是 `print-lifecycle` 记失败，而且任务库恢复前 `/actuator/health` 一直不是 UP；这时要直接用商城的 `run.sh restart`，`food-switch.sh` 等不到健康会退回。

`SHOP_JOB_FLYWAY_ENABLED` 要一直是 `false`。改成 `true`，它会从 V1 重跑一遍，应用帐号也没有建表权，商城起不来。

## 5 打印：用哪种打印机

`print-lifecycle` 在两种打印机上都要开。用户 12-24 同意放开本地代理，规则已改（[TDD-本地代理连续打印](../../../docs/technical/TDD-本地代理连续打印.md)）。**商城和代理都要用改过之后打的包。**

| 打印机 | 结果 |
|---|---|
| 本地代理（店里一台 Windows 电脑装代理，接打印机） | 能连续打。票交给 Windows 打印队列就算完成，**缺纸、卡纸系统看不到**，要店员看打印机；装纸后会接着打 |
| 飞鹅，内置模板 | 一张都不打。内置模板全是新版式，飞鹅这条路明确不支持 |
| 飞鹅，自己发布的旧版式模板 | 能连续打，模拟服务上三张都自动完成。还要设 `shop.print.feie.native-profile-verified=true`；每张约 30 秒才放开下一张 |

**首店用店内网络打印机，但没有电脑**（用户 12-24），上表第一行用不上。改由固定一台安卓机代打，设计见[安卓打印代理](../../../docs/technical/TDD-安卓打印代理.md)，还没开发。有电脑的店才照[首店打印安装](首店打印安装.md)。

**外网入口还没放行，要改两处**：网关现在对 `/device/print/` 回 404；放行之后，商城还要加一行可信网关的配置，不加就回 401。草稿和要填的值见[首店打印安装 §5](首店打印安装.md)，另行批准。

电脑代理的安装包和真打印机都还没有验过。首店开业前，要用店里那台安卓机和真打印机连打通过。

三种打印方式的比较见[首店打印方案](../../../docs/technical/方案-首店打印与放开打印机.md)。

## 6 现场情况（主会话 12-24 只读代查）

| 查什么 | 结果 | 说明 |
|---|---|---|
| `backlog.sql` 积压 | 各段都是 0 行 | 现在启用不会一次关掉一批旧单。**启用前再跑一次** |
| `n_base.shedlock` | 在 | 不用建 |
| `job_cursor` | 正式库没有 | **建 `n_job` 时一起请用户批准**（§0 第 2 条） |
| `n_service.prn_printer` | 一台都没登记 | 安装时登记，见[首店打印安装 §2](首店打印安装.md) |
| `.81` 可用内存 | 4426 MB | 够，调度进程上限 320 MB |
| `eclipse-temurin:21-jre-alpine` | 已在 `.81` | 不用拉 |
| 别的监控容器 | 没有看到 | 健康检查变红不会有人收到通知，§4 的情况要自己看 |

建库前还要跑 `bash db.sh check`（只读），这次没有代查。

## 7 验过什么、没验什么

本机：MySQL 9.7、本提交打的商城包与调度进程、模拟飞鹅、模拟代理。

- 建库、重复建库会停、建帐号、核对、有连接时拒绝删库、停掉后删库、再重建，全过。
- 商城用没有建表权的帐号能起（约 20 秒）；49 个任务首次落库全是停的。
- 调度进程自己触发：60 秒内 20 秒一轮的跑 3 次、10 秒一轮的跑 6 次，没有重复。
- §3 的任务和两个暂不开的餐饮任务，用 `try-job.sh` 都回 `SUCCESS`。**本机没有积压的单，只证明能跑，没证明补得对**；`order-auto-close` 没有拿真的过期单试。
- 不带令牌或令牌错误：401，任务不跑；用错令牌起调度进程，`run.sh start` 会报出来。
- 停约 40 秒再起：停掉那段没有补跑。
- 商城重启期间：调度进程自己重试，配置不丢，商城回来后继续。
- 没有接 `job_cursor` 且门店启用了打印场景：`print-lifecycle` 每轮失败；接上后每轮成功。

现场只做过 §6 的只读代查：积压 0 行，所以「补得对不对」在正式数据上也还没有证据。

没验：`.61`、`.81` 上的实际建库、部署命令；有积压时的表现；真打印机、真飞鹅；带美业功能的包（会多出美业任务，同样默认停）；§2.5 的拷包命令只看过没执行。
