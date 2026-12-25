# TDD-独立服务公共骨架

> 状态：公共件与范围内的替换已完成（2026-12-25），未部署；餐饮、美业插件内的替换按 §3 交给各自会话；错误码是否对齐待用户定
> 关联需求：公共组件提取第 6 批（S1–S4、L1、§5 第 4 条），用户 2026-12-25 口头要求并行启动
> 档位：1（商城接入服务新增响应头与访问日志；错误码对照待定）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 三个独立服务的安全链收成一份，放行面与状态码不变 | `InternalServerSecurity` |
| AC2 | 访问日志一种挂法，商城接入补上 | `ApiAccessLogFilter.registration` |
| AC3 | 内部接口的业务拒绝不再每个 Controller 写一份，专用状态可保留 | `InternalFailureStatus` 注解 + `InternalFailureAdvice` |
| AC4 | 范围签名出站、入站各一个类，签名逐字节不变 | `SystemScopeSigningInterceptor`、`SystemScopedInternalCalls` |
| AC5 | 运营登录限流语义相同才换 | 语义不同，不换（§2.4） |
| AC6 | 内部接口「先验令牌，再定 400 / 500」的处理器不再各写一对 | `TokenFirstInternalEndpoint` 父类（§2.6） |
| AC7 | 换掉的重复写法不再长回来 | `ArchitectureTest.serviceSkeletonIsNotCopied` + `backend/known-service-skeleton-copies.txt` |

## §1 现状与影响面

- 餐饮、美业、商城接入三份安全配置主体相同，差别有三处：美业多放行两个任务端点（令牌由任务端点自己验）；餐饮放行容器错误派发，并在令牌之后再验范围凭证。
- **美业与商城接入没有放行错误派发**，所以令牌正确时，控制器之外产生的 404、500 对外也是 401。控制器自己返回的状态不受影响。本批保持原样。
- 餐饮 46 个 Controller 的 `BizException` 处理器归并后是 17 种对照。

## §2 方案

### 2.1 契约变更

- 商城接入服务：所有响应带 `X-Request-Id`（健康检查除外），产生 `api.access` / `api.slow` 日志。读的是现有配置键 `shop.obs.access-log`、`shop.obs.slow-ms`、`shop.obs.exclude`，默认值同餐饮、美业。
- 端点、库表、权限码、i18n、错误状态码：无变化。

### 2.2 安全链

`InternalServerSecurity.protect("/internal/<服务>/**", token)`，再按需 `openHealth()`、`open(路径…)`、`openErrorDispatch()`、`afterAuthorization(过滤器)`。约束写在类里：前缀只能是单个内部服务；放行路径不收通配符；前缀规则排在放行名单之前，名单里误写了前缀下的路径也仍要令牌；没有「不校验」的选项。

### 2.3 签名类放在 `shop-base`

总方案说 Web 与安全骨架放 `shop-base-auth`。这两个类例外：它们依赖的 `FoodScopeCredentials`、`InternalServiceResponses` 都在 `shop-base`，使用方 `commerce-channel`、`retail-commerce`、`food-commerce` 都不依赖 `shop-base-auth`，放过去会把 Spring Security 自动装配带进这三个模块。

三处校验收成同一个类型之后，同一进程里会有多个实例、密钥各不相同，**注入必须按 Bean 名**，按类型的条件装配也要改成按名。零售已加 `@Qualifier` 与测试。

餐饮 `FoodScopeSigningInterceptor` 不并入：它按当前登录人的主体、门店签，规则不同。

### 2.4 `OpsLoginGuard` 不换

