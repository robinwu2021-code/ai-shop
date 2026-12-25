# TDD-免登录查询按IP限流

状态：已实现，未部署
档位：1（新增配置 `shop.gateway.rate-limit`；两个接口多一种 10429 应答）
关联：[TDD-美业顾客预约后端补齐](TDD-美业顾客预约后端补齐.md) §4 · [美业-任务清单](美业-任务清单.md) 6.2 · [支付服务-安全规范](支付服务-安全规范.md) §4.5
创建：2026-12-24 · 最后更新：2026-12-24

顾客预约页的「查时段」「技师名单」不用登录就能查，也没有上限。预约页上线前要让同一个来源不能一直刷。做成网关里通用的一层，别的免登录接口以后加一行配置就有。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 同一个 IP 在时间窗内超过上限就拒绝，回既有的 10429；窗口滑过又能查 | `PathRateLimitFilter`，计数用现有的 `RateLimiter` |
| AC2 | 各个 IP、各个地址分开计；没列的地址不限 | 同上 |
| AC3 | 客户端自己带的 `X-Forwarded-For`、直连时带的 `X-Real-IP` 换不来额度；换地址编码、换 `HEAD` 也不行 | `ClientMeta#clientIp`；按 Spring MVC 的路径模式比，不分方法 |
| AC4 | 认不出客户端时，不把所有人算成反代的同一个 IP | `ClientMeta#isInternalAddress`，放行并留日志 |
| AC5 | 默认只挂两个美业接口；单条上限能用环境变量改，整个能关掉 | `application.yml`、`GatewayProperties.RateLimit` |
| AC6 | 装在真实认证链上，被拒的应答带跨域头，预检不计数 | `PathRateLimits`，排在 CORS 之后、令牌认证之前 |

**孤立项**：无。

## §1 现状与影响面

- **计数**：`RateLimiter` 只有 `InMemoryRateLimiter` 一个实现，进程内滑动窗口，被拒的不计数。**各实例不共享**，开 N 个实例，实际上限是 N 倍。
- **超限回什么**：一般是 HTTP 200、`code=10429`「操作太频繁，请稍后再试」。只有立牌付款页那个接口发真的 429，因为付款页按状态码区分。这里照一般做法，不加新码、新词条。
- **取 IP**：全仓只有 `ClientMeta` 读转发头，有测试守着。对端是本机或私网时认 `X-Real-IP`，否则认对端地址；`X-Forwarded-For` 从来不读。
- **反代**：公网先到 201，201 用 `$remote_addr` 覆写 `X-Real-IP`；166 和去 81 的那一段原样往下传。
- **不受影响**：没列在配置里的接口；要登录的接口；`/internal`。

## §2 方案

### 规则

1. 计数的主体是「地址 + 客户端 IP」。带了登录令牌也一样计。
2. 默认两个接口都是每个 IP 每分钟 60 次。查时段换一天或换一位技师就是一次，一个人一分钟十几次算多；同店 Wi-Fi、同一家电信商的手机会共用一个 IP，所以留了几个人同时用的余量。
3. **认不出客户端就放行**：反代漏写 `X-Real-IP`，或写的仍是内网地址，结果都是内网地址，这时计数会把全部顾客一起挡住。放行时每 10 分钟记一行 `gateway.rate_limit_skipped`。内网直接访问因此不受限。与 `OtpSendGuard` 取不到 IP 时放行是同一个取舍。
4. **计数出错时怎么办**：现在计数在内存里，没有外部存储，不存在「存储连不上」。仓库里用 `RateLimiter` 的地方都不接它的异常，这里也不接：将来换成 Redis 而 Redis 出错时，请求会失败，等于拒绝。换的时候要重新定这一条。
5. 被拒时一个时间窗记一行 `gateway.rate_limited`，带 IP；每次被拒的请求在访问日志里都有业务码 10429。

### 契约变更

- 端点：不新增。`POST /mp/x/beauty/availability/list`、`GET /mp/x/beauty/staff/list` 会回 10429。
- 配置：

| 配置 | 环境变量 | 默认 |
|---|---|---|
| `shop.gateway.rate-limit.enabled` | `SHOP_RATE_LIMIT_ENABLED` | `true` |
| 查时段的 `limit` | `SHOP_RATE_LIMIT_BEAUTY_AVAILABILITY` | `60` |
| 技师名单的 `limit` | `SHOP_RATE_LIMIT_BEAUTY_STAFF` | `60` |
| 可约项目清单的 `limit`（随 [TDD-美业顾客可约项目清单](TDD-美业顾客可约项目清单.md) 加） | `SHOP_RATE_LIMIT_BEAUTY_SERVICE` | `60` |

