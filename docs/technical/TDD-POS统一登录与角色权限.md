# TDD-POS统一登录与角色权限

状态：草稿（按步实现中）
关联需求：Pocket 仓库 `docs/台湾进件收款发票/04-执行计划/14-Pocket统一登录与角色权限方案.md`（D-1～D-7 于 2026-12-13 确认）；
执行方案同目录 `15-统一登录与角色权限-执行方案.md` 第 3 节；接口以同目录 `06-P3刷卡-三端契约.md` 第 6 节为准。
创建：2026-12-13 · 最后更新：2026-12-22

档位：2（跨端、新表族：授权单、退款申请单）。需求与选型在 Pocket 仓库 14 号方案，本篇只写 ai-shop 侧落点。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| S-1 | 新增 12 个 `pos:*` 码；CLERK 加 `pay:cash:receive`、`mch:pay:collect`、`pos:shift:own`，去 `biz:stock`；MANAGER 加 `mch:pay:refund`、`mch:pay:statement`、`pay:cash:receive`、全部 `pos:*` | `BizPerms`；`V748__pos_unified_auth_role_perms.sql`；生产 `deploy/ume/n-base-four-domains/14-pos-unified-auth-perms.sql` |
| S-2 | 密码登录接受手机号或邮箱，员工用邮箱也能匹配身份；发码与重设密码两接口，发码每号每分钟 1 次、每天 10 次；重设后旧会话失效 | 登录：现状已满足（`AuthServiceImpl#loginByPassword` 认手机号或邮箱，`LoginIdentityServiceImpl#list` 按 `login_email` 匹配员工）。新增 `BizPasswordResetController`、`PasswordResetService(Impl)`；OTP 场景 `PASSWORD_RESET`、入口 `BIZ_PASSWORD_RESET` |
| S-3 | `/biz/context` 带 `userNo`、`staffNo`、`displayName` | `BizPickupController#context` 加四个字段（另加 `employeeCode`）；`MerchantStaffService#operatorOf`。`staffNo` = `mch_account_no`（06 号契约 §6.6）；`pinEnabled` 读主体级 `mch_entity.pos_pin_enabled`（NULL 即关，06 号契约 §6.9），`PUT /biz/auth/pos-pin` 关闭时照常保存，verify 仍回 DISABLED |
| S-4 | 店长授权单：5 分钟、一次性、同人拒、无权拒、错 5 次锁 15 分钟；离线补报 | 新表 `mch_manager_grant`（n_base，部署 `15-mch-manager-grant.sql`）；`BizManagerGrantController`（`memberOfSelectedStore`）+ `ManagerGrantService`；核销走 spi `ManagerGrantPort`（S-7 用）。新错误码 `MANAGER_GRANT_INVALID` 70103（三语）。见下方「S-4 细则」 |
| S-5 | 名册：PBKDF2-SHA256 ≥10 万次 PIN 哈希、ETag，不返回明文 | `mch_pos_staff_pin` 加 `offline_hash/salt/iterations`（V749，部署 `16-pos-staff-pin-offline.sql`）；`StoreStaffRoster` 加 `pinEnabled/version/employeeCode/pinHash/pinSalt/pinAlgo/pinIterations`，`staffNo` 改为 mch_account_no；ETag。见下方「S-5 细则」 |
| S-6 | 刷卡建单要 `mch:pay:collect`，CreateOrder 带 `operatorNo` | 权限码原已在；新增 `StaffOperatorPort`（shop-base spi）把会话换成 `mch_account_no` 记为操作人，`StoreTerminalPaymentPort.Create` 与 `AcquiringOrderApi.CreateOrder` 加 `operatorNo`（NON_NULL，旧构造保留） |
| S-7 | 退款申请单：权限或授权单、幂等、超额、事件入账、补偿回查 | 交易库新表 `ord_terminal_refund`（审查单 `审查单-交易库-ord_terminal_refund-2026-12-13.md`，.61 脚本 `32-trade-terminal-refund.sql`，均待批准）；`BizStoreOrderTerminalRefundController` + `StoreTerminalRefundService(Impl)`；spi `StoreTerminalRefundPort`，适配器 `AcquiringStoreTerminalRefundPort` 调 near-pay `/internal/pay/v1/refunds/prepare` 与 `/refunds/query`（MALL）。见下方「S-7 细则」 |
| S-7b | 锁屏核对本人密码（联调会话 12-13 追加）：用当前会话，不收 principal；不签发令牌、不记登录日志；错码与连错计数同密码登录 | `POST /biz/auth/verify-password`（`BizIdentityController`）→ `LoginIdentityService#verifyPassword`，经 `AuthService#verify` 复用密码登录的比对与计数。见 §2「契约变更」 |
| S-8 | 发票设定、作废改用 `biz:invoice:setup` / `biz:invoice:void` | 现状已满足、不改代码：`BizInvoiceSetupController`、`BizInvoiceStoreSetupController`（写）、`BizInvoiceChannelController`、开通代办的提交与撤回用 `INVOICE_SETUP`；`BizInvoiceController` 的 void、revocation、allowances、allowance void 用 `INVOICE_VOID` |

