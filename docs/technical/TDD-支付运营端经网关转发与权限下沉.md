# TDD · 支付运营端经网关转发、权限在支付服务内判

状态：方案（2026-11-20 整理，待用户确认）；未实现。
关联：[TDD-支付中心运营页面](TDD-支付中心运营页面.md)、[ADR-060](ADR/ADR-060-网关层独立模块与鉴权不进路由网关.md)（本方案修订其第 3、5 条在支付服务上的适用）、`TDD-网关层与统一权限-五层架构对齐.md` §2.12（在网关分支 `feat/gateway-layer-20261118` 与发布线上）。

## 一句话

运营端的支付接口改经 ai-shop 网关转发：**网关只管登录**（没有有效运营会话就拦在门外），把令牌原样转给支付服务；**支付服务在过滤器里调 ai-shop 的统一认证接口**，拿到操作人、角色、权限码与数据范围，权限在支付服务内部判。

## §0 用户的决定（2026-11-20，原话整理）

1. 支付部分运营端的权限在支付服务内部进行。
2. 运营的网关只把 token 传给微服务。
3. 支付微服务拿到 token 后，在过滤器中调用统一的认证方式来进行权限配给。

讨论过程中比较过的另两种做法与取舍：网关逐接口判权（ADR-060 定稿的做法，规则要和 near-pay 的 322 个接口同步）、Spring Cloud Gateway 做入口聚合（要先改父 pom 并验证与 Boot 4.0.7 兼容）。本方案不引入新框架，复用现有网关模块与 near-pay 现有的过滤器。

## §1 现状（near-pay `develop/s1` `fa708146c`；ai-shop 发布线 `release/v2-paycenter-20261120`）

```
运营端前端（支付中心）──/oms-api/pay-ops/v2/**──▶ nginx(166) ──▶ near-pay :18093 /pay-ops/v2/**
                                                             │
                     AiShopOpsSessionFilter（/pay-ops/*，order -100）
                       └ AiShopOperatorClient：GET {near-pay.ops.ai-shop.base-url}/ops/auth/me（每个请求一次，无缓存）
                       └ LoginUser.operator(staffNo, realName, roles, perms, DataScopeSpec)
                     OpsSessionAuthenticator（PortalFace.OPS）→ PortalPrincipal
                     @payPerm.can(code) = 宿主 perms 匹配 ∪ pay_permission_mapping（SY03，按角色映射）
                     数据范围 = pay_data_scope_grant（SY04，DataScopeService.effective）
```

| 项 | 现状 | 问题 |
|---|---|---|
| 入口 | nginx 把 `/oms-api/pay-ops/v2/` 直连 near-pay，对公网可达 | 不经 ai-shop；安全全靠 near-pay 自己的过滤器（11-19 免认证密钥直录事故即出在这条路径） |
| 认证 | 每请求回调 ai-shop `/ops/auth/me`，2 s 连接 / 3 s 读超时，无缓存 | `/ops/auth/me` 是给运营端页面用的接口，不是服务间契约；每请求多一跳 |
| 权限码来源 | ai-shop 下发的 perms **并集** near-pay 自己的 SY03 映射 | 同一个人在两边可能得出不同结论；授权要在两处配 |
| 数据范围 | near-pay SY04 授权表；ai-shop 下发的商户 / 社区 / 网点字段另成一套 | 两套范围，口径不一 |
| ai-shop 网关 | 运营端认 `/ops`、`/pay-ops` 两个前缀；`/pay-ops/v2` 在 ai-shop 进程里没有入口 | 支付中心的请求根本不进 ai-shop |

## §2 方案

### 2.1 目标链路

```
运营端前端 ──/ops-shop-v2/ops/pay-ops/v2/**──▶ nginx ──▶ ai-shop v2（网关，运营端链）
   ① 认证：令牌必须是有效的运营会话，否则 401（不判任何权限码）
   ② 透传：/ops/pay-ops/v2/{rest} → {支付服务地址}/pay-ops/v2/{rest}
           原样带 Authorization、Content-Type、Accept、Accept-Language、X-Request-Id；请求体与响应原样（含上传、文件流、状态码与 near-pay 包体）
                                   │
                                   ▼
near-pay /pay-ops/v2/**
   ③ AiShopOpsSessionFilter：取 Bearer → 调「统一认证接口」→ LoginUser（短缓存）
   ④ @payPerm.can(code)：只认统一认证接口给的权限码（去掉 SY03 并集）
   ⑤ 数据范围：见 2.5
```

### 2.2 统一认证接口（ai-shop 提供，服务间契约）

现在 near-pay 调的是页面接口 `/ops/auth/me`。改为一个专门给服务用、字段稳定的接口：

```
GET /internal/auth/v1/operator          （仅内部：nginx deny /internal/、安全组；带进程凭据 X-Internal-Token）
Authorization: Bearer <运营端令牌>
X-Auth-Namespace: pay:                  （只回这个前缀的权限码，控制体积）

200 {"code":0,"data":{
  "staffNo":"S001","realName":"…","status":"ACTIVE","roles":["FINANCE"],
  "perms":["pay:merchant:view","pay:refund:review", …],   // 已按角色展开、按前缀筛过；超管为 ["*"]
  "dataScope":{"all":false,"merchantNos":[…],"communityNos":[…],"pickupNos":[…]},
  "permVersion":"r42-1732080000",                          // 角色或授权变化时变
  "expiresAt":1732083600000                                // 会话到期
}}
401 令牌无效或已过期；403 进程凭据不对
```

- 实现在 ai-shop 网关模块的运营端认证包里，复用现有会话存储与 `perm` 解析，不改业务入口（网关与业务脱耦的约定）。
- **过渡**：接口上线前 near-pay 继续调 `/ops/auth/me`，返回字段是新接口的子集，near-pay 的解析两边都认。
- 体积：只回 `pay:` 前缀，现有约 76 个码，约 2 KB；不受请求头上限影响（这是响应体）。

### 2.3 ai-shop 网关：登录校验 + 透传

| 项 | 做法 |
|---|---|
| 入口 | 运营端链新增 `/ops/pay-ops/v2/**`；落在 v2 现有的 nginx 规则 `/ops-shop-v2/ops/` 下，**nginx 不改** |
| 认证 | 走运营端现有 Spring Security 链，只要求 `authenticated()`；不做逐接口判权，该前缀不进资源索引与提前判权（`shop.gateway.ops.precheck` 对它不生效） |
| 转发 | 新增 `PassThroughInvoker`（`gateway.core.proxy`，继承 `AbstractServiceInvoker`）：请求体流式转发（上传上限与 near-pay 一致，附件 5 MiB + 余量，设 8 MiB）；响应状态码、`Content-Type`、`Content-Disposition`、包体原样回写，不包统一包体、不改写错误。现有 `HttpProxyInvoker` 只转 JSON、会包一层、会吞错误码、不传 `Authorization`，不适用 |
| 下游地址 | `shop.services.targets.PAY`；.80 上为 `http://127.0.0.1:18093`（`nearpay-fwd` 转 166:18093） |
| 头 | 只带白名单头；去掉 `Cookie`、`Host`、逐跳头；补 `X-Forwarded-For`、`X-Request-Id`；签名上下文（S 期）照常附带，near-pay 维持 observe |
| 超时 | 连接 3 s、读 30 s（进件提交、渠道调用较慢） |
| 开关 | `shop.gateway.ops.pay-ops-proxy.enabled`（默认 false）；关时该前缀 404 |
| 日志 | 方法、路径模板、操作人、下游状态码、耗时；不记请求体与 `Authorization` |

### 2.4 near-pay：过滤器调统一认证、权限只认 ai-shop

