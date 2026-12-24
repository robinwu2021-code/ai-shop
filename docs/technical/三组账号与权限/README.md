# 商户与员工、会员、运营人员的账号与权限方案

> [统一鉴权全量执行计划](../TDD-商家统一鉴权全量执行计划.md) · [P0 迁移与对比](P0-接口迁移与对比.tsv) · [功能点](执行计划-功能点.tsv) · [接口](执行计划-接口.tsv) · [Pocket](执行计划-Pocket.tsv)

> [14 · 权限代码调用链与断点](14-Pocket与服务端权限代码调用链.md) 从切店取权追到现金记账事务。

> 业务规则见 [13 · 商家与 Pocket 权限控制方案](13-商家与Pocket权限控制方案.md)，包含七岗默认授权、API 与页面控制、撤权及验收。

> [12 · 商家岗位 P0 实施与模拟器验收](12-商家岗位P0实施与模拟器验收.md) 记录本地迁移和逐岗结果。

> 岗位重新设计请先看 [11 · 按业务职责重构商家与 Pocket 权限](11-按业务职责重构商家与Pocket权限.md)。第 10 篇仅记录既有配置。

> 本轮实现见 [权限码对齐与验证记录](../TDD-Pocket权限码对齐.md) 和 [当前 43 项功能映射](Pocket当前权限映射.tsv)。下方 41 项为改动前的评审快照。

2026-12-15 · 两个仓库的 `origin/main` 快照，ai-shop `0d4d87487`、Pocket `c1edc858` · 供产品、研发、测试评审

## 历史评审资料

[商家 6 个预置角色与职责边界](10-商家预置角色与Pocket权限.md) · [Pocket 角色功能矩阵](Pocket预置角色功能矩阵.tsv)

[P0 模拟器验收及截图](09-Pocket权限P0模拟器验收.md)

[早期权限控制流程与核心代码](08-Pocket与服务端权限控制代码导读.md)

[Pocket 与服务端权限方案](07-Pocket与服务端权限方案.md) · [41 项权限与预置配置核对表](Pocket权限与服务端配置对照.tsv) · [零售员工模拟器实测](06-Pocket零售员工页面实测.md)

[Android Pocket 商家注册、登录与三名员工真机测试记录](05-Pocket商家注册登录与员工真机测试.md) · 区分模拟验证和真机结果。

12 月 16 日增补 [三端认证入口与代码评审](04-三端认证入口与代码评审.md)，基于 ai-shop `edd2e474b` 和 Pocket `aa252a8f`。下列数据库、接口与流程文档保留 12 月 15 日的评审基线。

先读 [现行数据库设计](00-现行数据库设计.md)，了解三组账号、表关系与实际数据示例。

1. [数据库设计评审](01-数据库设计评审.md) 对照设计 DDL、迁移和实际读写，含 Pocket 本地数据。
2. [API 与 Pocket 对照](02-API与Pocket对照.md) 按调用方核对请求、权限、响应及未接入项。
3. [端到端流程](03-端到端流程.md) 从建号到停用，覆盖选店、换人、离线、会员认领和运营审计。

建议优先确认三项上线条件。会员表按哪份 DDL 建库，员工改密由谁验证旧密码，运营清空最后一个权限点后是否仍会得到模板权限。下文给出三组账号方案与岗位分工。矩阵记录源码定义，评审结论来自静态核对，待验证项没有当作线上故障。

**三组独立登录，按当前身份授权。** 商户是经营主体，老板和员工代表商户操作。消费者以本人账号登录，可在多家商户拥有会员关系。平台运营人员使用工作账号履职。同一个人可以同时具备三种身份；手机号相同只说明联系方式相同。切换端时分别认证，授权、会话和审计各自归属。

| 组别 | 谁登录、以什么编号操作 | 允许操作的依据 | 数据范围 | 权限明细 |
|---|---|---|---|---|
| 商户与员工（B 端、POS） | 老板用商家登录号，员工以商家成员号操作 | 所有权、当前门店角色、有效的管理授权、业务准入条件 | 已获授权的主体和门店 | [6 个预置角色](商家角色权限矩阵.tsv) |
| 会员（C 端） | 消费者用 user_no 登录，会员关系另有编号 | 本人归属、会员关系、权益及订单状态 | 本人的资料、交易和各经营范围下的权益 | [会员动作与条件](会员权限矩阵.tsv) |
| 运营人员（Ops） | 平台工作账号 staff_no | 运营角色、功能点、数据范围和敏感操作限制 | 商户、社区、自提点或明确的跨商户场景 | [12 个代码角色](运营角色权限矩阵.tsv) |

