# TDD-商家端独立登录与员工帐号

状态：**草稿（开发计划，待用户确认）**
档位：2 · 依据：用户 2026-12-15 决定（见表结构方案 §1、§9）· 新表族、跨端、不可逆数据迁移
关联：`方案-B端账号员工门店权限表设计-2026-12-15.md`（第 4 版，表结构已定）；Pocket《员工模块-API 与数据库对齐》（A1–A6）
创建：2026-12-15

## 一句话

商家端（老板、员工）改用自己的登录表 `mch_login` / `mch_login_credential`，不再读写会员 `usr_*`；
所有登录人（含 751 位老板）发新 `MLG` 号并迁移身份键；同时落地员工模块 P2 / P3（老板设密码、重设、员工本人改密码与联络方式）。

## §0 对账一 · 需求 → 设计

| AC | 需求（Given / When / Then 缩写） | 落点 |
|---|---|---|
| AC1 | 商家端登录、凭证、会话、权限不读写 `usr_*` | 新 `MerchantLoginService`；`AuthService` 商家端调用全部移除；架构测试禁止商家端包引用 `usr_*` 与 `AuthService` |
| AC2 | 迁移后老板用原 Email / 手机 + 原密码登录成功，进入原有全部主体 | 脚本 47 复制凭证；`LoginIdentityServiceImpl` 改查 `mch_login_credential(scope_key='*')` |
| AC3 | 员工用「门店代码＋员工编号＋密码」登录 | `verifyStoreEmployee` → `mch_account.login_no` → PASSWORD |
| AC4 | 员工用手机 / Email 验证码登录，只列出已验证号码对应的身份 | `list()` 走 `idx_cred_value`，过滤 `verified_at` |
| AC5 | 员工不能用手机＋密码登录 | 密码登录只查 `scope_key='*'` |
| AC6 | A1 老板建员工：带密码则用之；不带用预设密码并要求首登改密；未配预设密码则拒绝 | `POST /biz/staff` 加 `password`；配置 `shop.staff.default-password` |
| AC7 | A2 只有老板能重设本主体员工密码，吊销其会话；不能重设全局登录人；店长 70006（2026-12-24 用户改定）。店长只能给本店、非店长员工重发临时密码 | `POST /biz/staff/password`；`/biz/staff/temp-password` |
| AC8 | A3 只有老板能改员工手机 / Email / 编号，免验证码；店长 70006（2026-12-24 用户改定）；本轮不支持清除 | `POST /biz/staff/login`（已有）改写到凭证表，权限码 `biz:store:admin` |
| AC9 | A4 / A5 员工本人改密码（先验旧密码）、改手机 / Email（两步验证码） | `POST /biz/staff/me/password`、`POST /biz/staff/me/contact` |
| AC10 | A6 `GET /biz/auth/account` 对员工返回 `loginEmail`、`employeeCode` | `BizAccountController` |
| AC11 | 商户端密码 6–32 位 | 已实现（dd5bd9bfc），新服务沿用 |
| AC12 | 迁移：751 老板、18 员工各得登录人；13 名员工按主体从 1001 起补编号；身份键改写；历史记录可反查 | 脚本 47；`migrated_from_user_no` 反查 |
| AC13 | 会员令牌不能再换成商家身份 | 删除 `/mp/user/switch-to-merchant` 及其只读版 |
| AC14 | 员工密码 / 联络方式 / 登录资料变更进统一审计 | `StaffAuditLogger` 补 3 个动作码 |
| AC15 | 老板移转给员工后，新老板以全局登录人登录 | `OwnershipTransferServiceImpl` |
| AC16 | 老板开新店（验证码 → `NEW_OWNER`）建的是商家登录人 | `LoginIdentityServiceImpl` `NEW_OWNER` 分支 |
| AC17 | 运营代商家建店、建自营店：老板是按手机 / Email 找到或新建的商家全局登录人（不设密码），不建会员帐号 | 新 SPI `MerchantOwnerProvisionPort`（shop-base，实现在 shop-merchant）；`OpsMerchantApplyController#applyOnBehalf`、`SelfOperatedServiceImpl` 改用它 |

**孤立项**：无。会员端（C 端）帐号与权限不在本 TDD。

## §1 现状与影响面

