# TDD · Spring Boot 4.0.7 升 4.2.1

> 状态：已确认（用户 2026-12-25）· 用户 2026-12-25 批准合进 `v2`；代码在分支 `claude/spring-boot-4.2.1`，已并入当天的 `v2` 并复验，没有上线 · 2026-12-25 · 依据：用户 2026-12-25「升级到更新的版本」

## 0 结论

**建议直接升 4.2.1，不走 4.1.4。** 4.2.1 在本机编译、测试、打包、启动都通过，没有遇到必须退到 4.1.4 的问题。

| 版本 | 开源支持到 | 试升结果 |
|---|---|---|
| 4.0.7（现在） | 2026-12-31 | 对照基线 |
| 4.1.4 | 2027-07-31 | 没有试。4.2.1 已通过 |
| **4.2.1** | 2027-12-31 | 通过 |

配套版本：neargo-framework 4.0.0-SNAPSHOT、MyBatis-Plus 3.5.19、ShedLock 7.13.0。

**上线前还差**：在验收环境跑一遍主流程。真实 RabbitMQ 已验证通过。

**验证时发现现行 4.0.7 有一个消息缺陷，升级能修好，但不应等升级**，见 §7。

### 验收标准

| 编号 | 要求 | 结果 |
|---|---|---|
| AC1 | 全部模块与行业插件能编译，依赖收敛检查通过 | 通过 |
| AC2 | 打出的包能在本机启动，健康检查为 UP | 通过 |
| AC3 | 持久层、数据权限、Flyway、定时任务、消息的直接相关测试不比 4.0.7 差 | 通过，1 条用例已改（§2 第 6 项） |
| AC4 | 真实 RabbitMQ 收发正常 | 通过（本机 RabbitMQ 4.4.1，与服务器同版本） |

## 1 版本变化

| 组件 | 4.0.7 | 4.2.1 | 对我们的影响 |
|---|---|---|---|
| Spring Framework | 7.0.8 | 7.1.1 | 只有弃用警告 |
| MyBatis-Plus | 3.5.16 | 3.5.19 | `MybatisSqlSessionFactoryBean` 换了包名，必须改代码 |
| jsqlparser | 5.2 | 5.4 | 数据权限、分页的测试通过 |
| ShedLock | 6.9.0 | 7.13.0 | 不用改代码 |
| Flyway | 11.14.1 | 12.11.0 | 不用改代码。对 MySQL 9.7 会打一行「只验证到 9.4」的警告 |
| MySQL 驱动 | 9.7.0 | 26.10.0 | 不用改代码。4.1.4 也是这个版本，绕不开 |
| HikariCP | 7.0.2 | 7.1.0 | 不用改代码 |
| spring-rabbit | 4.0.4 | 4.2.1 | 不用改代码。修好了坏消息无限重投（§7） |
| JUnit | 6.0.3 | 6.1.3 | 测试方法的执行顺序变了 |

原先担心的几项：

- **MyBatis-Plus 只按 Boot 4.1.0 构建**：在 4.2.1 上编译、启动、读写都正常。官方没有声明支持 4.2，这一点没变。
- **`spring-boot-amqp` 改名**：不受影响。我们只直接依赖 `spring-rabbit`，没有用 Boot 的 starter。
- **`TestRestTemplate`、`RestTemplate` 弃用**：代码里没有用到。

## 2 ai-shop 改动清单

共动 71 个代码与 POM 文件，其中 67 个是测试代码换包名。