**孤立项**：无。

## §1 现状与影响面

- 判权只读 `mch_role_point`（`BizContext#can`）；`BizPerms.ROLE_PERMS` 是种子与测试基线，由 `BizRoleSeedTest` 对 Flyway 迁移对账。
- 生产 n_base 的预置角色由 `05-seed-biz-roles.sql` 首次补种；它只补「一个码都没有」的角色，且 sha256 钉在 `run-window.sh`（12-02 窗口已执行），所以存量调整另起 `14-pos-unified-auth-perms.sql`，不改 05（与 15 号方案「同步更新 05」的偏差）。
- 会被改到的已在跑功能：预置店员不再能改库存（D-4）。商家自建的角色不受影响。

## §2 方案

### 契约变更

- 权限码：`pos:shift:own`、`pos:shift:others`、`pos:shift:dayend`、`pos:cash:drawer`、`pos:cash:out`、`pos:refund:noreceipt`、`pos:dine:void`、`pos:dine:gift`、`pos:dine:merge`、`pos:terminal:activate`、`pos:device`、`pos:device:update`；12-13 补 `pos:offline:large`（离线大额收款，店长预置、店员无；迁移 `V751`，并入生产脚本 14）。中文说明照 14 号方案 §4.2。都可在自定义角色里勾选。
- 迁移：`V748`（预置角色加减码）。测试库生成器 `gen-test-schema.py` 学会把 `JSON_REMOVE(perms, JSON_UNQUOTE(JSON_SEARCH(perms,'one','code')))` 转成 H2 字符串删除；`BizRoleSeedTest` 同步认这种写法。
- 端点（S-2）：`POST /biz/auth/password/reset/otp {principal, channel: SMS|EMAIL}` → `{expiresInSeconds, resendAfterSeconds}`；
  `POST /biz/auth/password/reset {principal, otp, newPassword(6–32), agreed?}`。两条都在登录前，加进 `BizContextFilter`、`BizGatewayEnd`、
  `CommerceRoutePolicy`、`StoreAdmissionRoutes` 的放行清单。防探测（联调会话 12-13 约定）：没有帐号的号码发码也回成功、照常计限流、不发码；
  设密码时码错与没有帐号都回 10455。被邀请、还没有用户帐号的员工第一次设密码要 `agreed=true`（建帐号要同意条款），否则 10400。
  设完撤销本人买家与商家会话，以及以 `mch_account_no` 为键的员工会话。