| 项 | 做法 |
|---|---|
| 认证接口 | `AiShopOperatorClient` 改调 `/internal/auth/v1/operator`（带 `X-Internal-Token`、`X-Auth-Namespace: pay:`），新配置 `near-pay.ops.ai-shop.identity-path`，缺省仍 `/ops/auth/me` 以便过渡 |
| 缓存 | 按令牌的 SHA-256 缓存 `LoginUser`，有效期取 `min(30 s, expiresAt)`；下游判权失败、ai-shop 回 401 时立即失效。回答「每次都调影响性能」：同一会话 30 秒内只调一次 |
| 权限码 | `PayPermissionEvaluator.can` 改为只认宿主码（`Permissions.matches(hostPerms, code)`），**去掉与 `pay_permission_mapping`（SY03）的并集**；开关 `near-pay.ops.permission-source=host|host+mapping`，先 `host+mapping` 上线、观察日志确认没有只靠映射通过的请求后切 `host` |
| `/me/access` | 权限部分改为宿主码按前缀筛；仍只用于按钮显隐 |
| SY03 页面 | 切到 `host` 后在 near-pay 运营端隐藏；表保留一个发布周期 |
| 入口收口 | 支付中心切到网关并稳定后，166 nginx 的 `/oms-api/pay-ops/v2/` 只留给 near-pay 自己的 `/oms` 页面；`/oms` 停用后删除这条转发 |

### 2.5 数据范围（待确认，见 §5 第 2 条）

两个选项：

- **A（推荐，先不动）**：数据范围仍由 near-pay 的 SY04 授权表决定，属于业务层的「这个人能看哪些商户」，与「能不能调这个接口」分开。ai-shop 下发的 `dataScope` 只做留痕。
- **B**：统一由 ai-shop 下发，near-pay 的 SY04 退役。需要 ai-shop 先有「运营人员 × 支付商户」的范围模型，目前没有。

### 2.6 前端

- 支付中心基址：`NEXT_PUBLIC_PAY_OPS_API_BASE=/ops-shop-v2/ops/pay-ops/v2`（`resolvePayOpsBase` 只收同源绝对路径，符合）。令牌仍是 ai-shop 运营端令牌，不变。
- 本地开发：ops-web 指向本机 ai-shop，ai-shop 的 `shop.services.targets.PAY` 指向本机 near-pay 或 mock。

## §3 上线步骤与回退

| 步 | 动作 | 谁 | 回退 |
|---|---|---|---|
| 1 | ai-shop：`PassThroughInvoker`、`/ops/pay-ops/v2/**` 路由（开关关）、统一认证接口；发 v2 | 本仓库 | 开关关即 404，前端仍走旧地址 |
| 2 | 开开关；支付中心前端换基址发版；31 个页签与写操作在测试商户上走一遍 | 本仓库 | 前端基址改回 `/oms-api/pay-ops/v2` |
| 3 | near-pay：认证改调统一接口 + 缓存；`permission-source=host+mapping`，加「只靠映射通过」的日志 | RobinWu | 配置改回 `/ops/auth/me` |
| 4 | 观察一周无「只靠映射通过」后切 `host`；隐藏 SY03 页面 | RobinWu + 用户 | 切回 `host+mapping` |
| 5 | `/oms` 停用后删 166 nginx 的 `/oms-api/pay-ops/v2/` 直连 | 运维 | 恢复 nginx 配置 |

各步独立可回退；步 1–2 不依赖 near-pay 改动（near-pay 现在就认 ai-shop 令牌）。

## §4 对既有决定的影响

- **ADR-060 第 3 条**（认证与鉴权在网关层做一次、微服务不认终端令牌）：对支付运营端改为「网关只认证、支付服务认终端令牌并经统一认证接口取权限」。第 5 条（链接权限入库）不适用于 `/ops/pay-ops/v2/**`。需在 ADR-060 增补修订说明。
- **TDD-网关层 §2.12「直连现在不动」**：本方案即其「重新评估」。
- **ADR-045**（支付内部入口只识别不拒绝）：不受影响，本方案走运营端链，不走 `/internal/pay/v1`。
- **已做的网关逐接口判权**（运营端提前判权、`sys_api_resource`、B 端同构）：对本前缀不启用；其余前缀维持原状，是否保留另议。
- **支付中心 P5 新登记的 6 个权限码**：照旧在 ai-shop 角色里授予，near-pay 通过统一认证接口拿到。

## §5 待确认

1. 统一认证接口用新的内部接口 `/internal/auth/v1/operator`，还是先继续用 `/ops/auth/me` 只加缓存（少一处 ai-shop 改动，但页面接口变成服务契约）。
2. 数据范围走 2.5 的 A 还是 B。
3. SY03 退役的时间点与谁来确认「没有只靠映射通过的请求」。
4. near-pay 改动排期（与 RobinWu 对齐；他手上还有 V132 与修复二待发）。

## §6 测试对账

| 验收 | 测试 |
|---|---|
| 无会话请求 `/ops/pay-ops/v2/**` 在网关回 401，下游无请求 | 网关集成测试（桩下游计数为 0） |
| 有会话请求原样到达下游：方法、路径、查询串、`Authorization`、请求体字节一致 | `PassThroughInvokerTest`（桩 HttpServer 记录） |
| 下游 409 `VERSION_CONFLICT`、403、文件流、multipart 上传原样回到终端 | 同上，逐类一条 |
| 开关关时 404 | 网关测试 |
| 统一认证接口：有效令牌回本人 `pay:` 码；超管回 `*`；过期令牌 401；无进程凭据 403 | ai-shop 接口测试 |
| near-pay：缓存命中不再回调；401 失效；`host` 模式下只靠映射的码被拒 | near-pay 仓库单测（RobinWu） |
| 前端：基址改为网关路径后接口测试不变 | `client.test.ts` 加一条基址用例 |
| 线上：支付中心 31 个页签可用、测试商户写操作成功、无权角色在 near-pay 回 403 | v2 走查记录 |

## §7 执行步骤（按 §5 推荐项排；改选项时相应调整）

### 阶段 0 · 准备（本仓库）

| # | 动作 | 完成标志 |
|---|---|---|
| 0.1 | 从 `release/v2-paycenter-20261120` 开分支 `feat/pay-ops-gateway-passthrough`，新工作树 `~/work/ai-shop-payops`；合入 `feat/ops-pay-center-menu`（含 P5）与最新 `origin/main` | 分支建好、无冲突，前端测试与 `tsc` 通过 |
| 0.2 | 根目录 `npm ci`；本机 MySQL 起好，`COMMERCE_MYSQL_*` 就绪 | pre-push 能跑到后端测试 |

### 阶段 1 · ai-shop 后端

| # | 动作 | 测试 |
|---|---|---|
| 1.1 | `gateway.core.proxy.PassThroughInvoker`：流式请求体（上限 8 MiB）、白名单请求头（含 `Authorization`）、响应状态码与包体原样、连接 3 s / 读 30 s | `PassThroughInvokerTest`（桩 HttpServer）：方法、路径、查询串、`Authorization`、请求体字节一致；multipart；文件流与 `Content-Disposition`；下游 409 / 403 原样；超时回 504 |
| 1.2 | 运营端链挂 `/ops/pay-ops/v2/**`：只要求已登录；不进资源索引与提前判权；开关 `shop.gateway.ops.pay-ops-proxy.enabled`（默认 false）；目标 `shop.services.targets.PAY` | 网关集成测试：无会话 401 且下游计数 0；开关关 404；开关开后转发 |
| 1.3 | 统一认证接口 `GET /internal/auth/v1/operator`：校验 `X-Internal-Token`，按 `X-Auth-Namespace` 筛码，回 §2.2 的字段 | 接口测试：本人 `pay:` 码；超管 `*`；过期令牌 401；缺进程凭据 403 |
| 1.4 | 重跑 `EndpointSnapshotTest`、`SecurityChainSnapshotTest`，更新基线；权限对齐测试 | 快照差异只有新增的两条入口 |

### 阶段 2 · 前端