| # | 文件 | 改动 |
|---|---|---|
| 1 | `backend/pom.xml` | 父 POM `2.0.0-SNAPSHOT` → `4.0.0-SNAPSHOT` |
| 2 | `backend/pom.xml` | enforcer 里写死的 `2.0.0-SNAPSHOT` 改成 `4.0.0-SNAPSHOT`：正则、`bannedDependencies` 和两处提示文字。不改会直接构建失败 |
| 3 | `backend/pom.xml` | `shedlock.version` → `7.13.0` |
| 4 | `backend/pom.xml` | 钉 `org.checkerframework:checker-qual:3.55.1`。新的 postgresql 驱动带 3.55.1，s2-geometry 经 guava 带 2.0.0，收敛检查会失败 |
| 5 | 主代码 2 个、测试 67 个 | `com.baomidou.mybatisplus.extension.spring` → `com.baomidou.mybatisplus.spring`。主代码是 `PrimaryPersistenceConfiguration`、`SecretAutoConfiguration` |
| 6 | `StoreOrderMysqlTest` | `terminalRefundsAdjustTheInvoiceThroughTheConsumerAndShowOnTheOrder` 断言共享的假发票数据只有 1 条，先跑了别的用例就会失败。**已改**成断言增量，4.0.7 与 4.2.1 上整类 168 条都通过 |
| 7 | `backend/commerce/pom.xml` | 它不继承公共父 POM，自己写着 `spring-boot.version` 4.0.7，要一起改成 4.2.1 |
| 8 | 文字 | `scripts/gen-glossary.mjs` 的说明文字、`shop-base/pom.xml` 注释、`backend/README.md`、`deploy/tencent/README.md`；改完重跑生成器 |

第 6 项的依据：4.0.7 下它排第 13 个执行，整类 168 条全过；4.2.1 下排第 100 个，失败；4.2.1 下单独跑它，通过。

可以以后再清的弃用警告，不影响这次升级：Jackson `JsonNode.asText()` 460 处，`org.springframework.lang.Nullable` 107 处，其余十几处。

契约没有变化：接口、库表、权限码、词条、配置项都不动。

## 3 逐仓改动清单

其他仓库只读过代码，没有试编译。

| 仓库 | 要改什么 |
|---|---|
| neargo-framework | 由独立会话负责。源码在 Codeup `ai-neargo/ai-neargo` 的 `4.0.0` 分支（提交 6d91d66），**4.0.0-SNAPSHOT 已发布到 Nexus**（最新快照 `20261225.091110-2`）。`EnvironmentPostProcessor` 换了包名，它的 `neargo-common-config` 2.0.0 不能配 Boot 4.2 用 |
| inventory | 父 POM；ShedLock；主代码 `InventorySecretConfig`、`InventoryDataSourceConfig` 换 MyBatis-Plus 包名 |
| NearPay | 父 POM；enforcer 写死的 `2.0.0-SNAPSHOT`；ShedLock；`EnvironmentMysqlTest` 换包名；`checker-qual` 大概率也要钉。另见下面的先后关系 |
| platstore | 父 POM；没有发现用到换包名的类 |
| opskit | 不用公共父 POM，自己改 `spring-boot-starter-parent`。`db-scheduler` 16.12.0 能否配 4.2 要单独试 |
| powerbank、globalone | 也继承公共父 POM。各自决定何时升 |

**先后关系**

- NearPay 用的是固定版本的 `shop-base` 0.1.1，还依赖 `shop-store-mybatis`。旧包里引用的是 MyBatis-Plus 的旧包名，配 3.5.19 会找不到类。所以 NearPay 升级前，ai-shop 要先用新版本发一版这些包。这是从代码推出的，没有实际跑过。
- inventory 引用 ai-shop 的 `svc-client`、`secret-*`、`job-api` 快照。ai-shop 升级后如果有人执行 `mvn install`，inventory 会拿到按 Spring 7.1 编译的包。两仓升级要挨着做，或者先把这几个包改成固定版本。

## 4 执行顺序

1. ~~框架发布到 Nexus~~ 已发布 4.0.0-SNAPSHOT。用的是新版本号，**不覆盖 `2.0.0-SNAPSHOT`**，否则所有仓库会一起被带着升。
2. ~~ai-shop 按 §2 改，跑 §5 的测试~~ 已改在分支 `claude/spring-boot-4.2.1`。`deploy/tencent/README.md` 写的是那台机器实际运行的版本，部署时再改。
3. ~~用测试 RabbitMQ 跑 `RabbitMessageBrokerIT`~~ 已完成。
4. 在验收环境部署，走一遍登录、下单、支付、退款、开票、打印、定时任务。
5. 观察稳定后再升 inventory，然后发新的 `shop-base` 系列包，再升 NearPay。
6. platstore、opskit、powerbank、globalone 各自安排。