- 端点（S-7b）：`POST /biz/auth/verify-password {credential}` → `{ok:true}`。本人按会话定位：店主用账号手机号（没有则邮箱），
  员工用员工帐号的登录邮箱或手机号，归属校验同员工号密码登录。错误：10456 密码不对；10457 本人没设过密码；10429 连错过多 ——
  与密码登录共用按登录名的计数键（15 分钟 10 次，成功清零），所以锁屏连错也会挡住同号的密码登录，反之亦然。密码登录本来就没有
  「剩余次数」与滑块（`BizAuthController#login` 注释），这里也没有。会话失效（含员工帐号停用）回 HTTP 401。
  帐户级路由：登记在 `CommerceRoutePolicy.ACCOUNT` 与 `ShopCommerceEndContextAdapter` 的本人路由里；不在 `ClientVersionGateFilter` 的豁免表（与设密码同）。
- 端点（S-4 离线补报，2026-12-22，零售评审 C7）：`POST /biz/auth/manager-grants/offline` 的请求体与应答不变，多了三种拒绝：
  `requesterNo` 不是本会话的员工号回 70006 `REQUESTER_MISMATCH`（与在线授权同一条判断）；店长就是申请人回 70088 `SAME_PERSON`；
  店长在本店没有可离线核验的 PIN 回 70006 `APPROVER_NO_OFFLINE_PIN`。此前申请人、批准人都照请求体落库，本店任何成员都能写一条
  「某店长批准了某人」。不加表、不加列、不加错误码。改动只在 `ManagerGrantService`、`BizManagerGrantController`。见「S-4 细则」。
- 其余步骤的端点、表随实现补进本节。

### 步骤

| 步 | 内容 | 状态 |
|---|---|---|
| S-1 | 权限码与预置角色 | 已实现 |
| S-2 | 密码登录与重设密码 | 已实现 |
| S-3 | `/biz/context` 补字段 | 已实现 |
| S-4 | 店长授权单 | 已实现 |
| S-5 | 员工名册 | 已实现 |
| S-6 | 刷卡建单权限与操作人 | 已实现 |
| S-7 | 刷卡退款申请 | 已实现 |
| S-7b | 锁屏核对本人密码 | 已实现 |
| S-8 | 发票权限码 | 现状已满足 |
| S-9 | 文档与部署记录 | 已写（部署计划见 `deploy/ume/v2-166-release/README.md`「待批准：POS 统一登录与刷卡退款上线」，均未执行） |

## §3 接口文档（S-9，Pocket 用；均为 B 端令牌，业务错误 HTTP 200 + 整数 code）