三组会话依次使用 `mch_session`、`usr_session`、`ops_session`，登录日志分别进入对应的 `*_login_log`。排查操作人时同时记录端、主体类型和编号。两份岗位矩阵依据 Java 中的 ROLE_PERMS 生成，“有”表示模板列入，“通配”表示该模板含星号，“—”表示模板未列入。实际授权还要查目标环境的角色配置、人员绑定与当前访问范围。[会话定义](../../../backend/shop-app/src/main/java/ai/neargo/shop/config/SessionProfiles.java)

## 一、商户与员工

### 账号如何建立和使用

| 身份 | 账号、凭证与登录 | 进入商户后 |
|---|---|---|
| 老板 | 全局商家登录人 `mch_login.login_no`，凭证在 `mch_login_credential`，全局范围键为 `*`。支持已绑定手机或邮箱配合密码、验证码等方式。 | 通过成员关系和集团所有权确定可进入的主体。商家会话主体类型沿用 `USR`，编号为商家登录号。集团所有人键形如 `USER:<login_no>`。 |
| 员工 | 按经营主体建立独立登录人，通过 `mch_account.login_no` 关联成员。可用门店代码＋员工编号＋密码登录，已验证的手机或邮箱可用验证码选身份。 | 会话类型为 `MCH`，编号为 `mch_account_no`。同主体多门店可逐店授予不同岗位；跨主体任职分别维护凭证和停用状态。 |
| 业务人员 | 排班、服务履约等业务人员档案可关联成员。 | 单有人员档案或排班记录不能据此登录或收款。POS PIN 用于岗位操作确认，权限仍取当前操作人和门店。 |

老板和员工的登录入口分别包括 `POST /biz/auth/login` 与 `POST /biz/auth/staff-login`。多身份选择走 `/biz/auth/identities` 和 `/biz/auth/identities/enter`。老板迁移到独立的 MLG 号，历史订单按当时的操作人留存，追溯时使用迁移映射。上线前核对脚本 46 建表加列、47 迁移与旧会话处理。TDD 计划的 48 清理脚本在本快照未找到，现场执行状态待核实。[登录入口](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizAuthController.java) · [迁移与实现偏差](../TDD-商家端独立登录与员工帐号.md)

### 岗位与管理边界

| 岗位 | 预置能力举例 | 关键边界 |
|---|---|---|
| 老板 OWNER | 主体内通配，管理员工、角色、门店设置和经营配置 | 先核实主体或集团所有权，业务准入和单据状态仍须满足 |
| 店长 MANAGER | 商品库存、订单、收退款、发票、报表、会员和营销 | 可管理本店普通员工的登录资料。员工名册、建停账号、岗位授予和角色维护归老板 |
| 店员 CLERK | 建单、收款、核销、本人交班、开票和基础打印 | 收款与退款分别授权，店员模板不含退款、改价或会员经营 |
| 理货员 PICKER | 到货登记、库存 | 工作范围限定到获授门店 |
| 配送员 COURIER | 发货和订单查看 | 单独承担配送时还受配送订单视图限制 |
| 客服 CS | 订单查看、评价和售后处理 | 售后处理与实际支付退款分开 |
| 自定义岗位 | 老板按可授权限点配置 | 排除员工管理和预置店长专用改密权限，角色仍有人持有时先调整人员再删除 |

**逐店计算。** 门店成员的有效角色来自 `mch_grant` 中的 ROLE 记录，按角色读取 `mch_role`、`mch_role_point`。同一门店的多个岗位取并集，换店重算。有效的门店或门店组 PERMISSION 授权另按管理范围合入。角色点缺失时，B 端不会从模板补授。收款还要校验可进入该门店及 `mch:pay:collect`，退款另查 `mch:pay:refund`。[身份解析](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java) · [当前门店判权](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java) · [角色模板](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java)