「号码生成换 CosId」与本次没有先后依赖，原定不放在同一次上线。CosId 已先合进 `v2`，升级合入后从 `v2` 打的包会同时带上两者；要分开上线，先用升级合入前的提交打 CosId 的包。

## 5 试升记录

环境：2026-12-25，macOS arm64，JDK 21.0.13，Maven 3.9.16，本机一次性 MySQL 9.7.4。依赖只下载到临时目录，没有改动 `~/.m2`，没有连正式库。

分三轮：第一轮只替换公共 BOM 里的版本，框架仍是 2.0.0 的包；第二轮换成框架会话本地做的 4.0.0（源码目录已作废）；第三轮从 Nexus 取 4.0.0-SNAPSHOT（`20261225.083906-1`），**以第三轮为准**。

| 内容 | 轮次 | 结果 |
|---|---|---|
| 全部模块加餐饮、美业、零售、商城插件，含测试代码的干净编译 | 两轮 | 通过，43～50 秒 |
| `shop-opskit` 编译 | 一 | 通过 |
| 打包并 `java -jar` 启动（api、ops 两个面，不带行业插件） | 两轮 | 13～18 秒启动，健康检查 UP；未登录访问 `/biz/goods/list` 返回 401；第一轮量过停机，1 秒 |
| Flyway 12.11 对 MySQL 9.7 迁移到 V18（`FlywayMysql9DialectNativeTest`） | 一 | 2 条通过 |
| 数据源、主库装配、消息单元测试、密钥、架构、数据权限、定时任务、部署隔离 | 两轮 | 通过 |
| 换包名涉及的测试类，约 55 个 | 一 | 跑到的都通过，下面两项除外 |
| `StoreOrderMysqlTest` | 一 | 168 条里 1 条失败；按 §2 第 6 项改后全过 |
| 报价 5 个类，以及开店、门店设置、审核、活动、积分退款等十来个原生 MySQL 类 | 一 | **没有跑到**。它们要各自的环境变量，本次没配；`PricingConfigServiceTest` 还要求 MySQL 8 |
| `commerce` 单独用 4.2.1 | 一 | 通过 |
| 真实 RabbitMQ：`RabbitMessageBrokerIT`，两个分区和单分区 | 二 | 4.2.1 每次都通过；4.0.7 每次都有 1 条失败，见 §7 |
| 用 `transport=rabbitmq` 打包启动 | 二 | 健康检查 UP；建了 72 条仲裁队列，57 条有消费者；发件箱一条消息经 MQ 投到消费者；MQ 重启后 57 个消费者 13 秒内全部恢复。恢复后的再次发送没有验证 |
| 全部模块加插件的干净编译 | 三 | 通过，50 秒 |
| 数据源、主库装配、消息单元测试、密钥、架构、数据权限、定时任务、部署隔离 | 三 | 通过 |
| `StoreOrderMysqlTest` 168 条、`InvoiceServiceMysqlTest` 94 条、`RabbitMessageBrokerIT` 2 条（真实 MQ，两个分区） | 三 | 通过 |
| 打包启动（api、ops，不带行业插件，事件走进程内） | 三 | 健康检查 UP，未登录访问返回 401 |

第三轮测试进程结束时有一次「30 秒没退出，被强制结束」，4.0.7 跑同类测试也有，不是升级带来的。

分支上的最终代码另外跑过：全部模块加插件、`commerce` 的干净编译，餐饮守门类，`CoreIndustryNeutralTest`，都通过。`NoSecretDefaultInConfigTest` 失败，原因是 `application.yml` 里员工默认密码写了默认值，`v2` 上同样失败。

**快照重发后的复验（`20261225.091110-2`）。** 和上一个快照相比，ai-shop 用到的三个包只变了 3 个类，ai-shop 都没有引用：

| 变化 | 对 ai-shop 的影响 |
|---|---|
| `BaseRepository.save()` 版本冲突时抛异常 | 没有类用它，不用改 |
| `OpaqueTokenAuthFilter` 去掉没带令牌的请求自带的 `X-Merchant-Id` 等头 | 没有注册这个过滤器，框架也不会自动注册。`AiDataEndpoint` 靠这个头取商户号，测试与启动后实际请求都正常 |
| `PageResult` 加无参构造 | 没有用框架的这个类 |