| 端点 | 请求 | 应答 | 主要错误 |
|---|---|---|---|
| `POST /biz/auth/password/reset/otp`（登录前） | `{principal, channel: SMS\|EMAIL}` | `{expiresInSeconds, resendAfterSeconds}`；没有帐号也回成功、不发码 | 10450 / 10451 发码太频 |
| `POST /biz/auth/password/reset`（登录前） | `{principal, otp, newPassword(6–32), agreed?}` | 无应答体；本人所有会话失效 | 10455 码错或无帐号；10400 首次建帐号未同意条款 |
| `POST /biz/auth/verify-password`（锁屏） | `{credential}` | `{ok:true}`，不发令牌 | 10456 / 10457 / 10429；会话失效 HTTP 401 |
| `GET /biz/context` | — | 新增 `userNo`、`staffNo`（= mch_account_no）、`employeeCode`、`displayName`、`pinEnabled`；`perms` 含 `pos:*` | — |
| `POST /biz/auth/manager-grants` | `{storeNo, perm, requesterNo, method: PASSWORD\|PIN, principal, credential, orderNo?, amountMinor?}`；后两个是餐饮打折绑的单号与减额，要么都带要么都不带（[TDD-餐饮开业后五项规则](TDD-餐饮开业后五项规则.md) §6） | `{grantNo, approverNo, approverName, perm, expiresAt}`（5 分钟、一次性） | 70006 NO_PERM / PIN_DISABLED；70088 同人；70104 锁定（`retryAfterSeconds`）；10456 凭证错 |
| `POST /biz/auth/manager-grants/offline` | `{storeNo, grantLocalId, perm, requesterNo, approverNo, at, orderNo?}` | `{grantNo, approverHadPerm}`；按 grantLocalId 防重 | 10400；70006 REQUESTER_MISMATCH / APPROVER_UNKNOWN / APPROVER_NO_OFFLINE_PIN；70088 同人 |
| `GET /biz/store/staff-roster`（头 `X-Device-Id`、`If-None-Match`） | — | `{version, rosterVersion, issuedAt, pinEnabled, staff[{staffNo, staffId, employeeCode, name, roleId, roles, permissions, status, owner, pinSet, mustSetPin, pinHash?, pinSalt?, pinAlgo?, pinIterations?}]}`；离线四项只给绑在本店的设备；ETag，命中 304 | — |
| `POST /biz/store-orders/{orderNo}/terminal-payments` | 原契约；操作人取会话（`operatorNo` 发给 near-pay） | 不变 | 70006（缺 `mch:pay:collect`） |
| `POST /biz/store-orders/{orderNo}/terminal-refunds`（头 `Idempotency-Key`） | `{payOrderNo, amountMinor, kind?: AUTO\|VOID\|REFUND, reason?, grantNo?}` | `{refundAttemptNo, orderNo, payOrderNo, refundNo, requestNo, kind, needCard, amountMinor, currency, status, expireAt, failCode, operatorNo, approverNo, replayed}` | 70006 无权且无授权单；70103 授权单无效；10404；70085 未收成功；70086 超额；10409 幂等键冲突 |
| `GET /biz/store-orders/{orderNo}/terminal-refunds/{refundAttemptNo}?refresh=` | — | 同上；`refresh=true` 向 near-pay 回查 | 70006（需退款或收款权限） |

`status`：PREPARING / UNKNOWN / PREPARED / PROCESSING / SUCCEEDED / FAILED / EXPIRED。同一 `Idempotency-Key` 重放已 FAILED 的申请回 200 + `status=FAILED`。
权限码：`pos:*` 13 个（含 `pos:offline:large`）见 §2；运营端 `pay:terminal-staff:manage` 已删（6f6ed47b8，脚本 33）。