| # | 动作 | 测试 |
|---|---|---|
| 2.1 | `client.test.ts` 加网关基址用例；`.env.local.example` 写明 v2 取值 `/ops-shop-v2/ops/pay-ops/v2` | ops-web 全量测试通过 |
| 2.2 | 构建 v2 前端包时带 `NEXT_PUBLIC_PAY_OPS_API_BASE=/ops-shop-v2/ops/pay-ops/v2` | 产物里的基址正确 |

### 阶段 3 · 本机联调

| # | 动作 | 完成标志 |
|---|---|---|
| 3.1 | 本机起 ai-shop（ops）+ near-pay（或桩），`shop.services.targets.PAY` 指本机 | 浏览器里支付中心经网关打开商户、进件、订单三个页签；附件上传与预览可用 |
| 3.2 | 拿无支付权限的运营账号访问 | near-pay 回 403、页面给出无权提示；无会话时网关回 401 |

### 阶段 4 · 提交与评审

| # | 动作 |
|---|---|
| 4.1 | 提交、推送、开 PR（目标 main）；PR 写明开关默认关、near-pay 无需同步改 |

### 阶段 5 · 上线 v2（.80，先拉取合并再发布）

| # | 动作 | 回退 |
|---|---|---|
| 5.1 | 备份 `run.sh` 与环境文件；配置 `shop.services.targets.PAY=http://127.0.0.1:18093`、开关 false；换后端包、重启 | 换回旧包 |
| 5.2 | 开关改 true、重启；`curl` 无令牌应 401 | 开关改回 false |
| 5.3 | 换前端包（新基址）；31 个页签逐个打开；在测试商户上做一次写操作（收款策略改后复原） | 前端 `current` 指回上一版 |
| 5.4 | 观察 3 天：网关日志里 4xx/5xx、耗时；near-pay 日志无异常 401 | 同 5.3 |

### 阶段 6 · near-pay（RobinWu，与他对齐排期后执行）

| # | 动作 | 回退 |
|---|---|---|
| 6.1 | `AiShopOperatorClient` 支持 `near-pay.ops.ai-shop.identity-path` 与 `X-Internal-Token`；按令牌哈希缓存 30 s，401 立即失效 | 配置改回 `/ops/auth/me` |
| 6.2 | `PayPermissionEvaluator` 加 `near-pay.ops.permission-source=host\|host+mapping`，先 `host+mapping`，记录「只靠映射通过」的请求 | — |
| 6.3 | 配置指向 ai-shop 的 `/internal/auth/v1/operator`，发布 | 同 6.1 |
| 6.4 | 观察一周，无「只靠映射通过」后切 `host`，隐藏 SY03 页面；表保留一个发布周期 | 切回 `host+mapping` |

### 阶段 7 · 收口

| # | 动作 |
|---|---|
| 7.1 | ADR-060 增补修订说明（支付运营端：网关只认证、权限在支付服务内判） |
| 7.2 | near-pay `/oms` 停用后，删 166 nginx 的 `/oms-api/pay-ops/v2/` 直连（运维，先备份） |
| 7.3 | 更新交接文档与本 TDD §6 实现记录 |

## §8 实现记录

### 阶段 0–2（2026-11-20，分支 `feat/pay-ops-gateway-passthrough`，工作树 `~/work/ai-shop-payops`）

- **新增**：
  - `gateway.core.proxy.PassThroughInvoker`：透传型转发，继承 `AbstractServiceInvoker`。`route()` 造路由，`supports()` 只认它造的路由，因此不会被提前判权的调用列表误选。
  - `gateway.ops.PayOpsPassThrough`：前缀 `/ops/pay-ops/v2`，开关配置写在内部类里。
  - `portal.internal.OperatorIdentityEndpoint`：统一认证接口。
- **改动**：
  - `OpsGatewayEnd.operatorChain`：开关开时，把透传过滤器加到 `AuthorizationFilter` 之后。
  - 前端 `client.test.ts` 加了网关基址用例；`.env.local.example` 写明 v2 的取值。
- **偏差**：
  1. 统一认证接口放在 `ai.neargo.shop.portal.internal`（网关模块内），没有放 `gateway.ops`。原因是 `CommonPackageIsolationTest` 规定 `/internal` 端点只能在这个包，否则会被统一包体包住而不报错。
  2. 进程凭据用单独的配置 `shop.gateway.ops.identity.caller-token`，没有复用 `shop.services.internal-token`。后者是 ai-shop 调别人时出示的凭据，前者是别人调 ai-shop 时要出示的，方向相反，不该共用一个值。
  3. 接口内部复用 `OpsService.me()`：按与运营端认证链相同的口径取实时角色，临时放进安全上下文后调用。这样它与 `/ops/auth/me` 对同一个人逐字段一致，有测试钉住。
  4. 本机没有同源反代：`next.config` 没有配 rewrites，所以本机联调用桩服务的集成测试代替浏览器走查。真实 near-pay 的端到端要到阶段 5 在 v2 上验证。
- **测试**：
  - `PassThroughInvokerTest` 5 条：原样转发、409 原样回、multipart 与文件流、连不上回 502、只接手透传路由。
  - `PayOpsPassThroughTest` 3 条：未登录 401 且下游收不到；已登录、无任何支付码也照样转发并带原令牌；前缀之外的地址不受影响。
  - `PayOpsPassThroughOffTest` 1 条：开关关时 404。
  - `OperatorIdentityEndpointTest` 4 条：凭据 403；四种无效会话 401；与 `/ops/auth/me` 一致且按前缀筛码；筛码规则。
  - 架构包与网关包全量回归。

### 阶段 5–6 上线（2026-11-21 00:42–01:00 CST）

| 部件 | 现在 | 回退 |
|---|---|---|
| ai-shop v2 后端 | .80 `releases/shop-app-398f4a855.jar`（sha256 前缀 `72ee34016b9e9305`），标签 `gateway-payops-398f4a855`。包含 main 上 RobinWu 的 `7bb9bf944` 与 `6f72a56f1`：线上两次补丁换的 4 个收款类与本包 javap 逐条一致 | 复原 `run.sh.before-payops-398f4a855`、`ai-shop-all-v2.env.before-payops-398f4a855`，`./run.sh all restart`；旧包 `shop-app-b4335120a-biz-6f72a56f1.jar` 仍在 |
| v2 环境文件 | 加 `SHOP_GATEWAY_OPS_IDENTITY_CALLER_TOKEN`（随机值，未显示）、`SHOP_GATEWAY_OPS_PAY_OPS_PROXY_ENABLED=true` | 同上 |
| 运营端页面 | 166 `current → releases/gateway-398f4a855`（构建参数同上一版，另加 `NEXT_PUBLIC_PAY_OPS_API_BASE=/ops-shop-v2/ops/pay-ops/v2`） | `current` 指回 `releases/gateway-e86b5ddc0` |
| near-pay | 166 `pay-svc.jar` 换为补丁包（sha256 前缀 `cf59cb8913a44168`）：线上包（`2f1d7927fa009d96`，= near-pay `origin/main` `8805ce759`，4 个相关类 javap 一致）只换 `AiShopOperatorClient`（新增 `$Cached`）、`AiShopOpsIdentityConfiguration`、`pay-guard` 内 `PayPermissionEvaluator`，其余条目逐字节保留 | 复原 `pay-svc.jar.before-opsid-20261121`、`cloud.properties.before-opsid-20261121`、`secret.properties.before-opsid-20261121`，`docker restart nearpay-prod` |
| near-pay 配置 | `cloud.properties` 加 `identity-path=/internal/auth/v1/operator`、`cache-ttl=PT30S`、`permission-source=host+mapping`；凭据进 `secret.properties` | 同上 |

中断：v2 重启两次（00:49:52–00:51:25、00:52:29–00:53:57），near-pay 重启一次（00:54:34–00:55:28）；重启窗口内 nginx 记到的 5xx 全部在窗口内。

**线上测试（运营账号已登录的浏览器，经网关）**