- **现状**：老板以会员 `usr_account` 登录（751 人，现网 `n_base`），会话 `subject_kind=USR`、身份键 `user_no`；员工 `mch_account.login_user_no` 指会员帐号，密码在 `usr_identity`。员工操作已走统一审计（`StaffAuditLogger`）。
- **会被改到的**（逐项见 §2 模块表）：登录与身份全链路、会话校验、老板身份键（集团所有人、主体所有人、申请单）、员工模块、老板移转、会员端切换商家入口、测试种子与测试 schema。
- **明确不受影响**：交易库（n_trade_full 一行不改）；`mch_role` / `mch_role_point` / `mch_grant`；门店表；near-pay 历史数据；会员端登录。
- **对外影响**：老板会话 `userNo` 与收款 `operatorNo` / `X-Staff-No` 变成新 `login_no` —— 通知 Pocket、NearPay。

## §2 方案

### 契约变更

- **库表**（n_base，平台基础库；交易库不动）：
  - 脚本 `46-merchant-login-schema.sql`（只加不删，旧包可照跑）：新建 `mch_login`、`mch_login_credential`；`mch_account.login_no`、`mch_entity.owner_login_no`、`mch_entity_apply.applicant_login_no`、`mch_entity_creation_request.applicant_login_no`；`mch_trusted_device.account_no → login_no`；`mch_pos_staff_pin` 唯一键。
  - 脚本 `47-merchant-login-migrate.sql`（数据，可重跑）：建登录人、复制凭证（手机换算 E.164）、回填 `login_no`、改写 `mch_group.owner_actor_no`（`USER:<user_no>` → `USER:<login_no>`，前缀不变）、补员工编号、搬临时密码状态。附 `47-merchant-login-rollback.sql`（按 `migrated_from_user_no` 把 `owner_actor_no` 里的号还原为旧会员号，供退回旧包）。
  - 脚本 `48-merchant-login-freeze.sql`（新包稳定一版后）：`mch_account.login_no NOT NULL`；删除冻结列。
  - 设计 DDL：`retail-ddl/merchant-login-tables.sql` → `01-n_platform.sql`（生成器），测试 schema 重新生成。
- **端点**：新增 `POST /biz/staff/password`、`POST /biz/staff/me/password`、`POST /biz/staff/me/contact`；改 `POST /biz/staff`（加 `password`）、`GET /biz/auth/account`（加字段）；删除 `POST /mp/user/switch-to-merchant`、`/mp/merchant/apply` 三个端点（§6 偏差 18）；`/biz/auth/*` 路径不变。
- **权限码**：无新增。2026-12-24 用户改定：A2、A3 只有老板能用（`biz:store:admin`），`biz:staff:pwd-reset` 只管临时密码；以下是 12-15 的原定，对 A2、A3 作废。`biz:staff:pwd-reset` 含义扩为「管理本店员工登录资料」：A2、临时密码、A3（`/biz/staff/login` 由 `biz:store:admin` 改认它）共用；店长范围放宽到本店所有非店长员工。说明文案四语改写（表结构方案 §12、§13，用户 2026-12-15 定）。
- **i18n**：新错误原因 `PERSONAL_ACCOUNT` 不再需要（员工都是本主体登录人）；新增 `DEFAULT_PASSWORD_NOT_CONFIGURED`、`SAME_AS_DEFAULT_PASSWORD` 文案（四语）。
- **配置**：`shop.staff.default-password`（`application.yml` 默认 `666666`，`SHOP_STAFF_DEFAULT_PASSWORD` 可覆盖；密码传空字符串等同不传）。

### 模块设计（开发顺序即 W 编号）

