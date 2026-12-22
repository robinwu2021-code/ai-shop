package ai.neargo.commerce.starter.security;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.access.AccessStatus;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Method and full canonical path are assigned by the server. Unknown store routes are closed. */
public final class CommerceRoutePolicy {
    public enum Lane {
        ACCOUNT,
        BOOTSTRAP,
        END_PROTECTED,
        LEGACY_PREVIEW,
        DENY
    }

    public record Route(
            Lane lane,
            String pathStore,
            String entitlement,
            String capability,
            boolean newModelOnly,
            boolean foundation) {
        public Route(
                Lane lane,
                String pathStore,
                String entitlement,
                String capability,
                boolean newModelOnly) {
            this(lane, pathStore, entitlement, capability, newModelOnly, false);
        }

        private Route(Lane lane, String pathStore, String entitlement, String capability) {
            this(lane, pathStore, entitlement, capability, false);
        }
    }

    /**
     * 主机登记的「门店成员即可」路由：主机已有的日常经营接口（商品、订单、主体、收款……）。
     * 登录的是账户；这些接口在请求里选门店（X-Store-No），按「令牌 + 该门店成员 + 接口自己的权限码」放行，
     * 不要求业务端权益。没登记的受保护路由照旧默认拒绝。
     *
     * @param methods HTTP 方法
     * @param path    完整路径的正则（整串匹配）
     */
    public record HostRoute(Set<String> methods, Pattern path, boolean storeInPath) {
        public static HostRoute of(String methods, String pathRegex) {
            return new HostRoute(Set.of(methods.split(",")), Pattern.compile(pathRegex), true);
        }

        /**
         * 路径里没有门店号的登记：{@code /biz/store/snapshots/members} 的第二段是资源名，不是门店。
         * 用 {@link #of} 登记的话，它会被当成路径门店去和 {@code X-Store-No} 比，永远对不上。
         */
        public static HostRoute storeless(String methods, String pathRegex) {
            return new HostRoute(Set.of(methods.split(",")), Pattern.compile(pathRegex), false);
        }

        boolean matches(String method, String fullPath) {
            return methods.contains(method) && path.matcher(fullPath).matches();
        }
    }

    private final List<HostRoute> hostRoutes;

    public CommerceRoutePolicy() {
        this(List.of());
    }

    public CommerceRoutePolicy(List<HostRoute> hostRoutes) {
        this.hostRoutes = List.copyOf(hostRoutes);
    }

