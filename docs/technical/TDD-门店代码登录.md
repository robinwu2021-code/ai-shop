# TDD-门店代码登录

状态：已实现（本地提交，未推送、未部署；生产脚本 35 待用户批准后执行）
档位：1 · 依据：Pocket `docs/台湾进件收款发票/04-执行计划/19-员工门店代码登录-详细实现方案-2026-12-13.md`（下称「19 号方案」）v3（第十五章「门店型帐号」） · 产出：本文
关联：[TDD-POS统一登录与角色权限](./TDD-POS统一登录与角色权限.md)（店长授权、设备绑定、角色）
创建：2026-12-13 · 最后更新：2026-12-13

契约变动：库表（`mch_store` 加门店代码两列与唯一键；`mch_login_log` 加 4 列与 1 个索引；`mch_device_binding` 加设备密钥 3 列；`sys_sequence` 加 1 行；v3：`mch_account` 加 `account_kind` / `pwd_change_required` / `temp_pwd_expires_at` / `temp_pwd_issued_by`，`usr_account` 加 `account_origin`）；端点（新 grantType、新增 A9 / A12 / A13 / O2 / O3，A1/A2/A3/A5/A6/A7/A8/A11/O1 加字段）；1 个配置项 `shop.store-login.backfill.enabled`；v3 新增权限码 `biz:staff:pwd-reset`（V755、生产脚本 17）、错误码 10476 `PASSWORD_CHANGE_REQUIRED` / 70105 `CONTACT_IN_USE` 与三语词条。v2 部分不新增错误码（原因见 §6）。

## §0 需求落点

| 19 号方案 | 落点 |
|---|---|
| §2 门店代码 `yymm` + 1000–9999、全局唯一、发放后不变 | `StoreLoginCodeAllocator`（游标 `sys_sequence.store_login_code`，`JdbcDocumentNumberRepository` 独立事务领号；`uk_mch_store_login_code` 兜撞码） |
| §2.4 建店即发码、补偿任务补发 | 4 条建店路径插入后调 `StoreLoginCodes.ensure`；`StoreLoginCodeBackfillJob` + `LoginCodeBackfillTimer`（5 分钟，shedlock） |
| §3.3 老板 1001、员工从 1002 依次分配、1001 保留、老板编号不可改 | `EmployeeCodes`（锁主体行分配；`requireAssignable`）；`MerchantPortImpl.ensureOwnerStaff`；`MerchantStaffServiceImpl.add/addWithLogin/updateLogin` |
| §12.7 存量员工编号整理 | `EmployeeCodes.normalize` + `EmployeeCodeBackfillJob`；转让老板后同样调用 |
| §4.1–4.3 门店代码 + 员工编号 + 密码登录，进入直接落店 | `BizIdentityController`（`STORE_EMPLOYEE_PASSWORD`、`storeCode`、`X-Device-Id/Token`）→ `LoginIdentityServiceImpl.verifyStoreEmployee`；票据凭证 `STORE_EMP`；`IdentityChoice.preselectedStoreNo`；`enter` 的 `EnterResponse` 带门店 |
| §4.2 第 6 步按人核密码 | `AuthService.verifyPasswordOf(userNo, raw)` |
| §4.4 店长授权支持员工编号 | `ManagerGrantService.passwordApprover` + `EmployeeCodeAccounts` |
| §5.1 四个限流键、只计失败、两种登录共用人的额度 | `RateLimiter.peek`；`StoreLoginGuard`；`AuthServiceImpl.loginByPassword` 加 `pwd:login:user:{userNo}` |
| §5.3 设备密钥 | `DeviceBindingService.bind(..., issueSecret)` / `verifySecret` / `revoke`；解绑清密钥 |
| §5.4/5.5 门店告警、老板登录通知、登录日志 | `StoreLoginGuard`（`notify_message` 站内信；`mch_login_log` 新列） |
| A1–A11、O1–O3 | 见 §2 端点表 |

## §1 验收标准

