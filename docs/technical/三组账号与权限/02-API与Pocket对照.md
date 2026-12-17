# 02　API 与 Pocket 对照

[数据库评审](01-数据库设计评审.md) · [三组权限矩阵入口](README.md) · [流程与验收](03-端到端流程.md)

范围为三组身份、岗位、会员经营与权限交接。接口路径省略部署前缀。Pocket 核对 Android 主代码中的请求构造与响应读取，未接入表示此快照中未发现对应直接调用。所有结论均待联调。

## Pocket

Pocket 主分支 `c1edc858d5849672544f6d57c2e4b2faac4606d9`。跨仓库用相对各自仓库根目录的路径定位。下表文件名均以 .kt 结尾。

| 模块路径 | 核查文件 |
|---|---|
| android/feature/auth/src/main/kotlin/ai/neargo/pos/feature/auth/ | account/RemoteAuth（86–153、265–290）、perm/RemotePermContext、perm/RemoteRolePerms、staff/RemoteStaffRoster、staff/Staff（211 起） |
| android/feature/staff/src/main/kotlin/ai/neargo/pos/feature/staff/ | RemoteStaff（38–131）、StaffControllers（127–132、166–175）、StaffOffline |
| android/feature/members/src/main/kotlin/ai/neargo/pos/feature/members/ | RemoteMembers（45–151）、OfflineMembers |
| android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/ | PermissionSource |
| android/core/common/src/main/kotlin/ai/neargo/pos/core/common/ | Permissions、PermCodes |
| android/app/src/main/kotlin/ai/neargo/pos/handheld/ | di/PermissionLifecycle、di/StaffIdentity、di/StaffCacheRevoker、di/StoreOfflineDataSource、nav/SwitchStaff、nav/PermissionGate |

## 一、商户与员工

服务端以 [身份入口](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizIdentityController.java)、[员工及岗位](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java)、[员工服务](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/MerchantStaffServiceImpl.java) 为准。下表的管理指 biz:store:admin，重设指 biz:staff:pwd-reset，老板通配。重设还须校验目标员工与门店。

| 动作与路径 | 契约与判权 | Pocket 核对 |
|---|---|---|
| POST /biz/auth/identities | PASSWORD 或 STORE_EMPLOYEE_PASSWORD 等方式换 ticket、identities，未建会话 | RemoteAuth 门店登录发 storeCode、principal 工号、credential，带 X-Device-Id 与 X-Device-Token。未绑定在本地终止 |
| POST /biz/auth/identities/enter | ticket、identityNo，首登另传 newPassword，成功取 token 和商家信息 | 识别 mustChangePassword，进入返回 10476 也转改密。单身份直接进入，多身份先选 |
| GET /biz/stores/mine、/biz/store/context、/biz/context | 依次用于可选门店、目标店上下文、当前权限 | RemoteAuth 与 RemotePermContext 分工，后者用 X-Store-No。staffNo 是成员号，employeeCode 仅作工号 |
| GET /biz/store/staff-roster、PUT /biz/auth/pos-pin、POST /biz/auth/pos-pin/verify | 按店同步名册、设置或验证 PIN | 与管理名册分开。staffId 对应成员号。RemoteStaff.resetPin 不支持代设 |
| GET /biz/staff、/biz/staff/logs，POST /biz/staff/next-employee-code | 管理。名册含停用成员，工号返回 employeeCode | RemoteStaff 按 POST 取建议工号。列表保留当前店尚未授权的人 |
| POST /biz/staff | 管理。displayName、storeNo、role、可选 employeeCode。CONTACT 传联系方式，可传 password。STORE_ONLY 禁带联系方式 | Pocket 未发送 password。门店型读取 tempPassword 和 tempPasswordExpiresAt，联系方式型见 A1 |
| POST /biz/staff/temp-password、/biz/staff/password | 重设。Idempotency-Key 与 mchAccountNo。前者只给门店型，返回临时密码和 expiresAt，后者可传 password，响应不回密码 | 仅发现前者。临时密码同键 10 分钟内重试返回同一结果。普通密码不能复用临时密码解析 |
| POST /biz/staff/contact | 管理。门店型转联系方式型，手机或邮箱二选一，无 otp 发码，有 otp 确认 | bindContact 两步路径一致，响应解为 Unit，确认后要复查员工类型 |
| POST /biz/staff/login | 重设。Idempotency-Key、mchAccountNo，支持 loginPhone、loginEmail、employeeCode，返回平铺资料和可选 notice | updateLogin 只送手机或邮箱，未覆盖改工号和相应提示 |
| POST /biz/staff/me/password、/biz/staff/me/contact，GET /biz/auth/account | 自助修改要求本人身份，联系方式走两步验证码，账号入口见 [BizAccountController](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizAccountController.java) | 未发现这三条直接调用。首登改密、找回密码、锁屏验密是其他流程 |
| POST /biz/staff/store、/biz/staff/status | 管理。成员号加 storeNo、role、granted，或成员号加 active | grant 明确传当前门店头和请求体，setDisabled 将 disabled 取反。新增角色与撤销旧角色分两次 |
| GET /biz/roles、POST /biz/roles、/biz/role、/biz/role/delete | 管理。更新按 roleCode 覆盖整组 perms | RemoteRolePerms 改删时编号放请求体。删除前检查在用人数 |