- 不带令牌：网关回 401（ai-shop 包体），near-pay 收不到；`/internal/auth/v1/operator` 公网 404，166 本机不带凭据 403。
- 支付中心 33 个列表 / 字典接口经网关全部 200、业务码 0（含 P5 的转人工、渠道账户、适配器、支付方式）。
- 商户列表经网关 12.7 s、直连 13.4 s，响应字节相同：慢在 near-pay 查询本身，网关无可见开销（门店、渠道账户列表同样约 17 s）。
- 写：测试商户 `PM0E0F6CC8F7454D75` 收款策略，过期版本原样拿到 409 `VERSION_CONFLICT`；按原值保存成功（版本 1→2，内容仍为 `UNRESTRICTED`）。
- near-pay 回调统一认证接口 5 次（全 200），同期经网关的支付请求四十余次：30 秒缓存生效；不再调 `/ops/auth/me`；`[ops-identity]` 拒绝 0 次。

**未验证**：无支付权限账号在 near-pay 回 403（没有现成的低权限测试账号可登录）；进件附件预览（单测覆盖了文件流）；P5 新页面的写操作。

**上线中发现、与本次无关的问题**

1. near-pay → ai-shop 收款结果推送卡住 2 笔（`PYO261119081847541`、`PYO261120191330661`，商户 App 测试通道 1 元），每分钟重试、累计八百多次 403；**已于 2026-11-21 09:10 解决**。原因：两笔是旧格式（schemaVersion 1、不带门店号）的商户收款（`BIZ`），ai-shop 正式环境只有 `CHECKOUT` 来源绑定；在 `payment_collection_source` 补两行 `PRODUCTION/1/BIZ/1` 绑定后送达。与切 v2 无关（第一次推送就 403）。
2. near-pay 日志持续 `Payment display rebuild deferred for projection 830/834`（上线前 40 分钟 3000 次）。
3. 商户、门店、渠道账户列表在 near-pay 侧 13–17 秒。

**下一步**：观察一周 `[ops-perm] mapping-only` 日志，无记录后 `permission-source=host`、隐藏 SY03（§7 阶段 6.4）。

## §9 权限码补齐与自动对账（2026-11-21，用户：「先补码和自动测试」）

### 9.1 问题

线上验证只用了超管（`*`），按码放行/拒绝没有走过。静态核对（near-pay `feat/ops-identity-unified-20261120`）：

- near-pay `/pay-ops/v2` 共 270 个接口，除 `/me/access`（只读自己的权限）外都挂 `@PreAuthorize("@payPerm.can(…)")`，用到 73 个码。
- ai-shop 的角色授的是**功能点**（`sys_role_point` → `sys_function_point.perm_code`）。正式库 `pay:` 功能点只覆盖 53 个码，**near-pay 用到的码里有 27 个没有任何功能点**：除超管和 near-pay 自己的映射（SY03）外，谁都授不到。其中 12 个连 `Perms.java` 常量都没有；`pay:onboarding:read` 是 `pay:onboarding:view` 的笔误。
- 一周后切 `permission-source=host` 时，这些功能只剩超管能用。

### 9.2 改动

| 处 | 内容 |
|---|---|
| ai-shop `Perms.java` | 补 12 个码：`pay:audit:view`、`pay:channel-account:transfer`、`pay:channel-account:transfer:approve`、`pay:credential:view`、`pay:credential:approve`、`pay:member:view`、`pay:member:manage`、`pay:merchant:repair`、`pay:merchant:repair:approve`、`pay:permission:view`、`pay:permission:manage`、`pay:permission:approve` |
| ai-shop 迁移 `V686__pay_ops_action_points.sql` | near-pay 用到的每个码，**库里还没有任何功能点挂它时**补一个 `ACTION` 功能点（`ACT__PAY_<码>`，挂支付中心所在的 `OPS_FINANCE`）。授权只给 `SUPER_ADMIN`；不授给既有岗位（新增能力不默认授予，由运营在角色里勾）。只新增、可重复执行；正式库已有的功能点不动 |
| near-pay | `OpsNewebPayModificationController` 列表的 `pay:onboarding:read` → `pay:onboarding:view`，接口手册三处同步 |
| near-pay 测试 `OpsV2PermissionCoverageTest` | 用真实 `RequestMappingHandlerMapping` 枚举 `/pay-ops/v2` 全部接口：①除白名单 `/me/access` 外必须有 `@PreAuthorize`（方法或类上）；②表达式在「一个码都没有」时必须判拒；③「给齐它用到的码」时必须放行（没有永远拒绝的死表达式）；④用到的码集合必须等于登记文件 `docs/api/ops-v2-permission-codes.txt` —— 新接口漏挂、换码都会让测试失败 |
| ai-shop 测试 `PayOpsPermissionCodesTest` | 读 near-pay 登记文件的副本 `backend/shop-app/src/test/resources/contracts/near-pay-ops-v2-permission-codes.txt`：每个码必须①是 `Perms.java` 常量（运营端可识别）②在库里有功能点（角色能勾到） |

两份登记文件内容相同，靠 near-pay 侧的测试保证它与注解一致；near-pay 改码时同步拷到 ai-shop（ai-shop 测试失败即提示要补常量与功能点）。

### 9.3 不在本次

- 线上用低权限测试账号走权限矩阵（方案见会话记录：A–F 六类账号，需用户建账号并登录）。
- 切 `permission-source=host`、隐藏 SY03（仍按 §7 阶段 6.4 观察一周）。
- 功能点名称的繁体/英文：沿用 V685 只写简体名称的做法。

### 9.4 实现记录（2026-11-21）

- ai-shop（`feat/pay-ops-gateway-passthrough`）：`Perms.java` +12 码；`V686__pay_ops_action_points.sql`（72 个码，库里缺功能点的才补，授 `SUPER_ADMIN`）；`PayOpsPermissionCodesTest`（3 例）；`FunctionPointPermAlignmentTest` 认 near-pay 登记文件里的码（这些码有 near-pay 接口在判，不算「界面承诺做不到的事」）；`schema-test.sql`、常量清单、术语表、三端权限矩阵按生成器重生成。
  通过：`PayOpsPermissionCodesTest`、`FunctionPointPermAlignmentTest`、`SchemaDriftTest`、`OperatorIdentityEndpointTest`、`OpsPermConfigFlowTest`、`FunctionRegistryTest`、`PayDownstreamActionsTest`；ops-web `perm-map`/`nav`/`nav-platform-settings`/`iam-role-display-page` 78 例。
- near-pay（`feat/ops-identity-unified-20261120`）：`pay:onboarding:read` → `view`（接口 + 手册 3 处原地替换；手册生成器在本机会带出上万行无关差异、`verify-api-handbook.py` 在干净代码上也失败，未重生成）；`OpsV2PermissionCoverageTest` + `docs/api/ops-v2-permission-codes.txt`。
  反向验证：临时去掉一个接口的 `@PreAuthorize`，测试失败并指出该接口；恢复后通过。同跑 `PayPermissionEvaluatorTest`、`OpsAccessControllerTest`、`OpsCollectionHandlerMappingTest` 通过。
- 正式库：V686 随下次 v2 发布执行，预计补 27 个码的功能点（正式库已有 53 个码，按 `perm_code` 去重不重复插）。补完后在运营端角色里按岗位勾选。

### 9.5 上线（2026-11-21 09:45–09:53 CST）

| 部件 | 现在 | 回退 |
|---|---|---|
| ai-shop v2 | .80 `releases/shop-app-58c006c82.jar`（sha256 前缀 `cee785903380c2e4`），标签 `gateway-permcodes-58c006c82`；Flyway 执行 V686 | 复原 `run.sh.before-permcodes-58c006c82` 后 `./run.sh all restart`；V686 的数据按 .61 `~/backup/sys_function_point_role_point.before-v686-20261121.sql` 回滚（或删 `created_at` 为本次的 26 个 `ACT__PAY_*` 点及其授权） |
| near-pay | 166 `pay-svc.jar` sha256 前缀 `9c92d095ce7db23e` = 上一版补丁包 `cf59cb8913a44168` 只换 `pay-portal` 内 `OpsNewebPayModificationController`（javap 与线上类仅差权限码字符串） | 复原 `pay-svc.jar.before-opsv2-20261121`，`docker restart nearpay-prod` |