| W | 动作 | 路径 | 说明 |
|---|---|---|---|
| W1 | 新增 | `docs/technical/design/schema/retail-ddl/merchant-login-tables.sql`、`scripts/gen-retail-ddl.py` | 设计 DDL 真源；重生成 01 与测试 schema |
| W1 | 新增 | `deploy/ume/v2-166-release/46-merchant-login-schema.sql` + 审查单 | 只加列加表 |
| W2 | 新增 | `shop-merchant`：`MchLogin`、`MchLoginCredential` 实体与 Mapper（`lookup_value` NEVER 写） | MyBatis-Plus |
| W2 | 新增 | `MerchantLoginService`（+Impl） | 建登录人、设 / 验密码（`PasswordHasher`，6–32）、按号找人（全局 / 主体 / 跨主体已验证）、改凭证、停用、吊销会话；手机统一经 `PhoneRegions.e164` |
| W3 | 修改 | `LoginIdentityServiceImpl`、`BizAuthController`、`BizIdentityController`、`PasswordResetServiceImpl`、`StoreOnlyStaffService`（改名 `StaffLoginAccounts`）、`PosPinRecoveryService`、`ManagerGrantService` | 全部改调 `MerchantLoginService`；`NEW_OWNER` 建 `mch_login(origin=SIGNUP)`；旧 `/biz/auth/login` 不再发会员令牌 |
| W3 | 修改 | `SubjectKind.USR` 指向商家登录人（名字不改，§6 偏差 2）、`mch_session` 签发与校验、`PayBizSessionVerifier`、`DbAccountSessionVerifier`、`IdentityLoader` | 会话主体改认 `login_no`；去掉 `JOIN usr_account` |
| W4 | 修改 | `BizIdentityResolverImpl`、储值授权三处、`ManagementRepository`、`StoreRelinkLocalPolicy`、`HostStoreCreationAuthority`、`BizMerchantController#myApply` | 老板身份键随会话号变为 `USER:<login_no>`（13 处代码不改）；查询改 `owner_login_no` / `applicant_login_no` |
| W4 | 修改 | `OwnershipTransferServiceImpl` | 移给员工时为其建全局登录人并改挂（AC15） |
| W4 | 新增 | `LegacyActorResolver` | 历史 `created_by` / `operator_no` 中的会员号经 `migrated_from_user_no` 反查显示名 |
| W5 | 修改 | `BizStaffController`、`MerchantStaffServiceImpl`、`BizAccountController`、`StaffAuditLogger`、`BizPerms` | A1、A2、A4、A5、A6；A3 改权限码；店长范围规则一处（A2 / A3 / 临时密码共用）；审计动作码 `STAFF_PWD_RESET`（临时密码现误记 `STAFF_PHONE_CHANGE`，一并改）、`STAFF_CONTACT_CHANGE`、`STAFF_LOGIN_CHANGE`；接口清单见表结构方案 §11 |
| W6 | 删除 | `MpUserController#switchToMerchant`、`AuthServiceImpl` 对应两段、`/mp/merchant/apply` 写端点 | AC13 |
| W6 | 修改 | `AuthServiceImpl` | 删掉 `createStaffAccount` 等只给商家端用的方法 |
| W7 | 新增 | `deploy/ume/v2-166-release/47-merchant-login-migrate.sql`、`47-merchant-login-rollback.sql` | 第 0 步核对（全为 0 才继续），分步可重跑，末步复核计数 |
| W8 | 修改 | `TestIdentityService`、`DevSeeder`、测试 schema、受影响的集成测试 | 测试密码与种子改写商家登录表；测试建店脚手架换成共享的商家登录人建店，之后删 `/mp/merchant/apply` 写端点与 c-app「我的」页入驻入口（§6 偏差 15） |
| W9 | 新增 | 架构测试 `MerchantLoginIsolationTest` | AC1：商家端包不得引用 `usr_*` 表、`UsrAccount`、`UsrIdentity`、`AuthService` |

### 关键接口

```java
public interface MerchantLoginService {
    Login createGlobal(String displayName, Credentials verified);                 // 老板注册 / 移转
    Login createForEntity(String entityNo, String displayName, String rawPassword, // 员工；rawPassword 空 = 预设密码 + 必须改
                          String phone, String email, String setBy);
    Login verifyPassword(String principal, String rawPassword);                    // 只查 scope '*'
    void  verifyPasswordOf(String loginNo, String rawPassword);
    void  setPassword(String loginNo, String rawPassword, String setBy, boolean mustChange);
    List<Login> findVerified(String type, String value);                           // 验证码登录：全局 + 各主体已验证
    void  changeCredential(String loginNo, String type, String value, boolean verified);
    void  revokeSessions(String loginNo, String reason);
}
```

### 上线顺序