| 项 | `OpsLoginGuard` | 公共 `RateLimiter`（`InMemoryRateLimiter`） | 换了会怎样 |
|---|---|---|---|
| 窗口 | 15 分钟滑动，刚好满 15 分钟仍算在内 | 滑动，刚好满窗口就移出 | 边界早 1 毫秒解锁 |
| 计什么 | 只计失败 | `peek` 加失败时 `tryAcquire`，可做到只计失败 | 相同 |
| 成功后 | 清帐号，不清 IP | `reset` 帐号键即可 | 相同 |
| 满额之后的失败 | 仍记，每个键最多留 20 条 | 不记，帐号键最多 5 条 | 并发撞库时一批请求同时通过检查，旧的会把超出的失败也记下，锁得更久；新的较早解锁 |
| 键数上限 | 自己 5 万，满了全清 | 全站共用 10 万，先清一天前的，仍满则全清 | 短信、取货核验等别处的键灌满时，会顺带清掉运营登录的失败记录 |
| 重启 | 不保留 | 不保留 | 相同 |

其中两条会让原来被拒的登录变成放行，所以不换。

### 2.5 错误码对照（待用户决定，代码未改）

「现在」取自餐饮 46 个处理器对全部 441 个错误码的实际输出。下面是**保留各接口专用状态、只把其余的改用公共映射**时会变的 16 个：

| 错误码 | 现在 | 公共映射 | 现在就已经不是 500 的接口 |
|---|---|---|---|
| `PRICING_OWNER_UNSUPPORTED` | 500 | 503 | 503：退菜查询、收款台、菜单渠道价、算价来源、结帐、下单、取餐核验、试算、权益、未付取餐、赠送、并拆单、恢复、维护；422：退菜、退菜审批 |
| `RESOURCE_DEPENDENCY_UNAVAILABLE` | 500 | 503 | 见注 |
| `CHECKOUT_DEPENDENCY_UNAVAILABLE` | 500 | 503 | 见注 |
| `STORE_ONLINE_PAY_NOT_OPEN` | 500 | 503 | 见注 |
| `ENTITLEMENT_FEATURE_UNAVAILABLE` | 500 | 503 | 503：权益；422：生产扣料 |
| `MEMBER_GUEST_UNAVAILABLE` | 500 | 503 | 见注 |
| `PAY_MODE_NOT_SUPPORTED` | 500 | 503 | 503：取餐核验 |
| `CHECKOUT_QUOTE_STALE` | 500 | 409 | 见注 |
| `CHECKOUT_CONFIRMATION_REQUIRED` | 500 | 409 | 见注 |
| `CHECKOUT_OPERATION_REJECTED` | 500 | 409 | 见注 |
| `MANAGED_SERVICE_COMPLETION_BLOCKED` | 500 | 409 | 见注 |
| `ORDER_PAY_AT_COUNTER` | 500 | 409 | 见注 |
| `CHECKOUT_UNSUPPORTED_SELECTION` | 500 | 422 | 见注 |
| `BEAUTY_SEARCH_INCOMPLETE` | 500 | 422 | 见注 |
| `MEMBER_CODE_INVALID` | 500 | 400 | 见注 |
| `MEMBER_ACCOUNT_REQUIRED` | 500 | 404 | 404：下单、试算 |

注：另有五个接口的默认值不是 500 或少认一个基本码，直接换公共映射会变得更多：

| 接口 | 现在 | 换公共映射后 |
|---|---|---|
| `InternalCheckGiftController`、`InternalCheckRegroupController` | 没列出的 421 个码都是 409 | 变 500 |
| `InternalDiningTransactionRecoveryController`、`InternalFoodMaintenanceController` | 除参数错误 400 外全是 503 | 421 个变 500；`FORBIDDEN` 403、`NOT_FOUND` 404、`CONFLICT` 409 |
| `InternalUnpaidPickupController` | `FORBIDDEN` 是 500 | 403 |

**对调用方的影响**：餐饮宿主侧至少 9 个 `Remote*Service` 把 503 一律还原成 `PRICING_OWNER_UNSUPPORTED`，把 409 一律还原成 `CONFLICT`；没带错误码头的接口，对方分不出是哪一个。所以直接对齐后，「依赖不可用」会显示成「算价方不支持」，「要去柜台付款」会显示成「数据冲突」。

**建议先保留现状**（`base = BASIC`，46 个接口逐码等价）。要对齐的话，应先让这些接口带错误码头、调用方按错误码名还原，再改状态。没有逐条追查这 16 个码在每个接口里是否真的会抛出。

