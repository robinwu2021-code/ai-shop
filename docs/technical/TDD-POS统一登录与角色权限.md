# TDD-POS统一登录与角色权限

状态：草稿（按步实现中）
关联需求：Pocket 仓库 `docs/台湾进件收款发票/04-执行计划/14-Pocket统一登录与角色权限方案.md`（D-1～D-7 于 2026-12-13 确认）；
执行方案同目录 `15-统一登录与角色权限-执行方案.md` 第 3 节；接口以同目录 `06-P3刷卡-三端契约.md` 第 6 节为准。
创建：2026-12-13 · 最后更新：2026-12-13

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
| S-7 | 退款申请单：权限或授权单、幂等、超额、事件入账、补偿回查 | 待实现 |
| S-8 | 发票设定、作废改用 `biz:invoice:setup` / `biz:invoice:void` | 待实现 |

**孤立项**：无。

## §1 现状与影响面

- 判权只读 `mch_role_point`（`BizContext#can`）；`BizPerms.ROLE_PERMS` 是种子与测试基线，由 `BizRoleSeedTest` 对 Flyway 迁移对账。
- 生产 n_base 的预置角色由 `05-seed-biz-roles.sql` 首次补种；它只补「一个码都没有」的角色，且 sha256 钉在 `run-window.sh`（12-02 窗口已执行），所以存量调整另起 `14-pos-unified-auth-perms.sql`，不改 05（与 15 号方案「同步更新 05」的偏差）。
- 会被改到的已在跑功能：预置店员不再能改库存（D-4）。商家自建的角色不受影响。

## §2 方案

### 契约变更

- 权限码：`pos:shift:own`、`pos:shift:others`、`pos:shift:dayend`、`pos:cash:drawer`、`pos:cash:out`、`pos:refund:noreceipt`、`pos:dine:void`、`pos:dine:gift`、`pos:dine:merge`、`pos:terminal:activate`、`pos:device`、`pos:device:update`。中文说明照 14 号方案 §4.2。都可在自定义角色里勾选。
- 迁移：`V748`（预置角色加减码）。测试库生成器 `gen-test-schema.py` 学会把 `JSON_REMOVE(perms, JSON_UNQUOTE(JSON_SEARCH(perms,'one','code')))` 转成 H2 字符串删除；`BizRoleSeedTest` 同步认这种写法。
- 端点（S-2）：`POST /biz/auth/password/reset/otp {principal, channel: SMS|EMAIL}` → `{expiresInSeconds, resendAfterSeconds}`；
  `POST /biz/auth/password/reset {principal, otp, newPassword(8–72), agreed?}`。两条都在登录前，加进 `BizContextFilter`、`BizGatewayEnd`、
  `CommerceRoutePolicy`、`StoreAdmissionRoutes` 的放行清单。防探测（联调会话 12-13 约定）：没有帐号的号码发码也回成功、照常计限流、不发码；
  设密码时码错与没有帐号都回 10455。被邀请、还没有用户帐号的员工第一次设密码要 `agreed=true`（建帐号要同意条款），否则 10400。
  设完撤销本人买家与商家会话，以及以 `mch_account_no` 为键的员工会话。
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
| S-7 | 刷卡退款申请（假 NearPay 端口先行） | — |
| S-8 | 发票权限码 | — |
| S-9 | 文档与部署记录 | — |

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| S-3 | `BizRoleSingleSourceFlowTest#context_carries_operator_identity`（含 pinEnabled）；`PosStaffPinMysqlTest`（关闭时可存不可验） | MySQL：BizRoleSingleSourceFlowTest 12/12；PosStaffPinMysqlTest 1/1（需 COMMERCE_MYSQL_URL） |
| S-4 | `BizManagerGrantFlowTest`（5 例：一次性与核销对位、同人 / 非本人申请 / PIN 关闭、PIN 授权与店长无权、连错 5 次锁、离线补报防重） | MySQL 5/5 |
| S-5 | `StoreSyncFlowTest`（PIN 关时空名册；绑本店设备才带 PBKDF2 且端上可复算；ETag 304 无信封；非本店设备无资料）；`PosStaffPinMysqlTest`（设定时写离线三列） | MySQL；PosStaffPinMysqlTest 1/1 |
| S-6 | `AcquiringStoreTerminalPaymentPortTest`（报文带 operatorNo，空则不发）；`BizStoreOrderTerminalPaymentControllerTest`（老板记 OWNER 帐号号） | 11/11；5/5；StoreScopedDailyRoutesFlowTest 30/30 |
| S-2 | `BizPasswordResetFlowTest`（老板重设后旧会话失效再密码登录；员工邮箱首登；码错、渠道不符、无帐号防探测） | MySQL 3/3；回归 BizAuthEmailLoginTest 3/3、ClientVersionGateFilterTest 13/13、ApiContractTest 5/5 |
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
- 70006 在这里是业务错误（HTTP 200 + code），不是安全链拦截的 HTTP 403；Pocket 按整数判断即可。

## S-5 细则（员工名册与离线 PIN）

- **PIN 关着**（默认）：`staff` 为空数组、`pinEnabled=false`（06 号契约 §6.9）。
- **PIN 开着**：列本店成员（老板与在本店有角色的人）。`staffNo` = `mch_account_no`（§6.10），工号在 `employeeCode`，`staffId` 同 `staffNo` 留给旧版本。
  `permissions` 与本人 `/biz/context.perms` 同源，老板 `["*"]`；`owner` 布尔。
- **离线资料只给绑在本店的设备**：请求带 `X-Device-Id`，且 `mch_device_binding` 里这台设备 BOUND 在本店。没带或不是本店设备，名册照常给，只是不带 `pinHash` 等字段。停用的人不给。
- **算法**：PBKDF2WithHmacSHA256，输入为 4 位 PIN 的 UTF-8 字节，盐 16 字节（每次设定或找回重设都新生成），310000 次，输出 32 字节；`pinHash`、`pinSalt` 为标准 base64，`pinAlgo=PBKDF2-SHA256`，`pinIterations=310000`。
  服务端自己的 bcrypt + pepper 不变、不出库。上线前设的 PIN 没有这份（`pinSet=true` 而无 `pinHash`），只能在线用。
- **ETag**：`version` 含 PIN 开关、成员、权限与离线哈希；带离线资料时 ETag 末尾加 `-d`。`If-None-Match` 命中回 304、无响应体。
- **已知风险（交接必写）**：拿到名册的设备可以离线穷举 4 位 PIN（1 万种，31 万次迭代下普通手机约数小时级）。缓解：只在 PIN 开着时、只给绑在本店的设备；Pocket 用 AndroidKeyStore 加密保存、72 小时有效、离线连错 5 次本机锁人。PIN 位数由用户定为 4 位（§6.9）。