**A1 · P1 · 新员工交付。** 新建 CONTACT 不传密码会取服务端预设值，缺配置会失败。已有成员可能保留原密码。建议新建与恢复任职分别提示，优先采用一次性激活方式。联调覆盖缺配置、已配置、旧员工复用和强制改密，不在日志、截图或普通列表留存密码。

**A2 · P1 · 本人改密验证。** verify-password 返回 ok，me/password 的请求只接收新密码。当前控制器和服务方法未见消费前一步验证凭据。建议在服务端同次校验，或消费与当前会话、操作绑定的短效一次性凭据。验收覆盖未验证、过期、重复使用均拒绝，成功只保留当前会话。

**A3 · P1 · 店长能否完成重设。** Permissions 将 Staff 与 StaffPwdReset 分开，StaffControllers 允许符合条件的店长重发，但 GET /biz/staff 只给管理权限。需用只有店长模板的账号走完整入口，核对如何选人。若入口依赖全量名册，提供只返回本店可重设员工的受限选择器。保留服务端对本人、老板、店长和其他店员工的限制。

**A4 · P2 · 换岗语义。** RemoteStaff.setRole 追加单个岗位。若产品显示为替换，建议展示变更前后完整集合，或一次提交目标集合并校验版本。模拟撤旧失败，刷新后页面应显示真实并集。

## 二、会员

| 端与路径 | 授权与响应 | 评审 |
|---|---|---|
| C 端 POST /mp/user/login、GET /mp/my-memberships、PUT /mp/my-memberships/{entityNo}/reach | 本人会话查 ACTIVE 关系，写入 optOut | [C 端契约](../../../c-app/src/api/endpoints.ts) 与 [本人接口](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/mp/MpMyMemberController.java) 对照。写入按本人和主体定位，未见与列表相同的 ACTIVE 过滤，需明确非活跃关系能否退订 |
| Pocket GET、POST /biz/members，GET /biz/member | biz:customer。按 storeNo、phone 等查询，详情传 memberNo，返回 member 与 tags | RemoteMembers.list 固定第 1 页 50 条。P2 建议接续分页并用第 51 人验收，手机号检索另测不同市场格式 |
| Pocket POST /biz/members/tags，GET、POST /biz/member-tags，PUT /biz/member-tag，POST /biz/member-tag/merge | biz:customer。会员集合与标签增删分开 | 标签编号与会员编号分开传。切店后验证本地标签字典刷新 |
| Pocket GET /biz/coupons、POST /biz/coupon/issue | biz:campaign。按 couponNo 和 audiences 指定对象 | 查看会员与发券分别验证。单数路由见 [网关别名](../../../backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv) |
| POST /biz/stores/{storeNo}/members | biz:customer。服务端解析范围并返回范围会员 | RemoteMembers 仍用主体会员入口。两类响应编号不同 |
| GET /biz/stores/{storeNo}/stored-value/customer-candidates、POST 同前缀 /customer-selections | biz:customer 加 pay:sv:recharge:create 或 pay:sv:account:read，余额展示另查读取权 | RemoteMembers.hasStoredValue 为 false。未发现这两条直接请求，不能据普通会员列表推断储值可用 |

服务端对应 [会员经营](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberController.java)、[范围与选客](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberScopeController.java)、[发券](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizCouponController.java)。建议将身份映射未完成与会员不存在分开反馈，避免重复建档。

## 三、运营人员

运营由 ops-web 调用。Pocket 消费商户侧权限结果，无需持有平台工作令牌。

| 接口 | 校验与建议 |
|---|---|
| POST /ops/auth/login、/ops/auth/login/verify，GET /ops/auth/me，POST /ops/auth/logout | 二次验证完成后确认人员与实际权限，登出后验证旧会话不可用 |
| GET /ops/staffs、POST /ops/staffs | 分别为 iam:staff:read 和 iam:staff:update。列表分页与建号分开测 |
| POST /ops/staff/roles、/ops/staff/scope、/ops/staff/enabled、/ops/staff/second-factor-exempt | iam:staff:update。变更按 staffNo 定位，审计应覆盖前后值，豁免记录理由 |
| POST /ops/staffs/me/password | 本人传 oldPassword、newPassword。首登改密前检查业务操作是否受限 |
| GET /ops/members、GET /ops/persons/{personNo}、POST /ops/persons/{personNo}/reveal-phone | 三档权限见 [会员矩阵](会员权限矩阵.tsv)。跨商户人档与受限列表分别验收，明文查询必须先完成审计 |

[运营前端 IAM](../../../ops-web/lib/api/https/iam.ts) · [会员调用](../../../ops-web/lib/api/https/member.ts) · [运营账号控制器](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/api/ops/OpsPlatformController.java) · [运营会员控制器](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/ops/OpsMemberController.java)