全部模块加插件的干净编译、数据源、密钥、数据权限、架构、定时任务、AI 取数接口、打包启动都通过。订单、发票、真实 RabbitMQ 碰不到这三个类，没有重跑。`InProcessJobFlowTest` 中途失败过两次：它查表不限定库名，会扫到同一 MySQL 上别的会话正在用的测试库；没有那些库时，4.0.7 和 4.2.1 都通过。

**并入 `v2` 后的复验（2026-12-25，含新合入的发号引擎）。** 都通过：全部模块加插件的干净编译；基础、权限、架构、定时任务、AI 取数、发号引擎；订单 168 条、发票 94 条、支付结果消费者、真实 RabbitMQ；餐饮守门与 `Dining*ServiceTest`、`BeautyBookingIT`、`SchedulingReportIT`、`FoodEmbeddedStartupIT`；带全部行业插件打包启动。空库第一次启动要先同步接口资源，约 2 秒后健康检查才变 UP。

`ArchitectureTest` 4 条、`OpsLinkHealthFlowTest` 3 条在带全部插件时失败，**4.0.7 上同样失败**，与升级无关。不带插件时 `ArchitectureTest` 全过。

**没有验证的**：Redis 会话、Nacos 注册、上表没跑到的测试类、全量测试、并发与长时间运行。

## 6 风险与回滚

| 风险 | 处理 |
|---|---|
| 消息收发在新版 `spring-rabbit` 上有差异 | 本机真实 MQ 已通过，验收环境再看一次死信队列 |
| MyBatis-Plus 没有声明支持 Boot 4.2 | 盯它的后续版本；上线后留意数据权限和分页的 SQL |
| MySQL 驱动跨了大版本 | 验收时重点看时间字段和批量写入。出问题可用 `mysql.version` 单独退回 9.7.0 |
| 框架用的是快照版本，内容可以被重新发布覆盖，同一份 ai-shop 代码前后构建可能不一样 | 上线的包记下框架快照时间戳；正式上线前最好让框架发 4.0.0 正式版 |

**回滚**：换回升级前的包即可。升级本身不带库表迁移，也不改配置。用 Flyway 的服务，回滚前先确认升级期间没有执行过新迁移。代码回滚就是撤销 §2 的提交，父 POM 退回 `2.0.0-SNAPSHOT`。

## 7 现行版本的缺陷：坏消息无限重投

**现象。** 消费者一直抛异常的消息，本该投递几次后进死信队列。在 4.0.7 上它不进死信，会不停地重投。

| 组合（投递上限设为 2） | 十几秒内投递次数 | 进死信 |
|---|---|---|
| 4.0.7（spring-rabbit 4.0.4） | 1893 | 0 |
| 4.0.7，只把 spring-amqp 换成 4.0.6 | 3 | 1 |
| 4.2.1（spring-rabbit 4.2.1） | 3 | 1 |

**原因。** spring-rabbit 4.0.4 用累计式 `basic.nack` 退回消息，RabbitMQ 只把逐条 `basic.reject` 计入投递次数，仲裁队列的投递上限就永远到不了。4.0.6 起改成逐条退回。

**影响范围。**

- 外部消息入口（`RabbitInboundQueues`）用同样的写法。.81 从 2026-12-04 起用它收 near-pay 的支付结果（`deploy/ume/v2-166-release/README.md`）。处理时一直报错的支付消息会反复重投，占用消费线程和日志，也不会出现在死信队列里。这是按代码推断的，没有查过 .81 的现场。
- 事件传输（`shop.events.transport`）默认是 `local`，切到 `rabbitmq` 的环境才受影响。
- 代码明确判为永久失败的消息直接转死信，不受影响。

**已修。** `v2` 已合入修复（2026-12-25，`dee268ddae`、`6c2f94b4ba`）：固定 `spring-amqp.version` 4.0.6，并给支付结果加了重试间隔。升级分支合并 `v2` 时已删掉固定版本那一行（4.2.1 自带 spring-rabbit 4.2.1，已含修复），并用真实 RabbitMQ 重跑通过。