1. 166（验收环境）：脚本 46 → 备份 → 停旧包 → 47 → 起新包 → 冒烟（老板原帐密登录、员工门店代码登录、验证码登录、A1–A6）。
2. 通知 Pocket（老板 `userNo` 变化）、NearPay（老板 `operatorNo` 变化）。
3. 运营端把「小程序显示商家入驻入口」关掉（§6 偏差 20）。
4. .81：同顺序；保留旧包与 `47-merchant-login-rollback.sql`。每一步（脚本、换包）都先请用户批准。
5. 稳定一版后跑 48（冻结列删除）。

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A 商家端独立登录表，全部发新号并迁移身份键 | 与会员彻底分开；号段统一 | 改写 2 张表身份键、改 13 处代码；老板会话号与收款操作员号变化 | ✅ 用户定 |
| B 迁移来的老板沿用会员号 | 改动小 | 两套号字面相同，易混 | ❌ 用户选 A |
| C 员工继续用会员帐号（`account_origin=STAFF`） | 改动最小 | 会员与员工混在一起 | ❌ 违反用户规则 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 迁移后旧包读 `owner_actor_no` 的 `USER:` 前缀失效 | 回退旧包时老板看不到集团 | `47-merchant-login-rollback.sql` 还原；新包上线前不改写（47 与换包同一窗口） |
| 老板 `operatorNo` 变化 | near-pay 按人统计 / 对账出现新旧两个号 | 提前通知 NearPay；历史单不改 |
| 手机号换算 E.164 撞号 | 迁移中断 | 第 0 步预检，非 0 即停 |
| 会话全部吊销 | 所有商家用户需重新登录 | 选低峰窗口；提前通知 |
| 漏改的商家端代码仍读 `usr_*` | 登录或判权异常 | W9 架构测试 + 全量集成测试 |

## §5 对账三 · 实现 → 需求（测试，实现时填真实输出）

| AC | 测试 | 跑过 | 消融 |
|---|---|---|---|
| AC1 | `MerchantLoginIsolationTest`（不依赖会员登录服务 / 实体 / 建号接口；SQL 不出现会员表；不再用冻结的 `mch_account.user_no` 认人） | ✅ 3/3 | 加一处 `usr_identity`、一处 `AuthService` 引用、财务收件人改回 `user_no` → 三条全红 |
| AC2 | `MerchantLoginMigrationMysqlTest#migratesRerunsAndRollsBack`（老板 Email / 手机 / 密码哈希原样进 `scope_key='*'`，名下各主体都挂到同一登录人） | ✅ 数据层；「迁移后用原密码真实登录」留到 166 冒烟 | |
| AC3 | `StoreEmployeeLoginFlowTest` | ✅ 11/11 | |
| AC4–AC5 | `MerchantStaffLoginRulesFlowTest#otpListsOnlyVerifiedStaffNumbers`、`#staffPhonePasswordIsRejected` | ✅ | |
| AC6–AC10 | `StoreOnlyStaffFlowTest`（W5 五例：`addWithDefaultOrGivenPassword` A1、`onlyOwnerResetsPassword` A2、`onlyOwnerUpdatesLogin` A3、`staffChangesOwnPassword` A4/A6、`staffSetsOwnContact` A5；I12 / I13 改为放宽后的范围） | ✅ 10/10；连同 `StoreEmployeeLoginFlowTest` 11/11、`BizPasswordResetFlowTest` 4/4、`StoreAndStaffFlowTest` 15/15、`BizRoleSingleSourceFlowTest` 12/12、`BizAccountFlowTest` 11/11（MySQL） | 拿掉 `create` 的预设密码回退 → A1 用例红 |
| AC11 | `BizPasswordResetFlowTest#merchantPasswordIsSixToThirtyTwo`（已有） | ✅ 4/4（dd5bd9bfc） | |
| AC12 | `MerchantLoginMigrationMysqlTest`（真跑 46、47、47-merchant-login-rollback：登录人、E.164 换算、已验证规则、补号 1002 起跳过占用、身份键、重跑无变化且不踢新会话、回退后可再迁；五种脏数据各自中止且一行不写） | ✅ 2/2（MySQL，造数；现网 751 / 18 / 13 由脚本第 0 步打印核对） | 本次实跑先红后绿：同句两次读临时表 |
| AC13 | `MpUserSwitchRemovedTest#memberTokenCannotBecomeMerchant`；`MpEndpointAuthTest` 删去该端点登记 | ✅ 1/1（MySQL） | 恢复切换端点 → 用例红 |
| AC14 | `StoreOnlyStaffFlowTest#onlyOwnerResetsPassword`（审计不含密码）；动作码 `STAFF_PWD_RESET` / `STAFF_LOGIN_CHANGE` / `STAFF_CONTACT_CHANGE` 由 `StaffAuditLogger` 常量写入 | ✅ | |
| AC15 | `MerchantStaffLoginRulesFlowTest#newOwnerSignsInWithHisGlobalLogin`（新老板验证码登录进原主体；原老板旧会话立刻降权） | ✅ | |
| AC16 | `MerchantFlowReviewFixesTest#unifiedLoginCreatesMerchantLoginOnly`、`BizIdentityNativeMysqlTest` | ✅ | |