> **2026-12-15 商户端密码长度改为 6–32 位**（用户定，与 Pocket 员工模组改版对齐）：`/biz/auth/password/reset`、`/biz/auth/identities` 的 `newPassword`、
> 拿临时密码进门店时改密（`/biz/auth/enter`，`LoginIdentityServiceImpl.changeTemporaryPassword`）、老板设密码 `POST /biz/auth/password` 都按 6–32 位，原为 8–72 / 至少 6。
> 只在设定时判，已有密码照常登录。C 端 `/mp` 设密码与运营端不变。测试 `BizPasswordResetFlowTest#merchantPasswordIsSixToThirtyTwo`。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| S-3 | `BizRoleSingleSourceFlowTest#context_carries_operator_identity`（含 pinEnabled）；`PosStaffPinMysqlTest`（关闭时可存不可验） | MySQL：BizRoleSingleSourceFlowTest 12/12；PosStaffPinMysqlTest 1/1（需 COMMERCE_MYSQL_URL） |
| S-4 | `BizManagerGrantFlowTest`（6 例：一次性与核销对位、同人 / 非本人申请 / PIN 关闭、PIN 授权与店长无权、连错 5 次锁、离线补报防重、离线补报核对申请人与批准人） | MySQL 5/5；2026-12-22 加第 6 例 `offlineReportChecksRequesterAndApprover`，改前红（替别人补报回 `code=0`）、改后 6/6（测试 profile 的 H2） |
| S-5 | `StoreSyncFlowTest`（PIN 关时空名册；绑本店设备才带 PBKDF2 且端上可复算；ETag 304 无信封；非本店设备无资料）；`PosStaffPinMysqlTest`（设定时写离线三列） | MySQL；PosStaffPinMysqlTest 1/1 |
| S-6 | `AcquiringStoreTerminalPaymentPortTest`（报文带 operatorNo，空则不发）；`BizStoreOrderTerminalPaymentControllerTest`（老板记 OWNER 帐号号） | 11/11；5/5；StoreScopedDailyRoutesFlowTest 30/30 |
| S-2 | `BizPasswordResetFlowTest`（老板重设后旧会话失效再密码登录；员工邮箱首登；码错、渠道不符、无帐号防探测） | MySQL 3/3；回归 BizAuthEmailLoginTest 3/3、ClientVersionGateFilterTest 13/13、ApiContractTest 5/5 |
| S-7 | `StoreOrderMysqlTest#terminalRefund*`（3 例：预建与重放、可退额扣未了结、事件跟上状态；无权须授权单、一次性、超额不耗授权单；拒绝 FAILED、结果不明重发、过时限 EXPIRED 后成功推送仍改 SUCCEEDED）；`AcquiringStoreTerminalRefundPortTest`（报文、错误码透传、应答对不上当不明）；`BizStoreOrderTerminalRefundControllerTest`（员工号、是否自有退款权、入参校验、查询权限） | StoreOrderMysqlTest 50/50（需 COMMERCE_MYSQL_URL）；3/3；4/4；BizManagerGrantFlowTest 5/5、ApiContractTest 5/5 |
| S-7b | `BizIdentityNativeMysqlTest#ownerVerifiesOnlyHisOwnPassword…`（没设密码 10457、对了回 ok 且不增会话、错 10 次后 10429 且同号密码登录也 10429、无令牌 401）、`#staffSessionVerifies…`（员工会话按员工帐号核对、停用后 401） | MySQL 11/11（需本机 3308）；BizEndpointPermTest 仅余 v2 原有 2 条红 |
| S-1 | `BizPermsTest#posRolesFollowUnifiedAuthPlan`、`BizRoleSingleSourceFlowTest#clerk_context_carries_pos_codes_without_stock`、`BizRoleSeedTest` | MySQL：BizPermsTest 12/12、BizRoleSingleSourceFlowTest 11/11、BizRoleSeedTest 4/4 |

## S-4 细则（店长授权单）

- **申请人**必须是调用者本人（`requesterNo` = 本会话的 `staffNo`），否则 70006 `REQUESTER_MISMATCH`。
- **店长凭证**：`method=PASSWORD` 时 `principal` 是店长手机号或邮箱，按登录同一套验密码，再换成店长在本主体的帐号（老板优先）；
  `method=PIN` 时 `principal` 是店长员工号，只比对 PIN 哈希，**不动 `mch_pos_staff_pin` 的失败计数**。凭证错回 10456。
- **PIN 关着**（`mch_entity.pos_pin_enabled` 非 1）：`method=PIN` 回 70006 `PIN_DISABLED`（06 号契约 §6.9）。
- **锁定**：按「主体 + 方式 + 店长凭证」计（`RateLimiter`，规则 `manager-grant` 15 分钟 5 次），成功一次清零；锁住回 **70104** `MANAGER_GRANT_LOCKED`（`reason=LOCKED`，带 `retryAfterSeconds`）。70103 只留给授权单本身无效。
- **判权**：店长按本人在这家店现算的权限（`BizIdentityResolver#resolveStrict`，与 `/biz/context.perms` 同源）；没有回 70006 `NO_PERM`；店长即申请人回 70088 `SAME_PERSON`。
  `perm` 必须是角色页可选的码（`BizPerms.selectableCodes()`），否则 10400。
