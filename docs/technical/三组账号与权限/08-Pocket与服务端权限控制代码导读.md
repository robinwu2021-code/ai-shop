# Pocket 和服务端如何控制商家员工权限

2026-12-16 · 当前两仓工作区源码导读 · [功能映射](Pocket当前权限映射.tsv) · [验证范围](../TDD-Pocket权限码对齐.md)

本文只讨论商家入口。老板和员工进入同一商家认证体系。会员、运营人员使用各自的认证入口。Pocket 源码链接按两仓相邻的目录结构生成。

## 1. 三个问题分别由谁回答

| 问题 | 数据来源 | 使用方 |
|---|---|---|
| 老板可以给角色配置哪些点 | GET /biz/role-perms 和 GET /biz/roles | Pocket 角色编辑页。前者是可选项，后者是角色已有值 |
| 当前员工在当前店有哪些权限 | GET /biz/context，使用 X-Store-No 选店 | Pocket 读取 owner、perms，结合门店方案、设备和在线状态展示入口 |
| 这一次业务请求能否执行 | 服务端商家会话、当前店、目标资源、权限码，必要时核销单次授权 | 网关及业务服务。客户端传入的角色名、权限列表不能作为放行依据 |

## 2. 数据库与角色配置

- mch_login 管登录，mch_account 表示主体内的成员身份，is_owner 表示老板。mch_grant 的 ROLE 行关联成员、范围和角色，PERMISSION 行直接授予权限点。门店组按成员门店展开。
- mch_role 定义角色，mch_role_point 保存权限码。服务端按店合并生效角色的点和有效直授。A 店的店长在 B 店只任收银员，选 B 店时只取 B 店结果。
- BizPerms.assignableCodes 限制普通角色可持有的点。selectableCodes 再过滤尚无客户端入口的点。角色目录还要与已实现的功能点和已注册模块取交集。恢复可选资格不会改变员工现有授权。
- 通配、门店管理、税务配置更新、发票设置及员工密码重设不能经普通角色任意下放。预置角色保存时保留既有的发票设置与密码重设点。Pocket 保存时保留未编辑的原始点，不将“可收款”展开成现金和电子两种权限。