中断：v2 01:47:35–01:49:17 UTC，near-pay 01:50:13–01:51:08 UTC。运营端页面未变，未重发。

**线上验证**

- 库：V686 新增 26 个 `ACT__PAY_*` 操作功能点，全部只授 `SUPER_ADMIN`（预计 27 个：`onboarding:read` 改成已有的 `view`）；near-pay 登记的 72 个码全部有功能点。功能点 325→351、角色授权 643→669。
- 运营端角色编辑的功能点目录（`/ops/perm/functions`）能看到新点（抽查 5 个）。
- 超管经网关：商户、进件、渠道账户、审批、`/me/access`、权限映射 6 个接口 200、业务码 0（商户列表 20 s，near-pay 查询慢的老问题）。不带令牌：直连 near-pay 与经网关都 401。
- near-pay 调统一认证接口 200、拒绝 0 次；近 26 小时 `[ops-perm] mapping-only` 0 条；收款推送积压 0。
- 笔误修正的接口在正式环境未装配（新蓝进件网关为 stub 时不启用，探测回框架 404），线上暂无行为变化。

**仍未验证**：低权限账号被拒（403）与数据范围 —— 需要用户在运营端建测试角色与测试账号并登录（§9.3）。

### 9.6 线上权限矩阵实测（2026-11-21 10:15–10:30 CST，用户：「用白名单账号测试」）

方式：ADR-027 密钥票据换白名单测试账号的会话（脚本 `scripts/automation/v2_session.py`，令牌只在进程内存）；ai-shop 侧的角色、范围、启停用白名单超管 `ST-V2TEST-ADMIN` 调；逐轮账号 `ST-UME-REVIEW2`（两天未登录）临时改挂临时角色 `TEST_PAYPERM_QA`，测完恢复为 `NP_IT_REVIEW`、角色已删。写请求只发测试商户 `PM0E0F6CC8F7454D75` 且带过期版本，测后其收款策略仍为版本 2、`UNRESTRICTED`。

| 轮 | 给的权限 | 结果 |
|---|---|---|
| R1 | 无支付码 | `/me/access` 200（码空）；商户列表 403；改收款策略 403 ✅ |
| R2 | 商户：查看 | near-pay 看到的码正好 `[pay:merchant:view]`；商户列表 200；看收款策略、渠道账户、改收款策略 403 ✅ |
| R3 | + 收款策略：查看 | 看范围内商户的策略 **403** ❌ —— 该账号在 near-pay 没有数据范围授权（`entityNos=[]`），被数据范围挡下；本轮不能单独证明补码放行（由 R2 与下面对照覆盖） |
| R4 | ai-shop 账号的 `merchantNo` 设为测试商户 | near-pay 范围仍为空、列表仍空：**ai-shop 账号上的商户字段不影响 near-pay 数据范围** |
| R5 | 撤掉商户查看 | 32 秒后 403 ✅ |
| R6 | 停用账号 | 立刻 401（网关拒，会话被踢）✅ |
| 对照 | `ST-UME-REVIEW1`（10 码）、`ST-UME-CONFIG`（26 码）原样 | 8 项全部「持有即 200、未持有即 403」✅ |
| 未登记 | `ST-V2TEST-SUPPORT` | near-pay 403 ✅（见下） |

**发现：near-pay 还有两道 ai-shop 管不到的门**

1. **执行环境绑定（运营人员白名单）**：near-pay 配置 `shop.pay.environment.bindings` 只登记了 `ST-NEARA`、`ST-UME-CONFIG`、`ST-UME-REVIEW1`、`ST-UME-REVIEW2` 四个运营账号；不在其中的账号（包括白名单超管 `ST-V2TEST-ADMIN`）连 `/me/access` 都 403（`ENVIRONMENT_BINDING_UNAVAILABLE`），在判权限码之前。新增运营要改 near-pay 配置并重启。
2. **数据范围只认 near-pay 的 SY04**：能看哪些商户来自 near-pay `pay_data_scope_grant`，与 ai-shop 账号上的 `merchantNo` 无关；没有授权的账号列表为空、详情 403。

所以「权限码」已由 ai-shop 统一授予并验证生效；但「谁能进 near-pay」「能看哪些商户」仍在 near-pay 侧配置。是否把这两项也收归 ai-shop（例如运营端统一认证接口带出范围、near-pay 对 OPS 运营不再要求逐人环境绑定）需另行决定。

## §10 收归方案：谁能进 near-pay、能看哪些商户（2026-11-21，用户：「出收归方案」）

### 10.1 现状（§9.6 实测 + 代码）

| 门 | 在哪判 | 由谁配 | 问题 |
|---|---|---|---|
| 权限码 | near-pay `@payPerm.can` | ai-shop 角色（§9 已补齐、实测生效） | — |
| 执行环境绑定 | near-pay `GuardFilter` → `ExecutionEnvironmentBindings.requirePrincipal("OPS","OPERATOR",工号)`，在判码之前 | near-pay 配置 `shop.pay.environment.bindings[n]`，逐人一行，改了要重启 | 4 个人之外的运营，ai-shop 给什么码都进不来 |
| 数据范围 | near-pay `DataScopeService.effective`：USER 委托 ∪ **当前 ai-shop 角色**的 ROLE 委托；ai-shop 超管（`*`）视为全部商户 | near-pay SY04（`pay_data_scope_grant`），两人审批；界面已在 ai-shop 支付中心「数据范围」页签（经网关透传） | 线上有效委托已经是按 ai-shop 角色给（`NP_IT_REVIEW`/`NP_IT_CONFIG` → AE 市场 `PM3814137F73EE4DBF`）；但 ai-shop 角色页看不到某角色在支付中心能看哪些商户，ai-shop 账号上的 `merchantNo` 对支付无效却容易被误以为有效 |

执行环境绑定的本意是**环境隔离**（这个人的请求落正式还是沙箱），注释明确「不授予任何支付权限」；正式实例上 4 个运营全部绑 `PRODUCTION`。

### 10.2 目标

- 进不进得来、能做什么：**只看 ai-shop 授的权限码**（运营只要在 ai-shop 有支付码就能进，撤码即出）。
- 能看哪些商户：**按 ai-shop 角色配**，在 ai-shop 运营端一处看到、一处改；保留 near-pay 的审批与资金可见级别。
- 不复制模型：near-pay 的市场 / 商户 / 门店 / 资金可见级别 / 到期 / 两人审批这套范围模型不搬到 ai-shop。

### 10.3 方案

**A. 执行环境：OPS 运营默认落本实例环境（near-pay 改一处）**

- 新配置 `shop.pay.environment.ops-operator-default`（只接受本实例 `workerEnvironments` 里的值，例：`PRODUCTION`）。
- `GuardFilter`：仅当 `face=OPS`、主体类型 `OPERATOR`、已经过 ai-shop 统一认证、且**库里没有这个人的绑定行**时，用这个默认值。有绑定行的照旧（包括停用行 —— 沿用「停用不得被静默当成默认」的约束）；不配这项 = 现状。
- 每次走默认记一行 `[ops-env] default operator=… env=…`（请求记录里已有原因码，便于审计）。
- 结果：ai-shop 新加的运营只要有支付码就能进；要让某人落沙箱，仍可显式绑一行。
- 备选 A2（暂不做）：统一认证接口按人回 `payEnvironment`，由 ai-shop 决定每个人落哪个环境。只有出现「同一实例里有人要落沙箱」时才需要。