**账号管理。** 老板用 `biz:store:admin` 管理名册、创建、停复用、逐店授权和日志。重设员工密码（`/biz/staff/password`）与改登录资料（`/biz/staff/login`）只有老板能用；有 `biz:staff:pwd-reset` 的店长只能给本店非店长员工重发临时密码（`/biz/staff/temp-password`）。员工用 `/biz/staff/me/password` 和 `/biz/staff/me/contact` 修改本人资料，设计要求先验证旧密码或通过验证码确认联系方式。本人改密接口未接收旧密码，见 API 评审。建号使用系统预设密码时要求首登改密。重设密码后撤销原会话，联系方式变更应核对验证状态与脱敏审计。[员工控制器](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java) · [账号表方案 §12](../方案-B端账号员工门店权限表设计-2026-12-15.md)

**验收建议。** 同一员工在甲店担任店长、乙店担任店员。验证甲店可退款、乙店仅收款，切店后重新请求同一操作。再停用乙店授权，确认甲店仍可履职。离职停用成员后验证旧会话、POS 操作与重新登录。另单测仅冻结登录人、成员仍为 ACTIVE 时的旧会话行为，员工加载器本身只检查成员状态。[员工会话加载器](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/auth/MerchantIdentityLoader.java)

## 二、会员

### 一个消费者账号，多份会员关系

消费者通过 `POST /mp/user/login` 使用手机、邮箱验证码、密码或支持的第三方身份登录。账号 `usr_account.user_no` 与凭证 `usr_identity` 用于认证，人档 `usr_person.person_no` 连接各主体的会员记录。商家可先登记尚未注册的线索。登记线索不会替顾客建立商家员工身份。[消费者入口](../../../backend/shop-core/src/main/java/ai/neargo/shop/user/api/mp/MpUserController.java) · [人档](../../../backend/shop-core/src/main/java/ai/neargo/shop/user/entity/UsrPerson.java)

| 业务关系 | 数据模型 | 使用规则 |
|---|---|---|
| 主体会员 | `mbr_member` 关联 entity_no 与 person_no，用 member_no 标识 | 同一主体多店共享主体关系。LEAD 是待认领线索，ACTIVE 是有效会员，BLOCKED 排除出可发放人群。某商户拉黑与平台账号停用分别处理 |
| 门店经营资料 | `mbr_store_profile` | 记录门店维度的备注与经营数据。按门店口径核对消费和分群，不把某一店的熟客状态套给所有分店 |
| 品牌或门店范围会员 | `mbr_scope_member` 以租户、范围类型、范围号和 customer_no 定位，另有 scope_member_no | 由服务端按当前主体和门店解析 BRAND 或 STORE。查详情必须同时匹配范围；切换门店或范围版本后重查列表。旧 member_no 和 scope_member_no 分别跟随各自接口 |

[主体会员实体](../../../backend/shop-core/src/main/java/ai/neargo/shop/member/entity/MbrMember.java) · [范围会员服务](../../../backend/shop-core/src/main/java/ai/neargo/shop/member/service/impl/MemberScopeServiceImpl.java) · [范围查询](../../../backend/shop-core/src/main/java/ai/neargo/shop/member/service/impl/MemberScopeQueryServiceImpl.java)

### 本人、商家与运营分别能做什么

- 会员本人通过 `GET /mp/my-memberships` 查自己的关系，用 `PUT /mp/my-memberships/{entityNo}/reach` 按主体开关消息。后端从会话取 user_no。权益领取、消费和退款还要核对权益持有人、适用门店、有效期、余额和原交易。[本人入口](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/mp/MpMyMemberController.java)
- 商家查会员和维护标签需要 `biz:customer`，实际发送营销消息另查 `biz:campaign`。储值选客还需充值创建或余额读取权限之一；返回余额要单独判断读取权限。共享品牌会员关系也不会自动授予跨店收银、导出或改资料的能力。[会员经营](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberController.java) · [储值选客](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberScopeController.java)
- 运营查会员、跨商户查看人档、查看完整手机号分别授权，详见第三组。