- **核销**（`ManagerGrantPort#consume`）：门店、权限码、申请人都要对上，未用、未过期；对不上 70103，`data.reason` 为 `NOT_FOUND / MISMATCH / USED / EXPIRED`。
- **离线补报**：按「主体 + 申请人 + grantLocalId」防重；记下店长此刻是否仍有该权限（`approver_had_perm`，供稽核，不回错）；补报单不能再核销。
  - **申请人**只能是补报这一刻登录的本人（2026-12-22）：`requesterNo` ≠ 本会话的 `staffNo` 回 70006 `REQUESTER_MISMATCH`，与在线授权共用一段判断。
  - **批准人**是设备自报的，服务端拿不到店长输过 PIN 的证据（PIN 在设备上对名册里的哈希核验）。能核对的三件：不是申请人本人（70088 `SAME_PERSON`）；
    是本店成员（不是回 70006 `APPROVER_UNKNOWN`，原有）；在本店有名册会下发的离线核验资料（`PosStaffPinService#offlinePins`，没有回 70006 `APPROVER_NO_OFFLINE_PIN`）——
    没有这份资料的人在设备上过不了离线 PIN，这条补报说的事不可能发生。PIN 默认关闭的主体里端上不给设 PIN 的入口，没人有这份资料，离线补报写不进。
  - **不拒的**：店长此刻没有该权限（照旧记 `approver_had_perm=0`，离线到补报之间权限可能被收回）；主体的 PIN 开关此刻关着（离线期间可能刚被关）。
  - **Pocket 要配合的**（已知缺口，未改）：补报队列按设备存、恢复在线时用当时的会话一次发完（`OfflineGrantQueue#flush`）；离线换过人的话，
    别人申请的那几条会被 70006 拒掉，而 Pocket 对不可重试的错误直接出队。队列要改成只发 `requesterNo` = 当前登录人的那些，其余留到本人再登录。
    另外按 Pocket 主干代码读（未实测），它的补报请求体不带 `storeNo`（门店只在 `X-Store-No` 头里），而本端点的 `storeNo` 是必填，补报过不了入参校验。
- 70006 在这里是业务错误（HTTP 200 + code），不是安全链拦截的 HTTP 403；Pocket 按整数判断即可。

## S-5 细则（员工名册与离线 PIN）

- **PIN 关着**（默认）：`staff` 为空数组、`pinEnabled=false`（06 号契约 §6.9）。
- **PIN 开着**：列本店成员（老板与在本店有角色的人）。`staffNo` = `mch_account_no`（§6.10），工号在 `employeeCode`，`staffId` 同 `staffNo` 留给旧版本。
  `permissions` 与本人 `/biz/context.perms` 同源，老板 `["*"]`；`owner` 布尔。
- **离线资料只给绑在本店的设备**：请求带 `X-Device-Id`，且 `mch_device_binding` 里这台设备 BOUND 在本店。没带或不是本店设备，名册照常给，只是不带 `pinHash` 等字段。停用的人不给。
- **算法**：PBKDF2WithHmacSHA256，输入为 4 位 PIN 的 UTF-8 字节，盐 16 字节（每次设定或找回重设都新生成），310000 次，输出 32 字节；`pinHash`、`pinSalt` 为标准 base64，`pinAlgo=PBKDF2-SHA256`，`pinIterations=310000`。
  服务端自己的 bcrypt + pepper 不变、不出库。上线前设的 PIN 没有这份（`pinSet=true` 而无 `pinHash`），只能在线用。
- **旧版 Pocket 兼容**（并存期）：`X-App-Version` 低于配置 `shop.pos.staff-roster.new-min-version`、没带或没配时，按 v2 旧形状给（全店成员、`staffNo` 为工号、无离线资料、无 ETag）；新版普及后删，见部署记录「并存期」。
- **ETag**：`version` 含 PIN 开关、成员、权限与离线哈希；带离线资料时 ETag 末尾加 `-d`。`If-None-Match` 命中回 304、无响应体。
- **已知风险（交接必写）**：拿到名册的设备可以离线穷举 4 位 PIN（1 万种，31 万次迭代下普通手机约数小时级）。缓解：只在 PIN 开着时、只给绑在本店的设备；Pocket 用 AndroidKeyStore 加密保存、72 小时有效、离线连错 5 次本机锁人。PIN 位数由用户定为 4 位（§6.9）。