**B. 数据范围：存 near-pay、按 ai-shop 角色授、在 ai-shop 一处可见**

- B1 约定（无代码）：范围一律授给 **ai-shop 角色**（SY04 `subject_type=ROLE`、`subject_ref`=ai-shop 角色码），不再逐人授；给人分配角色即得到范围、撤角色即失去。仍走 near-pay 两人审批。需用户定各岗位的范围（10.5 第 2 条）。
- B2 ai-shop 运营端角色页加只读一栏「支付中心数据范围」：前端经网关调 near-pay `/pay-ops/v2/data-scopes`，按角色码筛出生效的委托，显示市场、商户数、资金可见级别、到期，链到支付中心「数据范围」页签处理。不新增 ai-shop 端点与表。
- B3 澄清 ai-shop 账号的 `merchantNo`：它是 ai-shop 自身订单等数据域，不作用于支付（§9.6 R4 实测）。账号页该字段旁注明；统一认证接口照常回该字段（near-pay 仍用它组装通用数据域上下文，不改行为）。
- 不采用：由 ai-shop 统一认证接口下发支付范围、near-pay 只认它 —— 需要在 ai-shop 重建 near-pay 的范围模型与审批，两边各一份更难维护。

### 10.4 改动清单

| 仓库 | 改动 | 档位 |
|---|---|---|
| near-pay | `ExecutionEnvironmentProperties.opsOperatorDefault` + 启动校验；`GuardFilter` 在 OPS 运营无绑定行时取默认；单测：无行走默认、停用行仍拒、非 OPS 面不受影响、未配默认 = 现状 | 改配置契约（near-pay 侧，需 RobinWu 评审） |
| ai-shop ops-web | B2：角色页只读栏（复用支付中心 `_api` 的 data-scopes 端口）；B3：账号页 `merchantNo` 说明文案 | 前端，无契约变更 |
| near-pay 正式配置 | 加 `shop.pay.environment.ops-operator-default=PRODUCTION`；现有 4 行运营绑定保留（无害），稳定后可删 | 运维 |

### 10.5 待确认

1. 正式实例所有 OPS 运营默认落 `PRODUCTION` 是否可以（推荐：可以；沙箱运营另行显式绑定）。
2. 各岗位在支付中心的数据范围（推荐初值：`FINANCE` TW 全部商户、资金脱敏只读；`BD` TW 全部商户、资金不可见；其余岗位不给，需要时再加）。
3. near-pay 的改动由谁合并发布（推荐：沿用本分支 `feat/ops-identity-unified-20261120` 提交，类补丁上线，并入 RobinWu 下次整包）。

### 10.6 上线与验证

1. near-pay：配置加默认环境 → 换类补丁 → 重启（约 55 秒）。
2. 白名单 `ST-V2TEST-SUPPORT`（不在绑定清单）：`/me/access` 由 403 变 200，码为空 → 商户列表 403；给它的角色加「商户：查看」→ 200（列表按其角色的数据范围）。
3. 按 10.5 第 2 条在支付中心为岗位角色建范围（两人审批），用 `ST-V2TEST-FINANCE` 验证可见商户。
4. 回退：删掉 `ops-operator-default` 一行并重启，即回到逐人绑定。

### 10.7 实现与上线（2026-11-21 10:40–11:00 CST，用户：「按推荐项开工」）

| 部件 | 现在 | 回退 |
|---|---|---|
| near-pay 代码 | `feat/ops-identity-unified-20261120` `0da459bb1`：`ExecutionEnvironmentBindings` 读 `shop.pay.environment.ops-operator-default`，OPS 运营无绑定行时取默认（只此一类，停用行仍拒，未配 = 原行为），每人首次记 `[ops-env] default`；单测 7 例 + 环境/守卫相关测试通过 | — |
| near-pay 线上 | `pay-svc.jar` sha256 前缀 `8aa470ca44fc2484` = 上一版 `9c92d095…` 只换 `pay-domain` 内该类（javap 逐方法比对：仅构造器、新方法与 `requirePrincipal` 变化，其余差异为 `ldc→ldc_w` 偏移）；`cloud.properties` 加 `shop.pay.environment.ops-operator-default=PRODUCTION`；中断 02:51:08–02:51:57 UTC | 复原 `pay-svc.jar.before-opsenv-20261121`、`cloud.properties.before-opsenv-20261121`，`docker restart nearpay-prod` |
| ai-shop 前端 | `bfb2af8b7`：角色权限抽屉里的「支付中心数据范围」只读栏（`app/payment-center/role-pay-scope.tsx`，经 `module.ts` 导出，持 `pay:data-scope:view` 才显示）；账号数据域抽屉加「商家编号不作用于支付中心」说明。166 `current → releases/gateway-bfb2af8b7` | `current` 指回 `releases/gateway-398f4a855` |
| 数据范围草稿 | `DS6E489E546B054D58`（`FINANCE`，TW 全部商户，资金脱敏只读，到 2027-11-21）、`DS60D7539E6F3142CB`（`BD`，TW 全部商户，资金不可见），录入人 `ST-V2TEST-ADMIN`，**状态 DRAFT，待用户本人在支付中心「数据范围」页签启用**（两人审批，不能由录入方代为启用） | 撤销草稿 |

**验证**

- 不在绑定清单的 `ST-V2TEST-SUPPORT`/`-FINANCE`/`-BD`/`-ADMIN`：`/me/access` 由 403 变 200，near-pay 各记一行 `[ops-env] default`；没有 `pay:merchant:view` 的商户列表仍 403（权限码照常把关）。
- 角色页打开「财务」：只读栏显示「没有生效的支付数据范围」（草稿未启用，符合预期）。
- 注意：ai-shop 角色 `FINANCE` 只有 4 个支付码（订单查看、退款查看/复核、日志查看），`BD` 没有支付码 —— 范围启用后，BD 还需要在角色里勾支付功能点才有意义。

### 10.8 自动处理的边界（2026-11-21，用户：「以上都自动处理，不要人工干预」）

- **数据范围草稿未启用**：near-pay 启用数据范围前要求一张「本对象已批准且未执行」的审批单（`APPROVAL_REQUIRED`，`DATA_SCOPE_ENABLE`），批准人须持 `pay:approval:review` 且不是申请人。能批的只有 UME 的两个复核账号；由我提交再用它们批准等于伪造多人审批，没有做。处理办法二选一：用户本人在支付中心「审批」页签批准后启用；或用户决定调整 `DATA_SCOPE_ENABLE` 的审批流（`pay:approval-flow`，属于放宽管控的政策决定）。
- **BD 支付只读码未加**：给预置角色 `BD` 加 `pay:merchant:view` 后，权限种子按码把支付中心财务分区下同码的「商户变更」页签也授给 BD，与「BD 不看结算/财务分区」的菜单规则冲突（`OpsPermConfigFlowTest.menuIsPerPerson`、`platform-nav.test.ts`）。改动已撤回。要先定支付中心在 BD 菜单里的位置（例如商户分区下只放支付商户页签），再改码与种子。

## §11 收款限制、争议案件登记，停用撤下的页面（2026-12-23）

near-pay 新上收款限制、争议案件两页，同时撤下没有后端的演示页。以 near-pay 分支 `claude/ops-cleanup-10f4db` 为准。

| AC | 落点 | 测试 |
|---|---|---|
| 运营能在角色页勾选两页的查看与管理权限，默认不授给任何角色 | `V784` 4 个操作功能点、2 个菜单功能点；`Perms.java`、`perm-map.ts` 各加 4 个码 | `PayOpsPermissionCodesTest.restrictionAndDisputeAreGrantableButNotGranted` |
| 撤下的页面不能再勾选，原有授权记录不丢 | `V784` 停用，不删功能点，不动 `sys_role_point` | `PayOpsPermissionCodesTest.retiredPagesAreDisabledWithoutLosingGrants` |
| 权限码副本与 near-pay 一致 | 两份契约文件原样同步 | `PayOpsPermissionCodesTest` 其余用例 |