## §6 对账二 · 设计 → 实现（实现完再填）

| 偏差 | 说明 |
|---|---|
| 1. `mch_session`、`mch_login_log`、`auth_ticket` 不加 `login_no` | 三张表与会员、运营的同名表共用存取代码（`SessionDao`、`LoginLogDao`、票据服务），主体号一直存在 `user_no` 列（员工会话本来就存 `mch_account_no`）。老板会话改存 `login_no`、`subject_kind=LOGIN` 即可区分，另加一列只会多一个要同步的真源。W1 提交后、任何脚本执行前改掉（脚本 46 改为改两条列注释） |
| 2. 老板会话主体类型名沿用 `USR`，不改 `LOGIN` | `USR` 已落在交易结账授权、方案购买的操作人类型里，也在与支付的委托身份契约中（`MERCHANT`+`USR` = 老板）。改名要改跨服务契约与存量数据。保留名字、只换指向：商家端池的 `USR` 由 `MerchantOwnerIdentityLoader` 从 `mch_login` 载入，号码是 `login_no`。用户 2026-12-15 确认「Keep, numbers only」 |
| 3. 集团所有人键沿用 `USER:` 前缀 | 键由会话现算（`"USER:"+userNo`），会话号换成 `login_no` 后自动变成 `USER:<login_no>`；迁移只把 `mch_group.owner_actor_no` 里的号换成新号。改 `LOGIN:` 要动 13 处代码与存量键，功能无差别。用户同日确认 |
| 4. 老板帐号设置（换手机、绑 / 换 Email、注销）一并切到 `mch_login*` | 原计划只换登录；这几项也读写会员表，不切就还缠在一起。改动记在 `mch_login_log`（事件 `PHONE_CHANGE` / `EMAIL_BIND` / `EMAIL_CHANGE` / `DEREGISTER`，`reason` 写脱敏的「旧→新」），不另建表。老板注销只停商家登录人、他的成员行与门店，不动会员帐号；会员端注销、换手机也不再碰商家数据、不再因「名下有店」挡注销（删 `MerchantDeregisterPort`）。用户 2026-12-15 确认「全部切开」 |
| 5. 冻结的会员号列不改名、改存 `login_no` | `mch_operating_entity.owner_user_no`、`mch_store_entity_claim.owner_user_no`（.61 都是 0 行）、`mch_entity_apply.user_no`（同时写 `applicant_login_no`）、`mch_entity_creation_request.user_no`（主键，NOT NULL；同时写 `applicant_login_no`）列名不动，值换成商家登录人号。改名要动主键与存量，功能无差别 |
| 6. `mch_login` 加 `market` 列 | 开首店时决定经营市场原本读会员帐号地区（`usr_account.market`）。新老板注册时取登录票据的市场写入；迁移从原会员帐号复制；员工为空。已并入脚本 46。用户同日确认 |
| 7. 老板移转（AC15）的新老板 | 接手的员工若手机 / Email 已有全局登录人就挂那个，否则用它建一个（`origin=TRANSFER`），员工登录人停用；同时改 `mch_entity.owner_login_no`。没有任何联络方式的门店型员工不能接手（`CONFLICT` / `NEW_OWNER_CONTACT_REQUIRED`） |
| 8. 商家微信订阅消息暂不可达 | 商家与会员分开后，老板 / 员工的会话主体号不再是会员号，订阅消息按会员号查不到小程序 openid，来单、售后等微信订阅静默跳过（站内信、App 推送、短信、企微群照发）。补法是给商家登录人绑 openid（`mch_login_credential` 加 `WX_OPENID_MP`，B 端小程序登录后绑定、只用于发消息），用户 2026-12-15 决定本轮不做；依赖它的 8 条测试标 `@Disabled` 并指向本条 |
| 9. 代商家建店、自营店（AC17）原不在 W 计划内 | 两个入口仍按手机号建会员帐号当老板，审核通过后 `owner_login_no` 会写进会员号，老板在商家端看不到这家店。端点契约不变，只换内部取号：手机找 `scope_key='*'` 的已验证手机凭证，没有就建（`origin=SIGNUP`、不设密码，老板首次用验证码登录）；Email 只认已有的商家登录人（与原来「只认已注册 Email」一致）。用户 2026-12-15 确认本次一起改 |
| 10. 邻居自提点「自家供货」降级只认迁移来的老板 | 准入矩阵判「供货方就是自提点运营者」比的是自提点 `owner_ref`（会员号）与老板。老板改成商家登录人后，比对改用 `mch_login.migrated_from_user_no`；分开后新注册的老板没有会员号，判不出同一人，自家邻居自提点不会被降级。邻居自提点是大陆社区功能，台湾不涉及；要补需另定「商家登录人 ↔ 会员」的对应口径 |
| 11. A1 只给手机时仍走「已停用的重新启用」 | 离职再回来是常事，沿用原 `add` 分支；加回已有员工时，只有老板明确传了 `password` 才覆盖他原来的密码，不用预设密码冲掉员工自己设的 |
| 12. 被邀请员工首次用 Email 找回密码仍要同意条款 | 加员工后员工都有预设密码，原来「没有密码 = 第一次」的判断会让条款永远不再出现。改为「没有密码，或只有老板给的预设 / 临时密码（`pwd_change_required=1`）」都算第一次 |
| 13. `DEFAULT_PASSWORD_NOT_CONFIGURED`、`SAME_AS_DEFAULT_PASSWORD` 不进服务端语言包 | 本仓库没有任何 `reason` 码的翻译（`TARGET_NOT_MANAGEABLE`、`EMPLOYEE_CODE_RESERVED` 等都由 App 按码显示），两个新码同口径，由 Pocket / b-app 按码翻译 |
| 14. 预设密码配置 | `shop.staff.default-password`（环境变量 `SHOP_STAFF_DEFAULT_PASSWORD`），`application.yml` 默认 `666666`（用户 2026-12-15 定，取代原先「默认空、不进仓库」），环境变量可覆盖；测试 profile 给一个仅测试用的值。用预设密码的员工首次登录必须改密，且不能改回预设密码 |
| 15. W6 只删会员换商家身份那一路，`/mp/merchant/apply` 写端点挪到 W8 | 删了 `/mp/user/switch-to-merchant`、`AuthService#switchToMerchant` / `#merchantRoleOf`、`StaffSessionPort`（只为切换存在）、门店型员工进 `usr_*` 的旧方法（`createStaffAccount`、`bindStaffContact`、`contactTaken`）与 `MerchantStaffService#hasActiveStaffAccount`；`/mp/user/profile` 的 `merchantRole` 恒为空（字段保留）。入驻写端点生产上已被 `LegacyApplyGuard` 挡住（10409），但 80 个测试文件拿它建店当脚手架、c-app「我的」页还调它；用户同日确认挪到 W8 与测试脚手架一起改，届时删端点与 c-app 入口 |
| 16. 迁移脚本的登录人号不带日期 | 老板 `MLGO`＋会员行 id、员工 `MLGS`＋成员行 id（各补零 12 位），可重复推算；程序发的号是 `MLG`＋日期数字，不会相撞 |
| 17. 先停旧包再跑 47 | 47 改写集团所有人后旧包认不得，且迁移期间旧包新建的数据会漏。顺序：备份 → 停旧包 → 47 → 起新包 |
| 18. W8 把 `/mp/merchant/apply` 的读端点也删了 | 计划只写「写端点」。读端点按会员号查 `applicant_login_no`，换成商家登录人号后永远返回空，唯一调用方是 c-app「我的」页被删的那张卡（Pocket 只用 `/biz/merchant/apply`）。一并删：`OpsService#createApply` / `#updateApply`、`MerchantAdminPort#pendingLicenseEntityOf`、c-app 的入驻表单、查看态、下载引导与词条。自填入口只剩 `/biz/merchant/apply`，代填照旧 |
| 19. 推荐人手机号、手填行业、待审核时修改意向 三项功能随之消失 | 只有 C 端那张表收这三样，生产上旧入驻写口本来就只读（10409）。`mch_entity_apply` 的列与运营端显示保留，历史数据照看；对应测试删除（`MerchantApplyEditFlowTest`、推荐人 2 条、手填行业 2 条） |
| 20. 开关 `merchant.apply.mp-visible` 默认改为关 | 新版 c-app 不读它；留给已装在用户手机上的旧版小程序，让它们藏起那张提交必失败的表。**已在运营端保存过开关的环境要手动关一次**（库里的值盖过默认值） |
| 21. 并进商家端的小程序包（`with-biz`）入口改走商家端登录页 | 原来拿会员令牌换商家令牌，端点 W6 已删，入口就断了。现在有商家会话直接进，没有去 `/pkg-biz/pages/login/index`；微信通知的深链在已登录时仍生效，未登录时登录后落工作台。「商家运营」卡在这种包里对所有人显示：会员资料看不出他是不是商家 |
| 22. `TestIdentityService`、`DevSeeder` 无需再改 | 测试身份的统一码 / 密码来自配置，不落帐号表，商家端校验（`MerchantCredentialVerifier`）W3 已接上；种子老板 W3/W4 已写 `mch_login`。测试侧新增共享的 `support/MerchantApplications`，70 余个类不再各抄一份会员开店 |
| 23. W8 补掉 W3/W4 的三处遗留 | ① 改登录凭证时同一条 UPDATE 写了两次 `verified_at`（MySQL 放行、H2 报错，测试默认库是 H2）→ 字段改 `updateStrategy=ALWAYS`，只用 `updateById`；② `shop-merchant` 五个测试类手写的建表仍是会员列，改成 `login_no` / `mch_login`；③ 方案购买确认收款时多查了一列冻结的 `owner_user_no`（没人用，脚本 48 删列后会报错），去掉 |
| 24. W9 查出并修掉的遗留 | ① 积分对账单的财务通知按冻结的会员号寄：迁移后的老板收不到、新老板寄到没人看的号上 → 老板用 `login_no`、员工用 `mch_account_no`；② 票据里的 `VerifiedPrincipal` 从会员 `AuthService` 里拿出来单独成类；③ `BizMerchantController` 去掉没用到的 `UserService` |
| 25. 运营端「注册账号」列表改列老板 | 用户 2026-12-15 定：只列老板，员工不列。取 `mch_login` 全局登录人（含还没开店的），移转后只剩员工身份的原老板不列；主体数、门店数只算 `is_owner=1`。响应字段名不变，`userNo` 现为商家登录人号。脚本 47 同时把老板的 `created_at` 取自原会员帐号，否则全部显示成迁移当天注册。菜单名「用户数据」在库里，未改。从没开过店的旧会员不迁，下次开新店时才有商家登录人 |
| 26. 迁移与脚本改号 | 2026-12-15 合入 v2 时，订单域已占用 V756–V758 与部署脚本 38–45。本改造的 V756 改为 V759，部署脚本 38 / 39 / 39-rollback 改为 46 / 47 / 47-merchant-login-rollback，预留的冻结列脚本 40 改为 48。都未在任何服务器执行过 |