- AC1（I1）：店员在本店绑定设备上用门店代码 + 编号 + 密码登录，票据只含这一个身份并预选这家店；`enter` 后 `currentStoreNo` 就是这家店。
- AC2（I2）：老板 1001 可登录主体内任一门店，并收到站内通知；别的主体的门店代码失败。
- AC3（I3）：编号不存在、密码错、不属于这家店、没设密码、门店代码不存在：一律 10456，`mch_login_log.reason` 各不相同；关店在密码通过后回 70006 `STORE_CLOSED`。
- AC4（I4）：手机号密码与门店代码登录是同一个密码；重设后两种都只认新密码。
- AC5（I5）：人 10 次 / 门店 50 次 / IP 30 次 / 设备 20 次（15 分钟），只计失败；两种登录共用人的额度；门店满时通知老板。
- AC6（I6）：设备没绑、绑到别家店、密钥错、改绑后的旧密钥 → 70006 `DEVICE_NOT_BOUND`；没有 `pos:device` 的人绑定不发密钥；对还绑着的同一家店重绑时保留原密钥（换店、已解绑照旧清空）。
- AC7（I7）：店长授权可用员工编号 + 密码，只在当前主体内找人。
- AC8（I8）：旧版 `EMPLOYEE_PASSWORD` 不受影响。
- AC9（U1–U5）：门店代码格式、撞码跳号、并发唯一、游标不回退、当月用尽返回空不抛错。
- AC10（U6/U9）：两个补偿任务可重复执行、重跑不变。
- AC11（U7）：所有 `MchStoreMapper.insert` 调用方都调了 `ensure`（`DevSeeder` 白名单）。
- AC12（U8）：员工编号分配与 1001 规则；A8 改号回 `notice`。
- AC13（I9）：A7 `accountKind=STORE_ONLY` 返回临时密码（4 位数字，2026-12-23 用户定；原为 10 位）与过期时间；建出的 `usr_account.account_origin=STAFF`，`usr_identity` 只有一条 PASSWORD；带手机或 Email、缺门店或角色 → 10400。
- AC14（I10）：临时密码登录的票据带 `mustChangePassword`；`enter` 不带新密码 → 10476；新密码太短或与临时密码相同 → 10400；改密后进入，临时密码随即失效。
- AC15（I11）：临时密码过 24 小时 → 10456（`mch_login_log.reason=TEMP_PASSWORD_EXPIRED`）；A12 重发后旧的失效、旧会话被登出；同键重放返回同一个；临时密码不进审计。
- AC16（I12）：店长（`biz:staff:pwd-reset`）只能给本店、角色都不是店长的门店型员工重发；另一位店长、别家门店员工 → 70006 `TARGET_NOT_MANAGEABLE`；联络型员工 → 10409 `NOT_STORE_ONLY`；店员（没有这个权限码）→ 70006。
- AC17（I13）：A13 补手机号：已被本主体员工或任何帐号登记 → 70105；验证码通过后转联络型、密码不变；STAFF 帐号在 C 端验证码登录被拒。

## §2 设计

### 迁移与生产脚本

- `V753__store_login_code.sql`：`mch_store.login_code CHAR(8)` / `login_code_at`、`uk_mch_store_login_code`；`mch_login_log` 加 `login_method` / `store_no` / `mch_account_no` / `device_id` 与 `idx_mch_login_store`；`sys_sequence` 插 `store_login_code`。
- `mch_device_binding` 不在 Flyway 链上（表由平台脚本建），只写进测试 `V2__platform_supplement.sql` 与生产脚本 35。
- `deploy/ume/v2-166-release/35-store-login-code.sql`：目标库 **n_base**（.81 主数据源）；每条 ALTER 先查 `information_schema`，可重复执行；含回滚 SQL。**执行须用户批准。**
- v3：V753 与脚本 35 同时加 `mch_account` 四列、`usr_account.account_origin`（NOT NULL 带默认值，旧包照常插入；新包缺列会报错，所以**先跑脚本、后换包**）。
- `V755__staff_pwd_reset_perm.sql`：店长预置角色加 `biz:staff:pwd-reset`；生产对应 `deploy/ume/n-base-four-domains/17-staff-pwd-reset-perm.sql`（功能点与 `mch_role_point` 行，可重复执行；不追加到已执行的 14，22 号合并定）。

### 端点