### 2.6 `TokenFirstInternalEndpoint` 是父类，不是 advice

8 个内部接口各有一对相同的处理器：请求体读不懂给 400，未预料的异常给 500，都先验令牌。收成父类而不是 advice，是因为宿主里 `CommerceAccessErrors`、`PayBizExceptionHandler` 也是最高优先级且不限范围，改成 advice 后先后不确定；父类里的处理器仍算控制器自己的，优先级与原来完全相同。处理器方法不能是 `final`：控制器被代理时会读到空的令牌。

## §3 替换进度

| 项 | 数什么 | 总数 | 已换 | 保留 | 插件待换 |
|---|---|---|---|---|---|
| S1 | 独立服务的内部安全链 | 3 | 1 | 0 | 2（餐饮 1、美业 1） |
| L1 | 访问日志登记 | 4 | 2（商城接入原来漏登记） | 0 | 2（餐饮 1、美业 1） |
| S2 | 带本地异常处理器的内部 Controller | 68 | 8 | 17 | 43（餐饮） |
| S3 | 范围签名的签发与校验类 | 9 | 5 | 2 | 2（餐饮） |
| S4 | 自写的失败次数限流 | 1 | 0 | 1 | 0 |

保留的原因：

| 位置 | 原因 |
|---|---|
| S2 `InternalCustomerIdentityController`、`InternalPersonnelOperatorController` | 请求体读不懂直接给 400，不先验令牌；换了会变 401 |
| S2 `InternalMallProviderController`、`InternalPlatstoreHostController` | 转换的是 `MallException`、`ResponseStatusException`，前者还带响应体，后者兜底是 503 |
| S2 `InternalReportQueryController`、`InternalReportExportController`、餐饮 2 个报表 Controller | 已经共用 `ReportServiceResponses.error`，对照表不同 |
| S2 餐饮 `InternalCatalogController`、`InternalMenuController`、`InternalSalesRestrictionController` | 同时自己接 `RuntimeException`，会抢在公共 advice 之前 |
| S2 美业 6 个 Controller | 只把请求体读不懂转成 400，没有业务拒绝的对照；换成父类会多接走 `RuntimeException` |
| S3 餐饮 `FoodScopeSigningInterceptor` | 按当前登录人签，不是系统身份 |
| S3 餐饮 `FoodScopeVerificationFilter` | 全服务的入站验签，要比对主体、门店、操作人 |
| S4 `OpsLoginGuard` | §2.4 |

不计入：各端出口、回调、打印、支付转发的安全链，对外接口的本地处理器（如 `ChannelInboundCallbackController`、`StandeeOrderController`），用途不同。

守门按文件记存量，只许变小。插件替换后要把 `known-service-skeleton-copies.txt` 里对应的行改小或删掉。

## §5 验收

| AC | 测试 |
|---|---|
| AC1 | `CommerceSecurityChainSnapshotTest`（先在旧实现上录，换后逐行相同）、`InternalServerSecurityTest`；餐饮、美业的新旧对照测试已交给对应会话 |
| AC2 | `CommerceSecurityChainSnapshotTest#accessLogCoversRejectedRequestsAndSkipsHealthChecks`、`ApiAccessLogFilterTest`、`ObsWiringTest` |
| AC3 | `InternalFailureAdviceTest`；46 个 Controller 逐码对照 `FoodFailureStatusParityTest` 已交给餐饮会话 |
| AC4 | `SystemScopeSigningInterceptorTest`（样例取自旧四个拦截器的真实输出）、`SystemScopedInternalCallsTest`、`ScopeSignedRoutesTest`、`RetailChannelOrderInternalSecurityTest`、`RetailInternalCallsWiringTest` |
| AC5 | 未改代码 |
| AC6 | `TokenFirstInternalEndpointTest`；8 个接口原有的 `*ApiTest` 一行未改 |
| AC7 | `ArchitectureTest` |

## §6 没收的

- 餐饮、美业插件内的替换：交给各自会话；保留项见 §3。
- 美业与商城接入的错误派发没放行（§1）：要不要改由用户定，改了状态码会变。