[BizStaffController.java L409–424](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java#L409)

```java
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @GetMapping("/biz/role-perms")
    public List<PermOption> rolePerms() {
        // 模块没装的权限码不给勾：勾了也没有入口可用（TDD-网关层与统一权限 §2.6）
        FunctionRegistry functions = registry.getIfAvailable();
        // App 里还没有入口的码也不给勾（TDD-B端角色页收起未接入App的权限码）；建、改角色的校验仍按 assignableCodes
        java.util.Set<String> selectable = BizPerms.selectableCodes();
        java.util.Map<String, PermOption> options = new java.util.TreeMap<>();
        permConfig.functions(BIZ_END).stream()
                .flatMap(f -> f.points().stream())
                .filter(p -> DONE.contains(p.backendStatus()) && p.permCode() != null)
                .filter(p -> selectable.contains(p.permCode()))
                .filter(p -> functions == null || functions.registered(Realm.MERCHANT, p.permCode()))
                .forEach(p -> options.putIfAbsent(p.permCode(), new PermOption(p.permCode(), p.name())));
        return List.copyOf(options.values());
    }
```

## 3. 服务端如何建立门店上下文

商家登录或员工登录成功后，业务请求携带商家会话和所选门店。BizContextFilter 在商家认证域内解析身份并校验请求门店，处理结束后清除本次请求的上下文。门店号用于选择已授权的范围。身份解析器生成各店权限集合。

[BizIdentityResolverImpl.java L461–464](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L461)

```java
        StorePerms rolePerms = permsByStore(merchant.getEntityNo(), rolesByStore);
        return new BizContext(merchant.getEntityNo(), pickupNos, Set.of(), storeNos, defaultStore,
                Boolean.TRUE.equals(membership.getIsOwner()), rolesByStore,
                merge(rolePerms.permsByStore(), grantsByStore), rolePerms.courierOnlyStores());
```

下发和鉴权都读 currentPerms。老板返回裸通配，普通员工取当前门店的集合，未选店或无本店记录时返回空集。普通权限码精确匹配，不支持模块前缀通配。老板仍受主体、店铺范围及业务条件约束。

[BizContext.java L156–158](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java#L156)

```java
    public Set<String> effectivePerms() {
        return owner ? Set.of("*") : currentPerms();
    }
```

[BizContext.java L179–184](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java#L179)

```java
    private Set<String> currentPerms() {
        if (permsByStore == null || currentStoreNo == null || currentStoreNo.isBlank()) {
            return Set.of();
        }
        return permsByStore.getOrDefault(currentStoreNo, Set.of());
    }
```

[BizPickupController.java L97–103](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPickupController.java#L97)

```java
        var operator = staffService.operatorOf(ctx.merchantNo(), SecurityUtils.requireUser());
        return new BizContextVO(ctx.merchantNo(), ctx.currentStoreNo(), ctx.owner(),
                List.copyOf(ctx.storeNos()), List.copyOf(ctx.pickupNos()),
                List.copyOf(ctx.groupNos()), List.copyOf(ctx.staffRoles()),
                // **与判权同一个来源**（含自定义角色）：这里另算一遍的话，
                // 只有自定义角色的人会看到一个什么入口都没有的经营台
                List.copyOf(ctx.effectivePerms()),
```

以下为只具备建单、现金和本人班次权限的示例，省略其余字段。角色名仅用于展示，同名员工在另一家店可有不同的权限。

```json
{"currentStoreNo":"S001","owner":false,"staffRoles":["CLERK"],
 "perms":["biz:order:create","pay:cash:receive","pos:shift:own"]}
```

## 4. Pocket 如何刷新和展示

登录、换人、切店和冷启动恢复时按用户与门店选择缓存，在线时刷新。回前台在线刷新，定时刷新间隔为 15 分钟。切店后旧响应被丢弃，明确返回其他门店时清空当前状态。会话过期清缓存，普通联网失败会保留旧值。离线评估超过 72 小时后，写操作进入只读限制。离线 PIN 切换人员时不借用原令牌更新新员工的权限。

[PermissionLifecycle.kt L27–44](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/PermissionLifecycle.kt#L27)

```kotlin
    fun start() {
        if (job != null) return
        job = scope.launch {
            keys.distinctUntilChanged().collectLatest { k ->
                active = k
                if (k == null) { source.clear(); return@collectLatest }
                source.select(k.first, k.second)
                if (online()) source.refresh()
                source.evaluate(online())
                source.startAutoRefresh(scope)
            }
        }
    }

    fun onForeground() {
        if (active == null || !online()) return
        scope.launch { source.refresh() }
    }
```

[PermissionSource.kt L117–129](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L117)

```kotlin
    /** 业务响应只能要求重新取权限，不能授予权限。失效时先关闭旧入口，不自动重放原请求。 */
    suspend fun onPermissionSignal(storeNo: String?, version: String?, denied: Boolean) {
        val ticket = mutex.withLock {
            val (user, selected) = key ?: return
            val ctx = state.value ?: return
            if (user.startsWith(STAFF_PREFIX) || (storeNo != null && selected != storeNo)) return
            if (!denied && (version == null || version == ctx.permissionVersion)) return
            revision++
            evict(user, selected)
            revision
        }
        refreshVersion(ticket)
    }
```

PosNavHost 将当前策略和底栏传入 Compose。PermCodes 是字符串常量，Perm 将功能映射到一个或多个码，PermissionPolicy 再加入只读等条件。只有 Allow 可以直接操作。Auth 可以展示申请入口，Deny 隐藏或拦截。P0 调整后，基础枚举中的 Auth 在实际会话里默认转为 Deny，仅在线终端退款可通过专用入口申请。版本变化及业务拒绝触发刷新，明确撤权会同时清除本人和离线员工快照。

[Permissions.kt L103–107](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt#L103)

```kotlin
        fun stateOf(perm: Perm, codes: Collection<String>, all: Boolean = ALL in codes): PermState = when {
            all || perm.codes.any { it in codes } -> PermState.Allow
            perm.authorizable -> PermState.Auth
            else -> PermState.Deny
        }
```

[Permissions.kt L189–204](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt#L189)

```kotlin
    private fun access(perm: Perm): PermState {
        val access = Perm.stateOf(perm, codes, all)
        // 只有明确传递并核销 grantNo 的操作可申请单次授权。
        return if (serverEnforced && access == PermState.Auth) PermState.Deny else access
    }

    fun state(perm: Perm): PermState =
        if (unavailable(perm) != null) PermState.Deny else access(perm)

    fun terminalRefundDecision(label: String): GateDecision =
        if (visible(Perm.OrderView) && !readOnly && state(Perm.Refund) != PermState.Allow)
            GateDecision.NeedAuth(Perm.Refund, label)
        else decide(Perm.Refund, label)

    /** 入口要不要显示：「可以」或「需店長授權」都显示；「不可以」或暂时不可用（[unavailable]）不显示。 */
    fun visible(perm: Perm): Boolean = unavailable(perm) == null && access(perm) != PermState.Deny
```

建单、订单、库存和预约分别判断。示例员工在零售模式可见收银和我的，不能查订单或进入会员识别。商品列表作为建单素材与商品管理底栏分别处理。

[PageIndex.kt L391–400](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/PageIndex.kt#L391)

```kotlin
fun StoreTab.visibleTo(p: PermissionPolicy): Boolean = when (this) {
    StoreTab.Sale, StoreTab.Dine -> p.visible(Perm.OrderCreate)
    StoreTab.Collect -> p.visible(Perm.PayCollect) || p.visible(Perm.SalePay)
    // 商品页可看：只能查看（D-6）时也照样显示，页内的写入走闸门
    StoreTab.Goods -> p.granted(Perm.GoodsNew) || p.granted(Perm.GoodsPrice) || p.granted(Perm.GoodsStock)
    StoreTab.Appts -> p.visible(Perm.BookingView)
    StoreTab.Orders -> p.visible(Perm.OrderView)
    StoreTab.Store -> STORE_TAB_PERMS.any(p::visible)
    StoreTab.Mine -> true
}
```

收款汇总按现金或电子任一满足。混合支付需要两者，其他方式还要求记录外部收款权限。具体方式仍受门店启用状态等限制。

[PayScreens.kt L73–78](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/PayScreens.kt#L73)

```kotlin
internal fun PayMethod.allowedFor(policy: PermissionPolicy): Boolean = when (this) {
    PayMethod.Cash -> policy.visible(Perm.CashReceive)
    PayMethod.Other -> policy.canTakePayment() && policy.has(PermCodes.PAY_OFFLINE_RECORD)
    PayMethod.Split -> policy.visible(Perm.CashReceive) && policy.visible(Perm.PayCollect)
    else -> policy.visible(Perm.PayCollect)
}
```

## 5. 服务端如何执行最终校验

**直接授权。** 例如生成动态收款码，控制器先通过 PermChecker.canBiz 读取 BizContext.can，业务层使用当前门店。仅现金的员工没有 mch:pay:collect，即使调到该接口也不能出码。缺少业务权限时返回 BIZ_ROLE_FORBIDDEN，和身份不符、数据越界分别处理。

[BizPaymentController.java L118–126](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/pay/BizPaymentController.java#L118)

```java
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @PostMapping("/biz/payment/collection")
    public CollectView collect(@RequestBody CollectReq req) {
        if (req.requestKey() != null && !req.requestKey().matches("[A-Za-z0-9_.:-]{8,64}")) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        }
        return app.collect(BizContext.requireStoreNo(), req.amountMinor(), req.subject(), req.expireMinutes(),
                req.bizNo(), req.presentAs(), req.requestKey());
    }
```

**对象范围。** 员工密码协助要求 biz:staff:pwd-reset。查询从会话取得主体、门店和操作者，服务再检查工号、在职状态、本店关系、账号类型并排除本人、老板和任一店的店长。查询只返回脱敏摘要，确认后另调临时密码接口并重新校验。完整员工管理要求 biz:store:admin。

[BizStaffController.java L218–225](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java#L218)

```java
    @PreAuthorize("@perm.canBiz('" + BizPerms.STAFF_PWD_RESET + "')")
    @PostMapping("/biz/staff/password-target")
    public MerchantStaffService.PasswordTarget passwordTarget(
            @RequestBody @jakarta.validation.Valid PasswordTargetReq req) {
        String entity = BizContext.requireMerchantNo();
        return staffService.passwordTarget(entity, BizContext.current().currentStoreNo(),
                actorAccountNo(entity), req.employeeCode());
    }
```

**单次授权。** 以下是服务端储值退款接口的能力。Pocket 当前仅终端退款已接入完整核销，储值退款仍须本人持权。客户端申请 POST /biz/auth/manager-grants，服务端校验可申请的权限和审批人在本店的资格，在线授权有效期 5 分钟。没有直接权限时，退款接口核销与主体、店、申请人和权限匹配的 grantNo，并绑定订单。同一业务重试可幂等处理，不能跨单复用。离线补报单独记录。只有显式接入授权核销的接口才能使用该机制。

[BizStoredValueController.java L183–203](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStoredValueController.java#L183)

```java
    @PreAuthorize("@perm.merchantAccount()")
    @PostMapping("/biz/stored-value/consumptions/order/{orderNo}/refund")
    public EntitlementServiceUseCoordinator.ServiceOrderRefund refundConsumption(@PathVariable String orderNo,
            @RequestBody RefundConsumption request) {
        String entity = BizContext.requireMerchantNo();
        var ctx = BizContext.current();
        var allowed = ctx.allowedStoresOrAll();
        if (allowed != null && !allowed.contains(request.storeNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!ctx.withStore(request.storeNo()).can(BizPerms.PAY_REFUND)) {
            var port = grants == null ? null : grants.getIfAvailable();
            if (request.grantNo() == null || port == null || operators == null) {
                throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.PAY_REFUND));
            }
            var user = SecurityUtils.requireUser();
            String requester = operators.staffNo(entity, user.userNo(), user.subjectKind() == SubjectKind.MCH);
            if (requester == null) throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
            port.consume(entity, request.storeNo(), request.grantNo(), BizPerms.PAY_REFUND, requester,
                    "SVR:" + orderNo);
        }
        return serviceUses.refund(context("refund-sv-service"), entity, request.storeNo(), orderNo);
    }
```

## 6. 上线前如何核对

1. 用实际门店比对角色目录、角色保存回读和员工 context。若目录无某码，先核查可选资格、模块注册及实现状态。若员工缺码，按当前店检查角色和直授有效期。
2. 用同一员工切换两家不同授权的门店，检查底栏、页面直达、操作按钮与目标资源范围。撤权后分别检查下一次服务端请求和客户端刷新，记录两者生效时间。
3. 重点验证可申请操作的审批、过期、跨单及同单重试。明确撤权已接入刷新，联调时核对网关是否透传 X-Permission-Version。

静态映射验证涵盖 42 个功能项和 38 个唯一权限码。前次模拟器使用独立演示包，未完成 81 环境的真实账号与全链路联调。
