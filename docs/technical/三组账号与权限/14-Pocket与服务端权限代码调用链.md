# Pocket 商家权限调用链 · 从登录到现金入账

2026-12-16 · 按本地两个仓库的正式联网分支静态追踪。点击文件行号可定位源码，Pocket 链接要求两个仓库同级检出。下图省略参数与部分中间调用，非运行时抓包。

```text
Pocket 登录 / 切店 / 换人
  PermissionLifecycle.start → PermissionSource.select → refresh
  RemotePermContextApi.fetch → GET /biz/context + X-Store-No
                                   ↓
每次商家请求   MerchantTokenAuthFilter → BizContextFilter.doFilterInternal
                                   ↓
  BizIdentityResolverImpl.resolveAuthenticated → resolve
    ├─ StoreRoleGrants.loginRoles → mch_grant(ROLE) + mch_store + mch_role.version
    │  └─ permsByStore → RolePointStore.effectivePoints → 未命中时查 mch_role_point
    └─ storePermissionGrants → mch_grant(PERMISSION)
                       ↓ merge（按店）
  BizContext.set → currentStoreNo → currentPerms()
    ├─ 下发   BizPickupController.context → effectivePerms() → perms
    │           ↓
    │        PermissionSource.current → policy() → 菜单 / 路由 / 按钮
    │           ↓ 点击收款，新请求再次走认证及上下文解析
    ├─ 建单   @PreAuthorize → ApiActionGuard.check() → JdbcResourceStore.fixedPermission → 双判
    └─ 记账   @PreAuthorize → ApiActionGuard.check → JdbcResourceStore.actionPermission
                → 旧规则和数据库规则分别调用 BizContext.can
                ├─ 拒绝 → BIZ_ROLE_FORBIDDEN
                └─ 允许 → Controller → Service → 订单校验与事务写入
  finally → BizContext.clear
```

## 1. 谁触发取权