**验收建议。** 同一顾客在两个商户注册会员，仅关闭甲商户的消息；乙商户的偏好应保持原值。再分别用同品牌共享店和独立门店查会员，检查门店备注、余额和消费记录。对未认领线索、已拉黑、已退订分别验证受众筛选，避免把三种状态混为同一个开关。

## 三、运营人员

### 工作账号与权限来源

`ops_staff.staff_no` 标识工作账号，用户名和密码用于登录。使用 `POST /ops/auth/login`，需要二次验证时继续 `/ops/auth/login/verify`。新建账号使用初始密码并要求首登修改。登录后通过 `GET /ops/auth/me` 获取身份。角色由 OpsStaffRoles 按 OPS 端读取 `sys_role_member`（可配置映射至 `sys_grant`），再经 `sys_role`、`sys_role_point`、`sys_function_point.perm_code` 解析。旧的 `ops_staff.roles` JSON 已停用。[运营账号](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/entity/SysOpsStaff.java) · [角色绑定](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/perm/OpsStaffRoles.java) · [身份加载](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/auth/OperatorIdentityLoader.java)

| 工作职责 | 代码模板 | 建议控制点 |
|---|---|---|
| 平台管理 | SUPER_ADMIN | 通配并且数据全域，单独控制授予和审计 |
| 招商、商品、活动、社区 | BD、GOODS_OPS、CAMPAIGN_OPS、COMMUNITY_OPS | 限定负责范围。代办进件和审核检查同一申请的制单人 |
| 客服、审核、风控 | SUPPORT、AUDITOR、RISK | 分开查看、处理、审批和敏感资料读取 |
| 财务 | FINANCE | 按退款、对账和资金操作分别核权，核验原交易及审批记录 |
| 分析与技术 | ANALYST、TECH_OPS | 按具体读权限和系统维护动作授予，下载与写操作单独核对 |
| 元器件兼容角色 | ELEC_ADMIN | 模板只列概览权限。独立服务的实际权限需在该服务查证 |

**功能权限。** 查看运营人员用 `iam:staff:read`；建号、改角色、配置范围、停用和二次验证豁免用 `iam:staff:update`。角色配置另有 `iam:role:read`、`iam:role:grant`。普通解析在所有角色均未取得数据库权限点时会回退到代码模板；严格解析 resolveFresh 只取当前数据库配置。因此撤权时应核对人员与角色的绑定，并实测最后一个权限点移除后仍能执行哪些动作。[管理入口](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/api/ops/OpsPlatformController.java) · [解析逻辑](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/perm/RolePermResolver.java) · [模板](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/Perms.java)

**数据范围。** StaffScopes 使用商户、社区、自提点三个维度。三项全空时按全量处理，通配角色也直接取得全量。建议配置时明确展示“全量”并要求管理员确认。范围是否落到查询，还需逐一核对数据表的范围字段和服务例外。停用人员时应核验在线会话和该人员的 API Key 都已失效。[范围计算](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/StaffScopes.java) · [停用处理](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/impl/OpsServiceImpl.java)

**同一顾客的三档运营权限。** 会员列表按商户范围裁剪。人档详情具有跨商户业务含义。查询完整号码还要提供去空白后至少四个字符的理由，先写审计再返回。建议只给确需跨商户处理的岗位授予人档权限，手机号明文权限逐人复核。[会员接口](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/ops/OpsMemberController.java) · [范围与审计](../../../backend/shop-core/src/main/java/ai/neargo/shop/member/service/impl/OpsMemberServiceImpl.java)

| 接口 | 独立权限码 |
|---|---|
| GET /ops/members | member:member:read |
| GET /ops/persons/{personNo} | member:person:read |
| POST /ops/persons/{personNo}/reveal-phone | member:phone:reveal |

**验收建议。** 建立甲商户受限运营、跨商户客服和财务三个样本，检查同一会员在列表、人档和明文查询中的差异。变更角色与数据域后使用原会话复查。最后停用工作账号，验证其独立的个人会员账号、商户任职均不受影响。

以上为主分支源码与设计文档核对结果。线上角色分配、账号存量、数据库迁移进度和各部署开关未做现场采集。表内建议和验收场景供评审，未对生产授权或账号执行变更。