| # | 端点 | 变化 |
|---|---|---|
| A1 | `POST /biz/auth/identities` | `grantType=STORE_EMPLOYEE_PASSWORD`、`storeCode`；响应加 `preselectedStoreNo`；v3 加 `mustChangePassword` |
| A2 | `POST /biz/auth/identities/enter` | STORE_EMP 票据进入后落在预选门店；v3 收 `newPassword`（要改密时必带，否则 10476） |
| A3 | `POST /biz/devices/current/store` | 响应平铺原上下文 + `loginCode` + `deviceToken`（只发给有 `pos:device` 的人） |
| A4 | `DELETE /biz/devices/current` | 解绑清密钥 |
| A5 | `GET /biz/context` | 加 `loginCode`（`employeeCode` 已有） |
| A6/A7 | `GET/POST /biz/staff` | 老板行 1001；不传编号时自动分配；v3：`StaffVO` 加 `accountKind` / `pwdChangeRequired`；A7 收 `accountKind=STORE_ONLY`，响应平铺员工 + `tempPassword` / `tempPasswordExpiresAt`（只此一次；联络型不出这两项） |
| A8 | `POST /biz/staff/login` | 1001 → 10400 `EMPLOYEE_CODE_RESERVED`；撞号 → 10409 `EMPLOYEE_CODE_TAKEN`；改老板编号 → 70006；成功带 `notice` |
| A9 | `GET /biz/staff/next-employee-code` | 新增，`biz:store:admin` |
| A10 | `POST /biz/auth/manager-grants` | `principal` 4–8 位数字按员工编号 |
| A11 | `GET /biz/store/list`、`GET /biz/store` | 加 `loginCode` |
| A12 | `POST /biz/staff/temp-password` | 新增，`biz:staff:pwd-reset`（老板预置 `*` 也满足）；头 `Idempotency-Key`；体 `{mchAccountNo}`；响应 `{tempPassword, expiresAt}` |
| A13 | `POST /biz/staff/contact` | 新增，`biz:store:admin`；体 `{mchAccountNo, loginPhone｜loginEmail, otp?}`：不带 `otp` 发码（`{sent:true}`），带 `otp` 确认（`{staff}`） |
| O1 | `GET /ops/stores?loginCode=` | 按门店代码搜；`StoreGovernVO.loginCode` |
| O2 | `GET /ops/login-logs` | 新增，`merchant:merchant:read` |
| O3 | `POST /ops/device-bindings/revoke` | 新增，`merchant:merchant:ban`；写审计 |

### 模块

| 文件 | 内容 |
|---|---|
| `shop-merchant/.../service/StoreLoginCodes`、`impl/StoreLoginCodeAllocator` | 发码 |
| `shop-merchant/.../service/impl/EmployeeCodes` | 员工编号分配、整理 |
| `shop-merchant/.../job/StoreLoginCodeBackfillJob`、`EmployeeCodeBackfillJob`、`LoginCodeBackfillTimer` | 补偿 |
| `shop-merchant/.../service/impl/DeviceBindingServiceImpl` | 设备密钥签发、核对、停用 |
| `shop-gateway/.../merchantbridge/impl/StoreLoginGuard` | 限流、通知、登录日志 |
| `shop-gateway/.../merchantbridge/impl/EmployeeCodeAccounts` | 编号 → 人（登录与授权共用） |
| `shop-gateway/.../merchantbridge/impl/LoginIdentityServiceImpl` | `verifyStoreEmployee`、STORE_EMP 票据 |
| `shop-gateway/.../portal/ops/OpsStoreLoginController` | O2、O3 |
| `shop-base/.../ratelimit/RateLimiter`、`InMemoryRateLimiter` | `peek` |
| `shop-core/.../user/service/AuthService`、`impl/AuthServiceImpl` | `verifyPasswordOf`、人的共用额度；v3：`createStaffAccount`、`bindStaffContact`、`contactTaken`，C 端入口排除 STAFF |
| `shop-merchant/.../service/impl/TempPasswords` | v3：临时密码生成、24 小时、同键重放 |
| `shop-merchant/.../service/impl/MerchantStaffServiceImpl` | v3：`addStoreOnly`、`tempPasswordTarget`、`markTempPassword`、`contactTarget`、`convertToContact` |
| `shop-gateway/.../merchantbridge/impl/StoreOnlyStaffService` | v3：跨 usr / mch 两个模块的编排（A7 分支、A12、A13），一个 PLATFORM 事务 |

## §5 测试

2026-12-13，本机 MySQL（`SHOP_TEST_DB=mysql`），提交 `96015d92e`。**只跑本次相关的测试，未跑全量回归。**