## S-7 细则（终端退款申请）

- **端点**：`POST /biz/store-orders/{orderNo}/terminal-refunds`（`Idempotency-Key` 必填）请求 `{payOrderNo, amountMinor, kind: AUTO|VOID|REFUND, reason?, grantNo?}`；
  `GET …/terminal-refunds/{refundAttemptNo}?refresh`。应答 `{refundAttemptNo, orderNo, payOrderNo, refundNo, requestNo, kind, needCard, amountMinor, currency, status, expireAt, failCode, operatorNo, approverNo, replayed}`，
  `refundNo / requestNo / kind / needCard / expireAt` 预建成功后才有，`requestNo = refundNo`。
- **权限**：申请人在当前门店有 `mch:pay:refund` 直接放行；否则必须带 `grantNo`，经 `ManagerGrantPort#consume`（权限码 `mch:pay:refund`、申请人 = 本人员工号）核销，店长员工号记为 `approverNo` 一并发给 near-pay。
  没有权限也没带授权单回 70006；授权单无效回 70103。查询给有退款或收款权限的人。两个端点在 `BizEndpointPermTest` 列为 PUBLIC，判权在代码里。
- **只能退本单在终端上收成功的那笔**：`payOrderNo` 不是本单的回 10404；那笔没收成功回 70085。TWD 只收整数元（同收款）。
- **可退额**：在原收款尝试行 `FOR UPDATE` 下按「实收 − 已退 − 未了结的申请（PREPARING / UNKNOWN / PREPARED / PROCESSING）」核，超额回 70086；核销授权单前先核一次，超额不耗授权单。near-pay 预建时再按它自己的账核一次。
- **先落库再预建**：PREPARING 行提交后才调 near-pay，`outRefundNo` = 尝试号（`TRA`）。明确拒绝置 FAILED 并原码回（70085 / 70086 / 70092 / 10409 CONFLICT / 10400；未登记的码回 `PAY_CHANNEL_UNAVAILABLE`）；
  契约外的码（含系统错误）、调用失败或应答对不上请求（金额、显式方式）置 UNKNOWN，刷新或补偿任务用同一尝试号重发（near-pay 幂等）。同 `Idempotency-Key` 重放返回原尝试、不再核销授权单；同 key 不同请求回 CONFLICT。
- **成功**：钱以 `REFUND_SUCCEEDED` 为准，既有路径（`StoreTerminalPaymentService#refunded`）记 `ord_payment` 退款流水并累加 `refunded_minor`；入账（APPLIED / DUPLICATE）后结果端口再按退款单号把本表置 SUCCEEDED。运营端等其他来源的退款不在本表，不受影响。
- **补偿**（并入既有终端收款补偿任务 `StoreTerminalPaymentReconcileJob`）：PREPARING / UNKNOWN 过 60 秒宽限重发预建，超过 30 分钟不再重发、按 outRefundNo 查一次定论（查不到置 FAILED `PREPARE_ABANDONED`）；PREPARED / PROCESSING 过了执行时限（near-pay 默认 30 分钟）回查，以回查为准；查不到（NOT_FOUND）置 EXPIRED，释放本端可退额；之后若到成功推送仍改 SUCCEEDED。
- **回查**：near-pay `POST /internal/pay/v1/refunds/query`（MALL，`{refundNo?, outRefundNo?}` → `PortResult<RefundView>`，NearPay 8879ab95）。NOT_FOUND 当查不到；别的拒绝或退款单号对不上当不可用，不改本地状态。near-pay 到期未执行的在查询时当场转 EXPIRED。
- **交易库新表须批准**：`ord_terminal_refund` 的审查单与 .61 脚本见 §0 S-7 行；部署顺序为先建表再发包。

