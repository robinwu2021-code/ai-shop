# Pocket 与服务端权限方案

> 本轮实现见 [权限码对齐与验证记录](../TDD-Pocket权限码对齐.md) 和 [当前 42 项功能映射](Pocket当前权限映射.tsv)。下方 41 项为改动前的评审快照。

2026-12-16 · 评审稿 · 零售商家端 · [41 项配置对照](Pocket权限与服务端配置对照.tsv) · [模拟器实测](06-Pocket零售员工页面实测.md) · [账号与数据模型](00-现行数据库设计.md)

## 1. 建议拍板的规则

1. 老板管经营主体、采购、账号与授权。店长管本店经营、当班授权和有限的员工协助。收银员管收银、订单与本人班次。轮岗是授权变更过程，不设第四个固定角色。
2. 方案目录与采购分开。店长可看方案说明，不显示购买、续订、付款或采购订单。只有通过服务端采购校验的人能进入交易。开店时的免费方案同样受采购校验。
3. 店长可为本店合格员工重发临时密码。禁止店长修改员工登录标识或指定永久密码。重发入口和完整员工管理分开。此项会收紧现有服务端能力，需兼容旧端。
4. 服务端决定当前人在哪家店可以做什么。Pocket 用同一份判定控制菜单、页面和操作，服务端在提交时再次判断。不能靠岗位中文名、首页隐藏或客户端缓存证明有权。

## 2. 数据依据与边界

服务端基线 ai-shop 10935e243d，模拟器基线 Pocket 4e1b05f9 加本地注册修复、临时模拟名册。另对照本地远端引用 ai-shop 72c3b97e2e、Pocket 51da2e55 的相关差异。未将远端版本当作 81 已部署版本。未修改共享环境的角色、权限点、门店或员工。

只读核对 n_base 的 mch_role_point，预置范围为 entity_no='*'。QA166 Retail Test 所属主体未查到自定义角色或主体专有权限点。下表不含个人直授、门店组、订阅、设备与离线限制。OWNER 为源码和配置推算。另两行是将预置点按 Pocket 的 Perm.stateOf 计算，再与模拟器「我的权限」逐项比对。

| 角色 | 服务端预置点 | Pocket 可用 | 需授权 | 禁用 | 比对 |
|---|---:|---:|---:|---:|---|
| 老板 OWNER | * | 41 | 0 | 0 | 推算，仍需满足店、设备和业务条件 |
| 店长 MANAGER | 51 | 39 | 0 | 2 | 41/41 一致 |
| 收银员 CLERK | 18 | 9 | 13 | 19 | 41/41 一致 |

一个权限点可控制多项操作，例如改价和整单折扣。收款入口可由现金或电子收款任一权限打开。预置点还覆盖打印、履约等未单列在 Pocket 权限页的操作。41 是界面展示项数。模拟器使用 Professional 演示数据，只完成本地现金交易。这些数字不能证明免费店的员工配额、线上终端权限或全部接口均已通过。

## 3. 权限从哪里来

| 层级 | 现有设置与作用范围 | 建议管理方式 |
|---|---|---|
| 平台预置 | 运营权限 iam:role:grant，GET /ops/biz-roles，PUT /ops/biz-role/points。按角色整体替换，全平台使用该预置角色的商家均可能受影响。OWNER 不可编辑 | 展示影响范围、固定项、增删差异及回滚版本。单店需求不要修改平台预置 |
| 商家自定义 | GET /biz/roles、/biz/role-perms，POST /biz/roles、/biz/role。mch_role 定义岗位，mch_role_point 存权限点。同码优先主体定义 | 老板维护本主体岗位，仅可使用服务端可授集合。不能下放通配和门店管理大权限 |
| 成员与门店 | mch_account 标识主体成员，mch_grant 的 ROLE、PERMISSION 分别为角色与直接授权，门店组按成员店展开 | 按主体、成员、门店、有效期核对。撤岗后列出仍由其他角色、组或直授带来的权限 |
| 当前会话 | GET /biz/context 带 X-Store-No，读取 owner、staffRoles、perms、staffNo 等。当前店有效角色的点取并集，再合并适用直授 | 角色名只用于显示。切换人或店先清除旧状态，再加载新上下文。当前店权限不可跨店沿用 |
| 门店与终端 | GET /biz/store/features 等提供经营能力，/biz/store/context 提供门店上下文。绑定、方案、行业、审核、网络与设备能力另行判断 | 权限不足隐藏，明确可申请则显示授权提示。缺方案显示原因，未获采购权不引导购买。上下文未知时敏感操作保持不可提交 |
| 临时授权 | POST /biz/auth/manager-grants 申请授权，/offline 用于离线记录。退款等业务接口按各自契约校验授权单 | 仅对已支持授权的操作开放。限定同店、请求人、授权人、动作和有效期，阻止重复使用。不得赋予长期角色 |