    public static final String BIZ = "END_BIZ_APP", POS = "END_APP_POS", RETAIL = "END_RETAIL";
    public static final String PROCUREMENT_DUTY = "biz:store:admin";
    private static final Set<String> SELECTION_READS =
            Set.of("/biz/context", "/biz/stores/mine", "/biz/store/list", "/biz/merchant/profile");
    private static final Set<String> ACCOUNT =
            Set.of(
                    "POST /biz/auth/login",
                    "POST /biz/auth/identities",
                    "POST /biz/auth/identities/enter",
                    "GET /biz/auth/identities/mine",
                    "POST /biz/auth/staff-login",
                    "POST /biz/auth/otp/send",
                    "POST /biz/auth/email-otp/send",
                    "POST /biz/auth/logout",
                    "GET /biz/auth/context",
                    "GET /biz/merchant/apply",
                    "GET /biz/auth/password",
                    "POST /biz/auth/password",
                    // 锁屏核对本人密码（06 号契约）：按会话本人定位，与门店无关
                    "POST /biz/auth/verify-password",
                    // 本人登录凭证与注销（TDD-商户App统一登录与账号 端点 4–8）：按登录人定位，与门店无关
                    "GET /biz/auth/account",
                    "POST /biz/auth/phone/change",
                    "POST /biz/auth/email/bind",
                    "GET /biz/auth/deregister/precheck",
                    "POST /biz/auth/deregister",
                    "GET /biz/communities",
                    "POST /biz/merchant/quick-start",
                    "POST /biz/merchant/store-openings",
                    "POST /biz/entities",
                    "GET /biz/entities",
                    // 新增经营实体前识别登记证明（TDD-经营实体证件识别）：实体还不存在，只能是账号级
                    "POST /biz/entity-recognitions",
                    "GET /biz/merchant/store-setup",
                    "GET /biz/business-types",
                    // 账号本人的设置：按登录人定位，与门店无关；推送注册在登录后、选店前就会调
                    "POST /biz/merchant/display-name",
                    "POST /biz/push-token",
                    "POST /biz/push-token/unregister",
                    // 问题回报（TDD-商户App问题回报与版本 F10）：账号级。「选不了店」本身就是要回报的问题，不能逼人先选店
                    "POST /biz/feedback",
                    "GET /biz/feedback/mine",
                    // 本机切店 / 解绑（09-API设计 §4）：目标门店由宿主按登录人严格解析，不看当前选的店
                    "POST /biz/devices/current/store",
                    "DELETE /biz/devices/current",
                    // 写操作一律 POST（TDD-零售接口方法合规）：与上一行同一个动作，旧写法切换后删
                    "POST /biz/devices/current/delete");
    private static final String ID = "[A-Za-z0-9_-]{1,64}";
    // P1 management resources have their own actor/scope authorization, independent of store selection.
    private static final List<HostRoute> MANAGEMENT_ACCOUNT = List.of(
            // 储值治理（2026-11-19 对新模型门店开放）：品牌储值活动与发行方、主体的资金权限、资金品牌变更、
            // 发行方配置、储值结算单。与本表其余管理资源一样按 actor + 管理范围授权，不要求选门店。
            // 逐条登记：迁移清单等没有列在这里的储值管理入口仍然关闭。
            HostRoute.of("GET,POST", "/biz/management/brands/" + ID + "/stored-value/activities"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID),
            HostRoute.of("POST", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID + "/checks"),
            HostRoute.of("POST", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID + "/copies"),
            HostRoute.of("PUT", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID + "/draft"),
            HostRoute.of("POST", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID + "/stop-issuance"),
            HostRoute.of("POST", "/biz/management/brands/" + ID + "/stored-value/activities/" + ID + "/submissions"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/activity-context"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/activity-presets"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/activity-schedules"),
            HostRoute.of("GET,POST", "/biz/management/brands/" + ID + "/stored-value/issuer"),
            HostRoute.of("POST", "/biz/management/brands/" + ID + "/stored-value/issuer/activation"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/store-breakdown"),
            HostRoute.of("GET", "/biz/management/brands/" + ID + "/stored-value/summary"),
            HostRoute.of("POST", "/biz/entity/stored-value/financial-permissions"),
            HostRoute.of("GET", "/biz/management/stored-value/activities/" + ID + "/summary"),
            HostRoute.of("GET", "/biz/management/stored-value/financial-brand-changes/" + ID),
            HostRoute.of("POST", "/biz/management/stored-value/financial-brand-changes/" + ID + "/resumptions"),
            HostRoute.of("GET", "/biz/management/stored-value/financial-capability"),
            HostRoute.of("GET", "/biz/management/stored-value/financial-resources"),
            HostRoute.of("GET", "/biz/management/stored-value/issuers/" + ID + "/collection-routes"),
            HostRoute.of("POST", "/biz/management/stored-value/issuers/" + ID + "/configuration-checks"),
            HostRoute.of("POST", "/biz/stored-value/issuer/configuration-versions"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-bills/generations"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills/" + ID),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills/" + ID + "/actions"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-bills/" + ID + "/adjustments"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-bills/" + ID + "/dispute-resolutions"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-bills/" + ID + "/disputes"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills/" + ID + "/events"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills/" + ID + "/items"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-bills/" + ID + "/payment-resolutions"),
            HostRoute.of("GET,POST", "/biz/management/stored-value/settlement-bills/" + ID + "/payments"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-bills/" + ID + "/reconciliation-confirmations"),
            HostRoute.of("GET", "/biz/management/stored-value/settlement-entity-candidates"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-payments/" + ID + "/receipt-confirmations"),
            HostRoute.of("POST", "/biz/management/stored-value/settlement-payments/" + ID + "/voids"),
            HostRoute.of("GET", "/biz/management/stored-value/store-issuer-summary"),
            HostRoute.of("GET", "/biz/management/stores/" + ID + "/stored-value/financial-brand-change-original"),
            HostRoute.of("POST", "/biz/management/stores/" + ID + "/stored-value/financial-brand-changes"),
            HostRoute.of("GET,POST", "/biz/management/stores/" + ID + "/stored-value/issuer"),
            HostRoute.of("POST", "/biz/management/stores/" + ID + "/stored-value/issuer/access-refresh"),
            HostRoute.of("POST", "/biz/management/stores/" + ID + "/stored-value/issuer/prepare"),
            HostRoute.of("GET", "/biz/brand-marketing/(?:context|command/get|(?:activity|coupon|coupon-issue|cost-rule|cost-statement)/list)"),
            HostRoute.of("POST", "/biz/brand-marketing/(?:activity/(?:update|publish|pause)|coupon/(?:create|publish|pause)"
                    + "|coupon-issue/(?:preview|create)|cost-rule/(?:create|publish)|cost-statement/(?:generate|confirm|cancel))"),
            // 品牌与连锁（n_base 四域 WP2，用户 2026-12-02 定）：作用域与对象编号不进路径。列表复数、单个对象单数；
            // 品牌号走查询串 / 请求体，当前连锁走 X-Chain-No / X-Store-No，入退连锁的门店走 X-Store-No。
            // 写操作一律 POST（TDD-零售接口方法合规）：PUT、PATCH、DELETE 的 POST 写法，与旧写法同一判法，旧写法切换后删
            HostRoute.of("POST", "/biz/(?:brand|brand/legal-entity|chain|chain/store-groups|chain/franchise)/update"),
            HostRoute.of("POST", "/biz/space/grant/delete"),
            HostRoute.of("GET,POST", "/biz/brands"),
            HostRoute.of("GET,PUT", "/biz/brand"),
            HostRoute.of("GET", "/biz/brand/(?:commands|audit-events|legal-entity-candidates|legal-entity/commands)"),
            HostRoute.of("POST", "/biz/brand/status-changes"),
            HostRoute.of("PUT", "/biz/brand/legal-entity"),
            HostRoute.of("GET,POST", "/biz/chains"),
            HostRoute.of("GET,PUT", "/biz/chain"),
            HostRoute.of("POST", "/biz/chain/status-changes"),
            HostRoute.of("GET", "/biz/chain/(?:stores|entity-candidates)"),
            HostRoute.of("GET,POST", "/biz/chain/settlement-designations"),
            HostRoute.of("POST", "/biz/chain/settlement-designations/accept"),
            HostRoute.of("POST", "/biz/store/chain-changes(?:/check)?"),
            // 总部下发（n_base 四域 WP5，09 §5.3）：当前连锁同上，下发号走查询串 / 请求体
            HostRoute.of("GET,POST", "/biz/chain/dispatches"),
            HostRoute.of("POST", "/biz/chain/dispatches/(?:preview|nudge|withdraw)"),
            HostRoute.of("GET", "/biz/chain/dispatch-progress"),
            // 加盟合约、门店分组、总部角色、入连锁邀请（n_base 四域 WP6）
            HostRoute.of("GET,PUT", "/biz/chain/store-groups"),
            HostRoute.of("GET", "/biz/chain/hq-roles"),
            HostRoute.of("GET,PATCH", "/biz/chain/franchise"),
            HostRoute.of("POST", "/biz/chain/franchise-invitations"),
            HostRoute.of("POST", "/biz/store/chain-invitations/(?:accept|decline)"),
            HostRoute.of("GET", "/biz/merchant/store-creation-context"),
            HostRoute.of("GET", "/biz/app/legal-subjects"),
            HostRoute.of("GET,POST", "/biz/app/operating-entities"),
            HostRoute.of("GET", "/biz/app/operating-entity"),
            HostRoute.of("GET", "/biz/app/operating-entities/create-result"),
            // 旧路径：pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）
            HostRoute.of("GET", "/biz/app/operating-entities/" + ID),
            HostRoute.of("GET", "/biz/app/operating-entities/create-results/" + ID),
            HostRoute.of("GET", "/biz/merchant/store-claims/by-request/" + ID),
            HostRoute.of("GET", "/biz/merchant/store-claims/" + ID),
            HostRoute.of("POST", "/biz/merchant/store-claims/" + ID + "/resume"),
            HostRoute.of("GET", "/biz/management/context"),
            HostRoute.of("POST", "/biz/management/spaces"),
            // 管理空间（09-API设计 §0.6）：空间号与授权号走查询串 / 请求体
            HostRoute.of("GET", "/biz/space/(?:resources|recipients|entities|stores|grant-options|grant-command)"),
            HostRoute.of("POST", "/biz/space/grants"),
            HostRoute.of("DELETE", "/biz/space/grant"),
            // 旧路径：pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）
            HostRoute.of("GET", "/biz/management/spaces/" + ID + "/grant-options"),
            HostRoute.of("GET", "/biz/management/spaces/" + ID + "/grant-commands/(?:GRANT_ISSUE|GRANT_REVOKE)"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/operating-context"),
            HostRoute.of("GET", "/biz/management/brand-changes/" + ID),
            HostRoute.of("POST", "/biz/management/brand-changes/" + ID + "/decisions"),
            HostRoute.of("GET", "/biz/entity/payment-merchants"));
    // 这几条管理路由上的 X-Store-No / X-Chain-No 是「操作对象」（入退连锁的门店、当前连锁），不是会话选店：
    // 授权在业务层按管理授权判（store.brand.change、chain.manage…），不要求操作人能进这家店（受托管理员不是门店成员）。
    private static final List<HostRoute> MANAGEMENT_SCOPE_HEADER = List.of(
            HostRoute.of("POST", "/biz/(?:chain|chain/store-groups|chain/franchise)/update"),
            HostRoute.of("POST", "/biz/store/chain-changes(?:/check)?"),
            HostRoute.of("GET,PUT", "/biz/chain"),
            HostRoute.of("POST", "/biz/chain/status-changes"),
            HostRoute.of("GET", "/biz/chain/(?:stores|entity-candidates)"),
            HostRoute.of("GET,POST", "/biz/chain/settlement-designations"),
            HostRoute.of("GET,POST", "/biz/chain/dispatches"),
            HostRoute.of("POST", "/biz/chain/dispatches/(?:preview|nudge|withdraw)"),
            HostRoute.of("GET", "/biz/chain/dispatch-progress"),
            HostRoute.of("GET,PUT", "/biz/chain/store-groups"),
            HostRoute.of("GET", "/biz/chain/hq-roles"),
            HostRoute.of("GET,PATCH", "/biz/chain/franchise"),
            HostRoute.of("POST", "/biz/chain/franchise-invitations"),
            HostRoute.of("POST", "/biz/store/chain-invitations/(?:accept|decline)"));
    private static final Pattern STORE = Pattern.compile("/biz/(?:store|stores)/([^/]+)/(.+)");
    /** 门店号不进路径（09-API设计 §0.6）后，{@code /biz/store/} 下的这些段是资源名，不是门店号 */
    private static final Set<String> NOT_A_STORE = Set.of("entity");

    /** Recovery routes may be used without a selection. An explicit selection must be verified. */
    public boolean isStoreSelection(String method, String path) {
        return "GET".equals(method) && SELECTION_READS.contains(path);
    }

    public boolean allowsAccountRecovery(
            Route route, String method, String path, String requested, String selected) {
        return route.lane() == Lane.ACCOUNT
                && (isSessionEntry(method, path)
                        || MANAGEMENT_SCOPE_HEADER.stream().anyMatch(r -> r.matches(method, path))
                        || requested == null
                        || requested.isBlank()
                        || !isStoreSelection(method, path) && requested.equals(selected));
    }

    private boolean isSessionEntry(String method, String path) {
        return "POST".equals(method)
                && Set.of(
                                "/biz/auth/login",
                                "/biz/auth/identities", "/biz/auth/identities/enter",
                                "/biz/auth/staff-login",
                                "/biz/auth/otp/send",
                                "/biz/auth/email-otp/send",
                                "/biz/auth/password/reset/otp",
                                "/biz/auth/password/reset",
                                "/biz/auth/logout")
                        .contains(path);
    }

    private static boolean channelAccountClaim(String method,String path) {
        String root="/biz/pay/v2/channel-account-claims",id="[A-Za-z0-9_-]{1,64}";
        if(method.equals("GET"))return path.matches(root+"(?:/by-request/"+id+"|/"+id+"(?:/commands/"+id+"|/files(?:/[a-f0-9]{32})?)?)?");
        return method.equals("POST")&&(path.equals(root)||path.matches(root+"/"+id+"/(?:files|submit)"));
    }

    public Route match(String method, String path) {
        if (isStoreSelection(method, path)
                || ACCOUNT.contains(method + " " + path)
                || method.equals("GET")
                        && path.matches("/biz/business-types/[A-Za-z0-9_.:-]{1,32}/(?:plans|feature-matrix)"))
            return new Route(Lane.ACCOUNT, null, null, null);
        if (method.equals("GET") && (path.matches("/biz/merchant/store-openings/" + ID)
                || path.matches("/biz/entities/create-results/" + ID)
                || path.equals("/biz/merchant/store-opening") || path.equals("/biz/entity/create-result")
                || path.equals("/biz/entity")))
            return new Route(Lane.ACCOUNT, null, null, null);
        // Every BizEntityProfileController route; a missing one falls through to DENY (403) for commerce stores.
        if ((method.equals("GET") && path.matches("/biz/entities/"+ID+"/(?:profile-template|profile-draft|commands/"+ID+"|files/"+ID+"/preview)"))
                || (method.equals("POST") && path.matches("/biz/entities/"+ID+"/(?:profile-draft|review-submissions|files|revisions|channel-requests|contact|revision-discards|recognitions)"))
                || (method.equals("GET") && path.matches("/biz/entity/(?:profile-template|profile-draft|command|file/preview)"))
                || (method.equals("POST") && path.matches("/biz/entity/(?:profile-draft|review-submissions|files|revisions|channel-requests|contact|revision-discards)")))
            return new Route(Lane.ACCOUNT, null, null, null);
        // Settings is a selected-store namespace, not a path containing a store ID.
        if (method.equals("GET") && path.equals("/biz/store/settings")
                || method.equals("POST") && Set.of("/biz/store/settings/basic", "/biz/store/settings/hours",
                    "/biz/store/settings/contact").contains(path))
            return new Route(Lane.BOOTSTRAP, null, null, null);
        for (HostRoute management : MANAGEMENT_ACCOUNT) {
            if (management.matches(method, path))
                return new Route(Lane.ACCOUNT, null, null, null);
        }
        var foundation = channelAccountClaim(method,path) ? "biz:finance" :
                switch (method + " " + path) {
                    case "POST /biz/store/create" -> "biz:store:admin";
                    case "GET /biz/merchant/payment",
                                    "POST /biz/merchant/payment",
                                    "GET /biz/merchant/pay-channel",
                                    // 申请支付服务与查状态：控制器要主体级收款目标（FoundationTarget），只有 foundation 通道会绑定它
                                    "GET /biz/merchant/pay-service",
                                    "POST /biz/merchant/onboarding",
                                    "POST /biz/merchant/pay-service/apply" ->
                            "biz:finance";
                    case "GET /biz/qualifications",
                                    "POST /biz/qualifications/save",
                                    "POST /biz/qualifications/recognize" ->
                            "biz:store";
                    case "POST /biz/merchant/apply",
                                    "POST /biz/merchant/agreement/accept",
                                    "POST /biz/upload/image" ->
                            "";
                    default -> null;
                };
        if (foundation != null)
            return new Route(
                    Lane.BOOTSTRAP,
                    null,
                    null,
                    foundation.isEmpty() ? null : foundation,
                    false,
                    true);
        if (method.equals("POST") && path.matches("/biz/merchant/payment/store/" + ID))
            return new Route(
                    Lane.BOOTSTRAP,
                    path.substring(path.lastIndexOf('/') + 1),
                    null,
                    "biz:finance",
                    false,
                    true);
        if (method.equals("POST") && path.matches("/biz/merchant/payment/" + ID + "/refresh"))
            return new Route(Lane.BOOTSTRAP, null, null, "biz:finance", false, true);
        if (method.equals("GET") && path.matches("/biz/order/" + ID + "/trace"))
            return new Route(Lane.BOOTSTRAP, null, null, "biz:order:view");
        if (method.equals("POST") && path.matches("/biz/order/" + ID + "/delivered"))
            return new Route(Lane.BOOTSTRAP, null, null, "biz:ship");
        if (method.equals("GET")
                        && Set.of("/biz/message", "/biz/message/unread-count").contains(path)
                || method.equals("POST")
                        && (path.equals("/biz/message/read-all")
                                || path.matches("/biz/message/" + ID + "/read")))
            return new Route(Lane.BOOTSTRAP, null, null, null);
        // 门店号不进路径（09-API设计 §0.6）：门店取所选门店（X-Store-No），与原来 /{门店}/pay-setting、/{门店}/context 同一判法
        if (Set.of("GET", "PUT").contains(method) && path.equals("/biz/store/pay-setting"))
            return new Route(Lane.END_PROTECTED, null, BIZ, method.equals("PUT") ? "biz:store:admin" : "biz:store");
        // 上面那个 PUT 的 POST 写法（TDD-零售接口方法合规），同一判法
        if (method.equals("POST") && path.equals("/biz/store/pay-setting/update"))
            return new Route(Lane.END_PROTECTED, null, BIZ, "biz:store:admin");
        if (method.equals("GET") && path.equals("/biz/store/context"))
            return new Route(Lane.BOOTSTRAP, null, null, null, false, true);
        for (HostRoute h : hostRoutes) {
            if (h.matches(method, path)) {
                var inPath = STORE.matcher(path);
                boolean storeInPath = h.storeInPath() && inPath.matches() && !NOT_A_STORE.contains(inPath.group(1));
                return new Route(Lane.BOOTSTRAP, storeInPath ? inPath.group(1) : null, null, null, false);
            }
        }
        var m = STORE.matcher(path);
        if (!m.matches())
            return new Route(Lane.DENY, null, null, null, path.startsWith("/biz/stores/"));
        String store = m.group(1), tail = m.group(2);
        if (path.startsWith("/biz/stores/")) {
            if (tail.startsWith("mall/")) {
                if (!store.matches(ID)) return new Route(Lane.DENY, store, null, null, true);
                String mallId = "[A-Za-z0-9_.:-]{1,64}";
                boolean read = method.equals("GET") && (tail.equals("mall/orders")
                        || tail.matches("mall/orders/" + mallId + "(?:/payments)?"));
                boolean write = method.equals("POST") && (Set.of("mall/quotes", "mall/upgrade-quotes", "mall/orders").contains(tail)
                        || tail.matches("mall/orders/" + mallId + "/(?:cancel|payments|payments/refresh|refund-previews|refunds)"));
                // Offline (bank transfer) purchase: same procurement duty, exact routes only.
                read = read || method.equals("GET")
                        && tail.matches("mall/offline/orders/" + mallId + "/(?:instructions|claims|evidence/url)");
                write = write || method.equals("POST") && (Set.of("mall/offline/quotes", "mall/offline/upgrade-quotes").contains(tail)
                        || tail.matches("mall/offline/orders/" + mallId + "/(?:instructions|evidence|evidence/content|claims)"));
                if (read || write) return new Route(Lane.BOOTSTRAP, store, null, PROCUREMENT_DUTY, true);
                if (method.equals("GET") && Set.of("mall/categories", "mall/products").contains(tail))
                    return new Route(Lane.BOOTSTRAP, store, null, null, true);
                return new Route(Lane.DENY, store, null, null, true);
            }
            if (method.equals("GET")
                    && store.matches(ID)
                    && Set.of("context", "subscription", "entitlements", "features").contains(tail))
                return new Route(Lane.BOOTSTRAP, store, null, null, false, true);
            if (method.equals("GET") && tail.equals("pos/access"))
                return new Route(Lane.END_PROTECTED, store, POS, "biz:receive", true);
            if (method.equals("GET")
                            && Set.of("end-access", "mall/categories", "mall/products")
                                    .contains(tail)
                    || method.equals("POST") && tail.equals("end-sessions"))
                return new Route(Lane.BOOTSTRAP, store, null, null, true);
            // Preserve actual legacy store handlers. A new or unregistered plural route
            // stays closed even when MVC accepts a broader verb (e.g. HEAD for GET).
            if (Set.of("GET", "HEAD").contains(method) && tail.matches("fulfillment/[^/]+/impact"))
                return new Route(Lane.LEGACY_PREVIEW, store, null, null);
            boolean legacy =
                    tail.equals("appointment-slots") && Set.of("GET", "HEAD", "POST").contains(method);
            return new Route(Lane.DENY, store, null, null, !legacy);
        }
        return new Route(Lane.DENY, store, null, null);
    }

    public static Optional<String> entitlementForEnd(String end) {
        return switch (end) {
            case "BIZ_APP" -> Optional.of(BIZ);
            case "APP_POS" -> Optional.of(POS);
            case RETAIL -> Optional.of(RETAIL);
            case null, default -> Optional.empty();
        };
    }

    /** Used by the host method-security expression. Unknown ends have no usable duty. */
    public String entryDuty(String end) {
        return entitlementForEnd(end).map(CommerceRoutePolicy::entryPermission).orElse("");
    }

    public static String endCode(String entitlement) {
        return switch (entitlement) {
            case BIZ -> "BIZ_APP";
            case POS -> "APP_POS";
            case RETAIL -> RETAIL;
            default -> throw new AccessDenied(AccessStatus.FORBIDDEN);
        };
    }

    public static String entryPermission(String entitlement) {
        return switch (entitlement) {
            case BIZ -> "biz:store";
            case POS -> "biz:receive";
            case RETAIL -> "biz:stock";
            default -> throw new AccessDenied(AccessStatus.FORBIDDEN);
        };
    }
}