### 11.1 撤下的页面怎么处理

| near-pay 撤下的页面 | ai-shop 功能点 | 处理 |
|---|---|---|
| 储值账户、储值交易 | `PAYCENTER_SV_ACCOUNTS`、`PAYCENTER_SV_TRANSACTIONS` | 停用，连同 `pay:stored-value:view` |
| 收款接入 | `PAYCENTER_ACCESS`、`ACT__PAY_COLLECTION_ENTRY_MANAGE` | 停用，连同 `pay:collection-entry:*` |
| 审批流程 | `PAYCENTER_APPROVAL_FLOWS` | 停用，连同 `pay:approval-flow:view` |
| 接入申请 | `PAYCENTER_APP_APPLICATIONS` | 只停菜单；`pay:app:view` 由「接入应用」保留 |
| 商户变更 | `PAYCENTER_MERCHANT_CHANGES` | **不停**。V743 起是「主体审核」，本仓库唯一的主体资料审核入口 |
| 调用模拟 | 没有登记过 | 不用处理 |

停用 = `backend_status='NOT_IMPLEMENTED'` 且 `perm_code` 置空。角色页灰显、不能勾；已授权的角色保留记录，但不再得到这个码。
只持有「接入申请」、没有「接入应用」的角色会失去 `pay:app:view`，上线前用脚本第 0 步核对。
V739 用的 `UNIMPLEMENTED` 端上不认，只在菜单里看不到，角色页仍能勾；本次只改正上表五个菜单，其余 16 个未动。

### 11.2 两个新菜单在本仓库里看不到

页面在 near-pay 运营端，菜单由它自己按 `pay:restriction:view`、`pay:dispute:view` 显示。本仓库支付中心没有这两个页签，
所以这两个菜单功能点只用来授权。

### 11.3 与 near-pay 对不上、本次没改的

- 目录里有、接口没有，本仓库也没登记：`pay:alert-event:escalate`、`pay:settlement:manage`。没有接口就不登记，等接口上线再补（后者已在 §12 补上）。
- 接口在用、near-pay 自己的目录漏了：`pay:outbox:view`、`pay:outbox:retry`、`pay:refund-review:view`、`pay:refund-review:approve`、`pay:refund-rule:view`、`pay:refund-rule:manage`、`pay:terminal:register`。本仓库已登记，要 near-pay 补目录。
- 审批人码副本这次一起同步，near-pay 已不再用 `pay:credential:approve`、`pay:fee-plan:approve`、`pay:withdrawal:review` 派待办，也没有接口在判。功能点还在、角色仍能勾，待定是否停用。`pay:refund:review` 本仓库自己的接口在用，保留。
- 目录里有、当前接口没用到，本仓库已登记且仍能勾的还有告警、接入应用、凭据、费率、资金、结算、出款、提现、渠道调用这几组，near-pay 接口上线前勾了不生效。

### 11.4 上线

.61 `n_base` 执行 `deploy/ume/v2-166-release/67-ops-pay-restriction-dispute-perms.sql`（须用户批准），再授权：自建角色在角色页勾选，预置角色见 §13。

### 11.5 测试结果（2026-12-23）

- 本机独立 MySQL 9.7：V784 与 67 号脚本各执行两遍，第二遍无变化；功能点 453 → 459，角色授权 690 条不变。
- 后端相关 59 项，2 项失败，干净 v2（`f47f00506b`）上同样失败：
  - `everyRegisteredPointHasAnEndpointOrNativePaymentPage`：没有接口的码 113 → 112，停用去掉 4 个，同步审批人码副本后多出 11.3 说的 3 个。
  - `superAdminHasEveryPoint`：前后都只缺 `ACT__IAM_TEMPLATE_EDIT`、`ACT__IAM_TEMPLATE_PUBLISH`、`OPS_IAM__TAB_TEMPLATES`。
- ops-web 相关 123 项全部通过，类型检查通过。

## §12 资金结算六页的权限与菜单（V785，2026-12-23）

near-pay 结算一期在运营端开了「资金结算」六页。权限仍在 near-pay 内判，这里只登记，让角色能勾。

| near-pay 页面 | 路径 | 权限码 | ai-shop 菜单功能点 | 处理 |
|---|---|---|---|---|
| FI01 资金概览 | `/finance/summary` | `pay:funds:view` | `PAYCENTER_FUND_SUMMARY` | 新增 |
| FI02 资金账户 | `/finance/accounts` | `pay:funds:view` | `PAYCENTER_FUND_ACCOUNTS` | 新增 |
| FI03 资金流水 | `/finance/ledger-entries` | `pay:funds:view` | `PAYCENTER_FUND_LEDGER` | 新增；旧 `PAYCENTER_LEDGER_ENTRIES` 停用 |
| FI04 清分明细 | `/finance/clearing-details` | `pay:funds:view` | `PAYCENTER_CLEARING_DETAILS` | 新增 |
| FI05 结算规则 | `/finance/settlement-rules` | `pay:settle-rule:view` | `PAYCENTER_SETTLEMENT_RULES` | 新增 |
| FI06 结算记录 | `/finance/settlements` | `pay:settlement:view` | `PAYCENTER_SETTLEMENTS` | V739 停过，恢复；码不变 |

- 操作功能点新增 3 个：`ACT__PAY_FUNDS_VIEW`、`ACT__PAY_SETTLE_RULE_VIEW`、`ACT__PAY_SETTLEMENT_MANAGE`（作废结算单、应收收回与核销、标记异常）。`pay:settlement:view` 由「结算记录」菜单承载：V685 先建了菜单，V686 按「已有这个码就跳过」没有再建操作点，所以恢复这个菜单才勾得到它。
- 菜单功能点只用来授权，本仓库支付中心没有对应页签，与 §11.2 相同。
- 旧「资金流水」挂的是 `pay:fund-account:view`，near-pay 已没有接口用它。不直接给它换码：换了会让已持有它的角色不经勾选就多出整组资金查询权限。
- 不给任何角色授权。超管走通配，不受影响。

上线：.61 `n_base` 执行 `deploy/ume/v2-166-release/68-ops-pay-funds-settlement-perms.sql`（须用户批准），再授权（预置角色见 §13）。没执行之前，只有超管能打开这六页。

测试结果（2026-12-23）：

- 本机独立 MySQL 9.7：V785 与 68 号脚本各执行两遍，第二遍无变化，两边结果一致；功能点 459 → 467，角色授权 690 条不变。
- 后端相关测试只剩干净 v2（`2d7e71ee7d`）上同样失败的 2 项：`everyRegisteredPointHasAnEndpointOrNativePaymentPage`（没有接口的码少了 `pay:fund-account:view`、`pay:settlement:view` 两个）、`superAdminHasEveryPoint`（前后缺的都是那 3 个模板功能点）。
- ops-web `lib` 下 1486 项全部通过。

## §13 四个预置角色的支付权限（V791，2026-12-24）

§11、§12 只登记了功能点，只有超管能用。用户 2026-12-24 同意按下表授给四个预置角色，只增不减。