**判定顺序**　确认商家身份和当前店 → 确定门店是否支持功能 → 读取当事人的有效权限 → 判断直接允许、需要授权或拒绝 → 检查目标对象和业务状态 → 执行并审计。老板通配也不能越过身份范围、门店归属或业务审核。会员端和运营端会话不能用作商家操作人。

## 4. 建议页面与按钮

以下为默认角色的目标行为。自定义岗位使用实际权限点。隐藏表示导航不展示，直接进入相应路由时仍需校验。只读目录与真正交易需分开判断。

| 页面或操作 | 老板 | 店长 | 收银员 | 关键条件 |
|---|---|---|---|---|
| 零售底栏 | 收银、商品、订单、门店 | 同老板，门店内过滤 | 收银、订单、我的 | 商品管理隐藏后仍可在收银台选品 |
| 建单、收现金 | 允许 | 允许 | 允许 | biz:order:create、pay:cash:receive 分别判断。只启用现金时隐藏未开通的支付方式 |
| 订单、退款 | 允许 | 允许 | 查看，退款申请授权 | biz:order:view、mch:pay:refund。查看范围另由订单接口判定 |
| 改价、折扣、开钱箱、现金进出 | 允许 | 允许 | 可进操作流程，提交前授权 | biz:order:reprice、pos:cash:drawer、pos:cash:out。拒绝或取消后不入账 |
| 本人班次、打卡 | 允许 | 允许 | 允许 | 本人交班与查看他人班次分离。打卡还依赖门店能力 |
| 营业报表、日结、导出 | 允许 | 允许 | 隐藏，保留本人业绩 | mch:pay:statement、pos:shift:dayend、biz:report:export 独立判断 |
| 商品管理、库存 | 允许 | 允许 | 隐藏 | biz:goods 和 biz:stock 分开。只有库存权时不展示改价 |
| 识别会员、会员经营 | 允许 | 允许 | 仅收银识别 | biz:customer 控制经营页。收银仅返回本单所需资料，禁止借识别页遍历会员 |
| 活动、优惠券 | 允许 | 允许 | 隐藏 | biz:campaign |
| 发票 | 允许 | 允许 | 开立、补印、读取，作废需授权，设置隐藏 | 开票、补印分别校验。发票设置不因具备读权限而开放 |
| 员工列表、建号、停用、改岗、角色、日志 | 允许 | 隐藏 | 隐藏 | biz:store:admin。不为重发密码开放全员列表 |
| 重发员工临时密码 | 限合格目标 | 独立受限入口 | 隐藏 | biz:staff:pwd-reset 加服务端目标校验，禁止本人 |
| 主体管理、开店、进件、连锁 | 允许 | 隐藏 | 隐藏 | 按各接口要求判定。普通员工在获授权的门店中选店与管理门店分开 |
| 方案说明、商城采购 | 查看和采购 | 只读说明 | 默认不展示管理入口 | 目录走成员资格，采购由服务端 biz:store:admin 判定 |
| 设备、软件更新 | 允许 | 按当前预置允许 | 隐藏 | pos:device、pos:device:update。调试入口不计入正式能力 |

## 5. 优先修正的问题

### P0　平台编辑可能丢失原有固定权限

现有店长预置包含 biz:staff:pwd-reset 与 biz:invoice:setup。BizPerms.assignableCodes 排除了这两项，MerchantRoleServiceImpl.updateBuiltinPoints 复用可授集合校验并整体替换。完整回传可能被拒，只回传可编辑点可能丢失固定项。此为静态风险，未在共享环境执行保存。

建议服务端区分固定点、可编辑点、禁止新增点。以当前预置角色固定点与本次合法编辑点合并后保存，不允许把店长固定点复制给其他角色。提交校验版本，记录增删前后值。上线前在隔离库验证无变化保存、增删一个普通点、拒绝非法授予、并发修改和回滚。

### P0　重发密码与修改账号的授权范围过宽

GET /biz/staff 要求 biz:store:admin。POST /biz/staff/temp-password、/biz/staff/password、/biz/staff/login 当前共用 biz:staff:pwd-reset。该码实际覆盖重发、重设以及修改登录资料。临时密码接口注释仍写门店型，服务层 tempPasswordTarget 已按可管理的在职员工登录人判断。Pocket 对门店型账号的展示不能替代这个校验。

建议首版仅开放本店普通门店型员工的临时密码重发。员工登录标识变更和指定密码重设收回老板管理范围，本人自助流程单独保留。需先排查其他客户端对这三条接口的依赖，再调整契约。

- 在「我的」增加员工登录协助入口。优先通过服务端受限查询按工号查找，仅返回脱敏姓名、工号、成员号和可执行动作。该查询为建议新增能力，当前未实现。
- 服务端在查询和提交两次判定。排除本人、老板、全局登录人、已停用、不同主体、非本店及在其他店担任店长者。普通员工跨店共用登录人时，建议由老板处理，避免影响其他门店。
- 保留 Idempotency-Key，临时密码只在确认后展示，不写日志、缓存或截图。首次登录强制改密，核对旧会话失效。不要把设备 PIN 重设与登录密码重发合并。