- 库表、权限码、词条：无。

**加一个接口**：在 `application.yml` 的 `shop.gateway.rate-limit.rules` 下加一行 `- { path: /mp/…, limit: 60 }`。`path` 可以用路径模式（`/mp/x/beauty/store/**`，模式下的地址共用一份额度），`window` 不写是一分钟。上限或时间窗写成 0、负数，启动就失败。只对网关的认证链生效：`/mp`、`/biz`、`/ops`、`/pay-ops`，以及 `/common`、`/public/standee` 等公共地址（清单见 `PublicGatewayChain`）；别的前缀写了没用。

### 美业独立部署时

同样生效。顾客的入口 `/mp/x/beauty/**` 一直在宿主里，经过宿主的网关；独立的美业进程只开 `/internal/beauty/**`，其余一律拒绝。绕过宿主直接调内部接口的不经过这一层，那边靠服务密钥。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-gateway/…/gateway/core/security/PathRateLimitFilter.java` | 按路径与 IP 计数，超限写 10429 |
| 新增 | `shop-gateway/…/gateway/core/security/PathRateLimits.java` | 装进各条链；关掉时一条链都不多东西 |
| 修改 | `shop-gateway/…/core/config/GatewayProperties.java` | `rateLimit` |
| 修改 | `shop-gateway/…/core/security/SpringSecurityAdapter.java`、`PublicGatewayChain.java`、`GatewaySecurityConfiguration.java` | 接上 |
| 修改 | `shop-base-auth/…/auth/ClientMeta.java` | 判断内网地址的方法改成公开 |
| 修改 | `shop-app/src/main/resources/application.yml` | 两条默认规则 |

### 计划

1. 过滤器与配置（AC1–AC4）。
2. 装进认证链，写默认规则（AC5、AC6）。
3. 一起编译，跑相关测试。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `PathRateLimitFilterTest#thirdRequestWithinTheWindowIsRefused` |
| AC2 | `PathRateLimitFilterTest#eachAddressAndEachPathHasItsOwnQuota` |
| AC3 | `PathRateLimitFilterTest#forgedForwardedForDoesNotBuyMoreQuota`、`#directClientCannotForgeRealIp`、`#encodedPathAndHeadShareTheQuota` |
| AC4 | `PathRateLimitFilterTest#requestsWithoutAClientAddressDoNotShareOneQuota`、`ClientMetaTest#internalAddressMeansTheClientIsUnknown` |
| AC5 | `PathRateLimitFlowTest#onlyTheThreeBeautyQueriesAreLimitedByDefault`、`PathRateLimitOffTest` |
| AC6 | `PathRateLimitFlowTest#refusesOnTheRealChain` |

2026-12-24 本机，都通过：`PathRateLimitFilterTest` 6、`PathRateLimitFlowTest` 2、`PathRateLimitOffTest` 1、`GatewayEndClosedTest` 1、`ClientMetaTest` 5、`InMemoryRateLimiterTest` 7、`StandeeOrderControllerTest` 5、`ClientIpSingleSourceTest` 1、`ArchitectureTest` 36（跳过 1）。装上下文的三类用 H2 跑。

**没验证的**：没经过真的 201、166 反代；测试宿主没装美业插件，链上放行的请求后面是 404，只证明没被限流拦。

## §6 对账二 · 设计 → 实现

与设计一致。

## §9 遗留

- 计数不跨实例。真要按总量限，得换 Redis 实现。
- 计数器与登录、验证码共用一个，键超过 10 万会整表清掉。现在的量到不了；公开接口的访客多起来后要分开。
- IPv6 按整个地址计，同一段里换地址能换额度。现在的入口只听 IPv4。

## §10 上线

跟下一个后端包，没有脚本。上线时在现场核对：

1. **201 上每个对外域名都覆写了 `X-Real-IP $remote_addr`**。仓库里只有 `nearshop` 的配置，`twpay` 那份没有，要看实机。漏了这条就等于没限流。
2. 201 前面如果还有负载均衡或 CDN，`$remote_addr` 是它的地址：内网地址会放行，公网地址会把所有人算成一个，后一种必须先配 `set_real_ip_from`。
3. 166 只能从 201 访问。它原样传 `X-Real-IP`，能直接连到 166 的人可以伪造。
4. 上线后从手机查一次时段，日志里没有 `gateway.rate_limit_skipped`。