| 角色 | 新增权限码 | 新增功能点 | 条数 |
|---|---|---|---|
| `FINANCE` 财务 | `pay:funds:view` | `ACT__PAY_FUNDS_VIEW`、`PAYCENTER_FUND_SUMMARY`、`PAYCENTER_FUND_ACCOUNTS`、`PAYCENTER_FUND_LEDGER`、`PAYCENTER_CLEARING_DETAILS` | 11 |
| | `pay:settlement:view` | `PAYCENTER_SETTLEMENTS` | |
| | `pay:settle-rule:view` | `ACT__PAY_SETTLE_RULE_VIEW`、`PAYCENTER_SETTLEMENT_RULES` | |
| | `pay:dispute:view` | `ACT__PAY_DISPUTE_VIEW`、`PAYCENTER_DISPUTES` | |
| | `pay:settlement:manage` | `ACT__PAY_SETTLEMENT_MANAGE` | |
| `RISK` 风控 | `pay:restriction:view`、`pay:restriction:manage` | `ACT__PAY_RESTRICTION_VIEW`、`ACT__PAY_RESTRICTION_MANAGE`、`PAYCENTER_RESTRICTIONS` | 7 |
| | `pay:dispute:view`、`pay:dispute:manage` | `ACT__PAY_DISPUTE_VIEW`、`ACT__PAY_DISPUTE_MANAGE`、`PAYCENTER_DISPUTES` | |
| | `pay:order:view` | `OPS_PAY_01` | |
| `TECH_OPS` 技术运维 | `pay:outbox:view`、`pay:outbox:retry` | `ACT__PAY_OUTBOX_VIEW`、`ACT__PAY_OUTBOX_RETRY`、`PAYCENTER_OUTBOX_EVENTS` | 4 |
| | `pay:order:view` | `OPS_PAY_01` | |
| `SUPPORT` 客服 | `pay:order:view` | `OPS_PAY_01` | 3 |
| | `pay:dispute:view` | `ACT__PAY_DISPUTE_VIEW`、`PAYCENTER_DISPUTES` | |

`PAYCENTER_*` 是 `OPS_FINANCE__PAYCENTER_*` 的简写。每个功能点只带一个权限码，不会顺带给出别的码。

### 13.1 为什么不能在角色页勾

这四个都是预置角色（`sys_role.builtin=1`），`PermConfigServiceImpl.setRolePoints` 会以 `PERM_BUILTIN_ROLE_READONLY` 拒绝。
预置角色以 `Perms.ROLE_PERMS` 为准，`OpsPermConfigFlowTest.dbConfigMatchesHardcoded` 要求库与代码逐条相等。所以代码和 `sys_role_point` 一起改。

### 13.2 功能点怎么选

- 有动作点的码：授动作点，再授同码的菜单点。`pay:settlement:view` 只有菜单点。
- `pay:order:view` 用 `OPS_PAY_01`：财务已经在用它。旧「支付单」页删掉后（V761），它只承载权限码，没有菜单。
  没有用 `OPS_ORDER__TAB_PAYMENTS`：它会让三个角色在 ai-shop 多出「收单业务 › 支付订单」菜单，而这次只要求能在 near-pay 看支付单。以后要这个菜单，再单独授。

ai-shop 运营端的菜单变化：

| 角色 | 多看到的菜单 |
|---|---|
| 财务、风控、客服 | 本次授权不增加。资金、限制、争议这些菜单点在本仓库没有对应页签（§11.2） |
| 技术运维 | 「支付设置 › 结果推送」，页面在用，查看和重投的权限都有 |

**和「门店订单」菜单（`V788`）的关系**

`V788` 加了三个菜单点：「门店订单」「终端收款」「异常收款」（`OPS_FINANCE__STORE_ORDERS` 及两个页签），权限码都是 `pay:order:view`。
它授给超管，以及**执行那一刻**已经持有 `pay:order:view` 的角色。所以风控、技术运维、客服看不看得到，取决于执行先后：

| 执行顺序 | 有这三个菜单的角色 |
|---|---|
| 仓库迁移：先 `V788` 后 `V791` | 超管、财务 |
| 先授 `pay:order:view`，后执行 `V788`（或之后再执行一次） | 超管、财务、风控、技术运维、客服 |

- 线上属于哪种还不确定：69 号脚本已执行，`V788` 对应的现场脚本 `n-base-four-domains/27-ops-store-order-menu.sql` 在仓库里没有执行记录。如果它在 69 号之后执行，这三个角色会在「订单中心」多看到三个菜单，与仓库迁移的结果不同。
- 两种结果的权限码一样，能调的接口也一样（§13.3），差别只在菜单。没有菜单的角色直接打开 `/store-orders` 也能看。
- 「门店订单」的设计（TDD-运营端门店订单与异常收款页面 AC1）是有 `pay:order:view` 就看得到菜单；本节原来定的是这次不加菜单。以哪个为准待用户决定，这次两边的迁移都没改。
- 功能清单与 `platform-nav.test.ts` 按权限码推算，所以那里写的是四个角色都可见；实际菜单以 `sys_role_point` 为准。

### 13.3 `pay:order:view` 也管 ai-shop 自己的接口

风控、技术运维、客服因此能直接调用下面 8 个只读接口（财务原来就能）。退款、退回、忽略异常等写接口用别的码，没有放开。

`GET /ops/payments/orders`、`GET /ops/payments/orders/{payOrderNo}`、`GET /ops/payments/exceptions`、`GET /ops/abnormal-payments`、
`GET /ops/order-payment-resolutions`、`GET /ops/store-orders`、`POST /ops/store-order/detail`、`GET /ops/terminal-payments`

这次新增的其余权限码，ai-shop 自己没有接口在用。

### 13.4 上线

.61 `n_base` 执行 `deploy/ume/v2-166-release/69-ops-pay-builtin-role-grants.sql`（用户批准，2026-12-25 04:08Z 已执行，新增 25 条）。25 条里有一条对不上，或四个角色里有一个在库里还没有任何授权，就整份不写。

- **先执行脚本、还没发新后端包**：可以，授权马上能用。`RolePermResolver` 读库，库里查不到角色才回落到代码；脚本先确认四个角色在库里都已有授权，否则只写支付授权会让该角色只剩支付权限。快照缓存 60 秒，最多等 60 秒，不用重启，也不用重新登录。旧包里 `Perms.ROLE_PERMS` 少这几个码，只有库里查不到某人的任何角色时才会用到，那时少的是新权限，原有权限不受影响。
- **先发新包、还没执行脚本**：新权限不生效，原有权限不变。
- near-pay 的数据范围另外判（§10）：角色在 near-pay 没有数据范围时，页面能打开，但按商户过滤的列表可能是空的。

### 13.5 测试结果（2026-12-25，合并 `origin/v2` `92a76f411a` 并改号为 `V791` 之后）

- 本机独立 MySQL 9.7：
  - 先 `V788` 后 `V791`：角色授权 696 → 721，`V791` 第二遍不变；三个菜单点只有超管、财务有。
  - 先 `V791` 后 `V788`：三个菜单点超管、财务、风控、技术运维、客服都有。
  - 69 号脚本（2026-12-24 验证，之后只改了注释里的迁移编号）：第一遍写 25 条，第二遍 0 条；与迁移的结果逐条一致；回滚后与执行前一致。有一个功能点的权限码对不上，或有一个角色没有任何授权时，一条也不写。
- 后端 4 个测试类 51 项（`OpsPermConfigFlowTest`、`PayOpsPermissionCodesTest`、`SchemaDriftTest`、`RolePermResolverCacheTest`），只有 `superAdminHasEveryPoint` 失败；干净的 `origin/v2` 上同样失败，缺的是同样 3 个模板功能点（§11.5）。
- ops-web `lib`、支付中心与门店订单 1658 项失败 351 项，`packages/shared` 权限相关 19 项失败 6 项；干净的 `origin/v2` 上失败的是同一批。权限与菜单的几个测试文件全部通过。ops-web 那 351 项是本机装了两份 React 引起的（`Cannot read properties of null`），这些界面用例等于没验证。类型检查通过。
- 种子生成器：只授超管的菜单别名不再算「已有承载点」，否则造不出技术运维的 `pay:outbox:view`（`gen-perm-seed.mjs`）。
- 测试库脚本（`gen-test-schema.py` 生成）没有带上 `V788` 里「授给已持有该码的角色」那三条语句，所以测试库里财务没有这三个菜单点。上面的先后顺序是用迁移原文验证的，不受影响。

没验证：线上 `n_base` 里这三个菜单点现在授给了谁；四个角色在 near-pay 运营端登录后的页面。