### P1　购买按钮与采购权限不一致

店长点击升级可进入方案页并看到购买按钮，未发起购买。ShopMallAuthority 区分 browse 和 purchase，CommerceRoutePolicy.PROCUREMENT_DUTY 为 biz:store:admin。查采购订单、购买及申请商城退款均有独立于目录浏览的校验。不能由按钮可见推断已经越权成交。

Pocket 将「商城」拆成方案说明和采购操作。无采购权时卡片改为查看方案，详情移除购买、升级、续订和支付按钮。方案页、消息跳转、恢复未完成订单都复用此判断。保留服务端采购校验。零售订单退款权限不得用于商城退款。

### P1　岗位显示、轮岗和缓存

登录页把 OWNER 标为店长、MANAGER 标为主管，员工管理页又使用老板、店长。AccountSessions.merchantStaff 存在按展示文字映射身份的逻辑。建议先读取稳定角色码与 owner 标志，统一 OWNER＝老板、MANAGER＝店长、CLERK＝收银员。未知角色展示服务端名称，未确认身份不得推断为老板。多角色列出全部来源。

真实 POST /biz/staff/store 使用 granted 增删指定角色。轮岗从收银员升为店长，先授店长、回读，再按需撤收银员。降岗先确保基础岗位存在，再撤店长并回读；撤销失败必须明确显示仍有高权限。停用走 /biz/staff/status，核对主体成员其他门店影响。操作结束刷新上下文，重新判断已打开页面和待提交弹窗。现有定时刷新不能保证即时撤权，敏感写入以服务端最新权限为准。

## 6. 发布与验收

| 顺序 | 责任端 | 必须通过的用例 |
|---|---|---|
| 1 | 服务端、运营端 | 隔离库保存店长模板后两项固定点保留，其他岗位无法获得。回滚只恢复目标版本，OWNER 不可编辑 |
| 2 | 服务端 | 店长仅能重发合格目标，不能改登录资料或指定密码。覆盖本人、跨店、他店店长、停用、全局登录人。失败无副作用 |
| 3 | Pocket | 以相同店和不同身份核对底栏、我的权限、方案卡、消息入口及目标页。店长只能看方案，收银员单独开钱箱需授权。切人后旧角色页面不可继续提交 |
| 4 | 联调 | 本店实测授权成功、拒绝、过期、重复提交。升降岗同时核对 /biz/context、其他角色、直授和门店组。另一台设备验证停用后旧会话失效 |
| 5 | QA | 再测免费现金店，确认 STAFF 能力和人员额度。保留实际门店、操作人、时间、动作和脱敏结果。未取得免费独立店前不得用旧店代替 |

模拟器已验证三人建号、首次 PIN、菜单变化、模拟现金单、停复用与 7 条操作记录。模拟名册复用时重新初始化，不能证明真实密码生命周期。81 仍受建店与 40040 阻塞。服务端动态授权、网上采购拒绝和立即撤权尚未实测。

## 7. 实现定位


### 服务端

[BizIdentityResolverImpl](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java) · [BizPickupController](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPickupController.java) · [BizPerms](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java) · [OpsBizRoleController](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/api/ops/OpsBizRoleController.java) · [MerchantRoleServiceImpl](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/MerchantRoleServiceImpl.java) · [BizStaffController](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java) · [MerchantStaffServiceImpl](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/MerchantStaffServiceImpl.java) · [StoreOnlyStaffService](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/merchantbridge/impl/StoreOnlyStaffService.java) · [BizManagerGrantController](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizManagerGrantController.java) · [CommerceRoutePolicy](../../../backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/security/CommerceRoutePolicy.java) · [ShopMallAuthority](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/commercebridge/ShopMallAuthority.java)

### Pocket

[PermCodes](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/PermCodes.kt) · [Permissions](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt) · [PermissionSource](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt) · [PageIndex](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/PageIndex.kt) · [HomeScreen](../../../../pocket/android/feature/home/src/main/kotlin/ai/neargo/pos/feature/home/HomeScreen.kt) · [PosNavHost](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt) · [AccountSessions](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/AccountSessions.kt) · [RemoteStaff](../../../../pocket/android/feature/staff/src/main/kotlin/ai/neargo/pos/feature/staff/RemoteStaff.kt) · [StaffControllers](../../../../pocket/android/feature/staff/src/main/kotlin/ai/neargo/pos/feature/staff/StaffControllers.kt) · [MyselfScreens](../../../../pocket/android/feature/staff/src/main/kotlin/ai/neargo/pos/feature/staff/MyselfScreens.kt)

Pocket 链接按两个仓库并列检出的本地目录组织。