| 顺序 | 断点 | 输入与输出 |
|---|---|---|
| 1 | [PosNavHost.kt:1361](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt#L1361) → [PermissionGate.kt:42](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PermissionGate.kt#L42) → [PermissionLifecycle.kt:27](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/PermissionLifecycle.kt#L27) | PermissionRefreshEffect 启动监听。[BridgeModule.kt:94](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/BridgeModule.kt#L94) 用 StaffIdentity.permUserKey 和 storeNo 组成键。键为空则 clear |
| 2 | [PermissionSource.kt:95](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L95) → [PermissionSource.kt:131](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L131) | select 先换成该人该店的缓存。在线 refresh 调 refreshVersion，记录 revision 防止旧响应覆盖新会话 |
| 3 | [RemotePermContext.kt:24](../../../../pocket/android/feature/auth/src/main/kotlin/ai/neargo/pos/feature/auth/perm/RemotePermContext.kt#L24) | RemotePermContextApi.fetch 显式带 X-Store-No。decode 读取 owner、perms、staffRoles、currentStoreNo 及响应头 X-Permission-Version |

## 2. 服务端怎样算出权限集合

1. [BizGatewayEnd.java:100](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/BizGatewayEnd.java#L100) 创建 MerchantTokenAuthFilter，[BizGatewayEnd.java:142](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/BizGatewayEnd.java#L142) 加入上下文过滤器。[BizContextFilter.java:102](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContextFilter.java#L102) 只处理 MERCHANT 会话，调用 resolveAuthenticated。成员解析入口在 [BizIdentityResolverImpl.java:273](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L273)。
2. [BizIdentityResolverImpl.java:354](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L354) 用当前成员号调 [StoreRoleGrants.java:65](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/StoreRoleGrants.java#L65) 的 loginRoles，联查有效授权、门店和岗位版本。[BizIdentityResolverImpl.java:160](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L160) 的 permsByStore 按版本复用权限点，未命中才批量读取 mch_role_point。自定义同码优先，多个岗位按店取并集。
3. [BizIdentityResolverImpl.java:99](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L99) 的 storePermissionGrants 单独读取门店和门店组直授权限。[BizIdentityResolverImpl.java:457](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L457) 调 merge 合并两路结果，构造 BizContext。撤掉岗位仍有权限时，先检查另一个岗位及直授来源。
4. [BizContextFilter.java:56](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContextFilter.java#L56) 的 withRequestedStore 仅在授权门店集合内切店，否则保留解析出的上下文。[BizContextFilter.java:104](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContextFilter.java#L104) 设置请求上下文、写权限版本、执行准入，finally 清理。这里没有无条件拒绝未知店号，需分别验证准入和业务对象归属。
5. [BizPickupController.java:90](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPickupController.java#L90) 的 context 返回 staffRoles 和 effectivePerms。[BizContext.java:156](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java#L156) 与 [BizContext.java:130](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java#L130) 都通过 [BizContext.java:179](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizContext.java#L179) 读取当前店权限。属主返回裸星号，员工按精确码匹配，模块通配如 biz:* 不生效。owner 专属操作另验身份。

## 3. 同一组码怎样控制 Pocket 三层 UI

[PermissionSource.kt:143](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L143) 校验响应版本序号和店号，成功后更新 current。[PermissionSource.kt:66](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L66) 的 policy() 构造 serverEnforced=true 的 PermissionPolicy。[PosNavHost.kt:444](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt#L444) 订阅 current，[PosNavHost.kt:484](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt#L484) 向子页面提供 LocalStorePolicy。

| 层级 | 调用链 | 现金场景 |
|---|---|---|
| 底栏 | [PosNavHost.kt:459](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt#L459) → [PageIndex.kt:374](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/PageIndex.kt#L374) 的 storeTabs | 结合业态、门店功能与员工权限。开单员也能进工作台 |
| 路由 | [PosNavHost.kt:981](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/nav/PosNavHost.kt#L981) → [StoreTabs.kt:28](../../../../pocket/android/core/ui/src/main/kotlin/ai/neargo/pos/core/ui/StoreTabs.kt#L28) 的 allowPage → [StorePage.kt:17](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/StorePage.kt#L17) 的 allowed | CashRoute 要求 StorePage.Cash → Perm.CashReceive。缺权触发 denied 并停止渲染 |
| 按钮 | [PayScreens.kt:139](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/PayScreens.kt#L139) → [PayScreens.kt:73](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/PayScreens.kt#L73) 的 PayMethod.allowedFor → [Permissions.kt:205](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt#L205) 的 visible | 现金看 CashReceive，电子看 PayCollect，混合需要两项，外部登记还检查 PAY_OFFLINE_RECORD |
| 判定 | [Permissions.kt:104](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt#L104) 的 Perm.stateOf → [Permissions.kt:190](../../../../pocket/android/core/common/src/main/kotlin/ai/neargo/pos/core/common/Permissions.kt#L190) 的 access | 单个功能的 codes 按任一命中。正式策略把普通 Auth 降为 Deny。多条件动作在上层组合，终端退款另走单次授权 |

## 4. 点击确认收款后，谁真正拦截

以新建零售现金单为例。[PayScreens.kt:185](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/PayScreens.kt#L185) 的 CashScreen 把确认按钮绑定到 [CashController.kt:58](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/CashController.kt#L58) 的 confirm。在线调用 CheckoutApi.payCash，[Sale.kt:325](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/Sale.kt#L325) 将正式实现注入为 RemoteCheckoutApi。离线分支走 payOffline，不能用下面的在线链证明离线已验权。

| 顺序 | 调用链 | 权限及失败行为 |
|---|---|---|
| 1 建单 | [RemoteCheckout.kt:48](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/RemoteCheckout.kt#L48) → [StoreOrders.kt:367](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/StoreOrders.kt#L367) → POST /biz/store-orders → [BizStoreOrderController.java:66](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizStoreOrderController.java#L66) | ORDER_CREATE 即 biz:order:create。建单返回 Err 时停止记账。已有单先核金额，复用已有单号 |
| 2 记账 | [RemoteCheckout.kt:66](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/RemoteCheckout.kt#L66) → POST /biz/payment/offline-records → [BizOfflineRecordController.java:72](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOfflineRecordController.java#L72) | CASH 检查 pay:cash:receive，非 CASH 检查 mch:pay:offline:record。两个请求都重新解析当前身份与门店 |
| 3 鉴权 | 建单仍用 [PermChecker.canBiz](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/PermChecker.java#L98)。记账进入 [ApiActionGuard.check](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/ApiActionGuard.java#L48) → [JdbcResourceStore.actionPermission](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/iam/resource/JdbcResourceStore.java#L45) | 当前店须与请求头一致。按方法、路由模板、处理方法和付款方式读取生效规则。旧判定和库规则必须同时允许，规则不可用时拒绝 |
| 4 写入 | [OfflineRecordServiceImpl.java:124](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/OfflineRecordServiceImpl.java#L124) 的 record → requireOwnOrder → writes.execute → insert → [StoreOrderSettlementServiceImpl.java:118](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/StoreOrderSettlementServiceImpl.java#L118) 的 afterOfflineRecorded | 按幂等键检查重放。带订单号时校验归属，锁单、检查待付状态、币种和终端收款冲突，再 settle。事务失败回滚本次记录 |
| 5 失败处理 | [RemoteCheckout.kt:84](../../../../pocket/android/feature/sale/src/main/kotlin/ai/neargo/pos/feature/sale/RemoteCheckout.kt#L84) 的 cancelIfNoRecord | 新建单记账失败时尝试确认无记录再取消。查询和取消各有独立鉴权，不能保证建单与记账跨请求原子完成 |

服务端实际表达式摘自 BizOfflineRecordController。

```java
@PreAuthorize("@apiActionGuard.check(#body)")
@PostMapping("/biz/payment/offline-records")
```

[试点设计与验收](../TDD-商家接口数据库鉴权.md) · [V761 规则种子](../../../backend/shop-app/src/main/resources/db/migration/V761__api_action_rule.sql)。网关扫描归类为 DEFER，实际判定由方法安全代理执行。Pocket 无需传权限码。

建单等固定动作使用 `@PreAuthorize("@apiActionGuard.check()")`。框架从 MVC 获取 HTTP 方法、路由模板与处理器，在 [V762](../../../backend/shop-app/src/main/resources/db/migration/V762__biz_action_p0.sql) 绑定的资源上读取 STATIC 或 ANY 规则，与冻结的旧规则独立判定。两者都允许才进入业务方法。额外门店参数、属主和原单归属继续单独校验。详见 [P0 迁移台账](P0-接口迁移与对比.tsv)。

## 5. 撤权与断点顺序

[RolePointStore.effectivePoints](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/RolePointStore.java#L41) 在当前授权和角色定义确定后复用同版本权限集合。角色更新时在同一事务递增版本，再次请求会换用新键。直授、门店与成员状态仍实时解析。

[ApiClient.kt:108](../../../../pocket/android/core/network/src/main/kotlin/ai/neargo/pos/core/network/ApiClient.kt#L108) 对已认证的 /biz/ 请求识别 Forbidden 或版本头，排除 context 本身。[BridgeModule.kt:102](../../../../pocket/android/app/src/main/kotlin/ai/neargo/pos/handheld/di/BridgeModule.kt#L102) 转交 [PermissionSource.kt:118](../../../../pocket/android/core/auth/src/main/kotlin/ai/neargo/pos/core/auth/PermissionSource.kt#L118) 的 onPermissionSignal。当前店被拒或版本改变时先 evict 再 refreshVersion。离线 PIN 切入的员工不使用原令牌刷新。切店后旧响应被丢弃，响应店号不符时清缓存并返回 perm_store_mismatch。

- **页面缺失**，先看 context.perms，再看 current、storeTabs、allowPage 和 allowedFor。
- **按钮可见但提交失败**，分别检查建单与记账请求的 currentStoreNo、canBiz 入参和业务异常。不要为修复现金流程补授外部登记权。
- **撤权验证**，在打开现金页后撤掉唯一现金权，预期下一次记账被拒且无现金流水，授权刷新后退出失权页。还需检查先前建单的状态。此为联调验收用例，尚未通过真实环境验证。

[权限控制规则](13-商家与Pocket权限控制方案.md) · [功能码对照](Pocket当前权限映射.tsv) · [本地模拟器验证范围](12-商家岗位P0实施与模拟器验收.md)