### W8 测试结果（2026-12-15）

- 改用共享脚手架的 78 个类（MySQL）：708 条，8 条失败，全部在 W3 之前的基线里就失败（`/mp/topics` 4 条、H2 专用的打印用例 2 条、子单号格式、角色权限清单各 1 条）。
- 各模块自带测试（除 `shop-app`）：全绿，跳过的按原有环境条件跳过。`EntityPlanPurchaseMysqlTest` 单独接本机库跑：29 条里 3 条失败，登录改造前的代码同样这 3 条失败。
- c-app：`vue-tsc` 通过，634 条测试全绿，`with-biz` 并包构建成功（只验到构建产物，没在真机或开发者工具里点过）。
- **没跑通**：e2e 旅程 J1–J4 已改写，但 e2e 环境本身缺会员营销库配置、起不来，只验到编译；`PaymentInvoicePrintEndToEndTest` 在 H2 上开店登录已通，开票那条因 H2 测试 schema 缺 `invoice_usage` 列仍失败。

### W9 测试结果（2026-12-15，MySQL 全量，44 分钟）

- 7469 条，116 条失败，390 条跳过。与 2026-12-13 的全量比多出 19 条：17 条在登录改造前的代码上同样失败；2 条是发票测试（一条是本机残留的旧迁移文件，清掉即绿；一条重跑即绿）。**没有登录改造引入的失败**，其余 97 条都在 12-13 的名单里。
- 第 25 项与脚本 47 的改动在全量之后，另跑 `CustomerReportingMysqlTest` 7/7、`MerchantLoginMigrationMysqlTest` 2/2、隔离测试 3/3。