| 类 | 覆盖 | 结果 |
|---|---|---|
| `StoreLoginCodeAllocatorTest` | U1–U5 | 5/5 |
| `EmployeeCodesTest` | 编号分配、保留号 | 2/2 |
| `StoreInsertAssignsLoginCodeTest` | U7 | 1/1 |
| `StoreEmployeeLoginFlowTest` | I1–I8、U6、U8、U9 | 11/11 |
| `StoreOnlyStaffFlowTest` | I9–I13 | 5/5 |
| `DeviceStoreSwitchTest` | A3 设备密钥 | 3/3 |
| `BizManagerGrantFlowTest` | A10 | 5/5 |
| `BizRoleSingleSourceFlowTest` | A8 老板编号 70006 | 12/12 |
| `BizEndpointPermTest` | A9、A12、A13 权限登记 | 10/12：两红是 `/biz/print/*`，基线上同样红 |

另：`gen-platform-test-schema.py --check`、`gen-mysql-test-schema.py --check`、`check-app-backend-orphan.py --check`、`check-ops-orphan.mjs --check`、`packages/shared` `biz-contract-fields` 8/8 通过；
`check-generated-docs` 与 `check-shared-guards` 的其余红项与 `84bd7c278` 逐项相同。

## §6 偏差说明

| 19 号方案 | 实现 | 原因 |
|---|---|---|
| 门店角色查 `mch_store_role` | 查 `mch_grant` 的 ROLE 行（`StoreRoleGrants`） | n_base 已没有 `mch_store_role` 表 |
| §12.1 写「n_platform」 | 生产脚本 35 落 n_base | .81 主数据源与平台数据源都是 n_base |
| 设备密钥列进迁移 | 只进脚本 35 与测试 V2 补充 | `mch_device_binding` 不在 Flyway 链上 |
| 第 4 步「login_user_no 不为空」 | 老板按 `user_no`；手机号员工 `login_user_no` 为空时按登录手机号的凭证找人 | 老板行没有 `login_user_no`；与现有员工号登录 `matchesEmployeeCredential` 同一口径 |
| `/biz/context` 的 `currentStore{}` / `me{}` | 平铺 `loginCode`；`employeeCode` 已有 | 现有 `BizContextVO` 是平铺结构，不改形状 |
| 新错误码 `EMPLOYEE_CODE_RESERVED` / `TAKEN` | 10400 / 10409 + `reason` | 与现有 `BizDetailedException` 原因写法一致，不新增错误码与 i18n |
| 补偿任务挂作业平台 | 自带定时器 + shedlock | .81 `SHOP_JOB_ENABLED=false`、profile 只有 api,ops，作业与 `@Scheduled` 都不会跑 |
| `identityNo` 示例 `MCH:…` | 沿用现有 `STAFF-…` / `OWNER` | 不改现有身份号格式 |
| 同键重放返回同一密钥 | 本实例内存留 10 分钟；跨实例重放返回空 | 原文不落库（`RequestIdempotencyPort` 会把结果写库） |
| — | 转让老板后重新整理编号（新老板 1001，原老板挪到新号） | 方案没写转让；保持「老板 = 1001」不变量 |
| — | 设备不符、门店代码不存在只计 IP 与设备，不计门店与人 | 方案 §4.2 第 7 步只列第 2、4、5、6 步计失败 |
| §15.2 `findOrCreate` 排除 STAFF | 排除放在 C 端入口：`login()`、`loginByWxPhone`、`ensureAccountByPhone` | B 端验证码登录也走 `enterVerified → findOrCreate`；放进 `findOrCreate` 会让补过手机号的门店型员工在 B 端也登不进 |
| §15.3 员工变更记录「重發臨時密碼」 | 动作码沿用 `STAFF_PHONE_CHANGE`（登录方式变更），`detail` 写「重發臨時密碼」 | 新动作码要三端跟着加翻译；这次不动端上 |
| §15.3 店长「在自己门店」 | 按请求的当前门店（`X-Store-No`）判：目标在这家店有角色、所有门店的角色都不是店长 | 店长的权限本来就按当前门店算 |
| §15.5 A12 同键重放 | 本实例内存 10 分钟，且只在那个临时密码还没被改掉或换掉时返回 | 原文不落库；多实例或重启后重放会发新的，旧的随即失效 |
| §15.5 A13 一个端点两步 | 不带 `otp` 发码、带 `otp` 确认 | 方案只写了一个端点 |
| — | 重发临时密码同时覆盖员工自己设的密码 | 重发就是「忘了密码」的那条路；不覆盖的话旧密码仍可用 |
