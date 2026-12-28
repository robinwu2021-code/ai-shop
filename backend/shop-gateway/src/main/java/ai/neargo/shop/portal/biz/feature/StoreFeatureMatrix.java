package ai.neargo.shop.portal.biz.feature;

import ai.neargo.shop.common.BusinessModules;
import ai.neargo.commerce.api.access.AccessDecision;
import ai.neargo.commerce.api.access.AccessStatus;
import ai.neargo.commerce.api.common.CommerceModel;
import ai.neargo.commerce.api.common.PlanTier;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCard;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCatalog;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.Right;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.Source;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.StoreContext;
import ai.neargo.shop.auth.BizPerms;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 功能矩阵的计算（TDD-B端门店功能矩阵与方案准入）。纯函数：取数在控制器，这里只算。
 *
 * <p>只计算当前包内的功能。一个功能对当前用户的状态按顺序判，第一条不满足的就是它的状态：
 * <ol>
 *   <li>经营类型的方案是否提供该权益，或门店是否有生效的独立授权</li>
 *   <li>门店该权益码的商业状态（旧模型门店跳过）</li>
 *   <li>当前用户有没有任一使用权限码</li>
 *   <li>要收款前置的，门店收款是否已开通</li>
 * </ol>
 * 先商业后角色，与端准入（{@code EndAccessFacade}）的先后一致；下一步动作沿用 {@link AccessDecision#nextActionFor}。
 */
public final class StoreFeatureMatrix {

    /** 收款开通状态；{@code UNKNOWN} = 读失败，不能当成未开通 */
    public enum PayActivation { ACTIVE, NOT_ACTIVE, UNKNOWN }

    /** 预置角色，按「店主 → 店长 → 一线」排 */
    static final List<String> ROLES = List.of(BizPerms.OWNER, BizPerms.MANAGER, BizPerms.CLERK, BizPerms.PICKER,
            BizPerms.COURIER, BizPerms.CS);

    public record TierCard(PlanTier tier, String planNo, String displayName,
                           String saleStatus, boolean purchaseAvailable) {}

    /**
     * @param tiers 各档是否包含，键为档位名
     * @param roles 预置角色 → {@code NONE} / {@code USE} / {@code MANAGE}
     */
    public record MatrixFeature(String featureCode, String group, String entitlementCode,
                                boolean requiresPayActivation, PlanTier minTier, Map<String, Boolean> tiers,
                                List<String> usePerms, List<String> managePerms, Map<String, String> roles) {}

    public record Matrix(String businessTypeCode, Long catalogVersion, String status, List<TierCard> tiers,
                         List<String> roles, List<MatrixFeature> features) {}

    /**
     * @param requiredTier   已发布方案里包含该权益码的最低档；旧模型门店为 null
     * @param effectiveUntil 该权益码当前连续有效期的结束（毫秒）；null = 长期或未生效
     */
    public record FeatureState(String featureCode, String group, String entitlementCode, String status,
                               String nextAction, PlanTier requiredTier, Long effectiveUntil, boolean canUse,
                               boolean canManage) {}

    public record StoreFeatures(String storeNo, String businessTypeCode, CommerceModel commerceModel,
                                String currentTier, Long entitlementVersion, long serverNow, Long nextBoundaryAt,
                                PayActivation payActivation, List<FeatureState> features,
                                Map<String, String> actions, List<String> businessModules) {}

    public static final StoreFeatureMatrix PACKAGED = new StoreFeatureMatrix(BusinessModules.packaged());

    private final List<String> modules;
    private final List<StoreFeature> available;

    StoreFeatureMatrix(List<String> modules) {
        this.modules = List.copyOf(modules);
        available = Arrays.stream(StoreFeature.values()).filter(feature -> switch (feature.group()) {
            case FNB -> modules.contains("food");
            case SERVICE -> modules.contains("beauty");
            default -> true;
        }).toList();
    }

    // ------------------------------------------------------------------ 经营类型的矩阵

    public Matrix forBusinessType(PlanCatalog catalog) {
        var plans = sortedPlans(catalog);
        var tiers = plans.stream()
                .map(p -> new TierCard(p.tier(), p.planNo(), p.displayName(), p.saleStatus(), p.purchaseAvailable()))
                .toList();
        Map<String, Set<String>> rolePerms = ROLES.stream()
                .collect(Collectors.toMap(Function.identity(), r -> BizPerms.of(Set.of(r))));
        var features = offered(plans).stream()
                .map(f -> {
                    Map<String, Boolean> inTier = new LinkedHashMap<>();
                    plans.forEach(p -> inTier.put(p.tier().name(), p.entitlementCodes().contains(f.entitlementCode())));
                    Map<String, String> roles = new LinkedHashMap<>();
                    ROLES.forEach(r -> roles.put(r, roleLevel(f, rolePerms.get(r))));
                    return new MatrixFeature(f.code(), f.group().name(), f.entitlementCode(),
                            f.requiresPayActivation(), minTier(plans, f).orElse(null), inTier, f.usePerms(),
                            f.managePerms(), roles);
                })
                .toList();
        return new Matrix(catalog.businessTypeCode(), catalog.catalogVersion(), catalog.status(), tiers, ROLES,
                features);
    }

    private static String roleLevel(StoreFeature f, Set<String> perms) {
        if (f.canManage(perms)) return "MANAGE";
        return f.canUse(perms) ? "USE" : "NONE";
    }

    // ------------------------------------------------------------------ 当前用户在当前门店

    /**
     * @param catalog 门店经营类型的已发布方案；取不到时传 null（此时不按行业过滤，只按门店已有的权益码）
     * @param perms   当前用户在当前门店的有效权限码（{@code BizContext#effectivePerms}）
     */
    public StoreFeatures forStore(StoreContext store, PlanCatalog catalog, Set<String> perms,
                                         PayActivation pay) {
        boolean legacy = store.commerceModel() != CommerceModel.STORE_V1;
        var plans = sortedPlans(catalog);
        Map<String, Right> rights = store.entitlements() == null ? Map.of()
                : store.entitlements().items().stream()
                        .collect(Collectors.toMap(Right::entitlementCode, Function.identity(), (a, b) -> a));
        var offered = offered(plans);
        var features = available.stream()
                .filter(f -> {
                    boolean inCatalog = catalog == null || offered.contains(f);
                    if (legacy) return inCatalog;
                    var right = rights.get(f.entitlementCode());
                    return right != null && (inCatalog || commercialStatus(right.commercialStatus()) == AccessStatus.ALLOWED);
                })
                .map(f -> state(f, legacy ? null : rights.get(f.entitlementCode()),
                        legacy ? null : minTier(plans, f).orElse(null), store.canProcure(), perms, pay))
                .toList();
        return new StoreFeatures(store.storeNo(), store.businessTypeCode(), store.commerceModel(),
                legacy ? null : currentTier(store), store.entitlementVersion(), store.serverNow(),
                store.nextBoundaryAt(), pay, features, actionStates(perms, features), modules);
    }

    private static Map<String, String> actionStates(Set<String> perms, List<FeatureState> features) {
        var inventory = features.stream().filter(f -> "INVENTORY".equals(f.featureCode()))
                .findFirst().map(FeatureState::status).orElse("NEED_PLAN");
        return Map.of(
                "order.refund.cash", permissionState(perms, BizPerms.PAY_OFFLINE_MANAGE),
                "order.refund.channel", permissionState(perms, BizPerms.PAY_REFUND),
                "invoice.read", permissionState(perms, BizPerms.INVOICE_READ),
                "invoice.issue", permissionState(perms, BizPerms.INVOICE_ISSUE),
                "invoice.void", permissionState(perms, BizPerms.INVOICE_VOID),
                "invoice.pdf", permissionState(perms, BizPerms.INVOICE_READ, BizPerms.PRINT_EXPORT),
                "invoice.reprint", permissionState(perms, BizPerms.INVOICE_READ, BizPerms.PRINT_REPRINT),
                "inventory.adjust", inventory,
                "staff.manage", permissionState(perms, BizPerms.STORE_ADMIN));
    }

    // These values describe store-wide permission. The action endpoint still checks the target record.
    private static String permissionState(Set<String> perms, String... required) {
        return perms != null && (perms.contains("*") || Arrays.stream(required).allMatch(perms::contains))
                ? "AVAILABLE" : "NO_PERMISSION";
    }

    private static FeatureState state(StoreFeature f, Right right, PlanTier requiredTier, boolean canProcure,
                                      Set<String> perms, PayActivation pay) {
        Long until = right == null || right.current() == null ? null : right.current().endsAt();
        String status;
        String next;
        AccessStatus commercial = right == null ? AccessStatus.ALLOWED : commercialStatus(right.commercialStatus());
        if (commercial != AccessStatus.ALLOWED) {
            status = switch (commercial) {
                case NOT_PURCHASED -> "NEED_PLAN";
                case EXPIRED -> "PLAN_EXPIRED";
                case NOT_STARTED, REVOKED, STORE_DISABLED, FORBIDDEN -> commercial.name();
                default -> "CHECK_UNAVAILABLE";
            };
            next = AccessDecision.nextActionFor(commercial, canProcure);
        } else if (!f.canUse(perms)) {
            status = "NO_PERMISSION";
            next = "CONTACT_OWNER";
        } else if (f.requiresPayActivation() && pay != PayActivation.ACTIVE) {
            if (pay == PayActivation.UNKNOWN) {
                status = "CHECK_UNAVAILABLE";
                next = "RETRY_CHECK";
            } else {
                status = "NEED_PAY_ACTIVATION";
                next = StoreFeature.PAY_ACTIVATION.canUse(perms) ? "APPLY_PAYMENT" : "CONTACT_OWNER";
            }
        } else {
            status = "AVAILABLE";
            next = "ENTER";
        }
        boolean canUse = "AVAILABLE".equals(status);
        return new FeatureState(f.code(), f.group().name(), f.entitlementCode(), status, next, requiredTier, until,
                canUse, canUse && f.canManage(perms));
    }

    /** {@code Right.commercialStatus}：ACTIVE 或 {@link AccessStatus} 的名字；认不出的按「检查不可用」 */
    private static AccessStatus commercialStatus(String s) {
        if ("ACTIVE".equals(s)) return AccessStatus.ALLOWED;
        try {
            return s == null ? AccessStatus.CHECK_UNAVAILABLE : AccessStatus.valueOf(s);
        } catch (IllegalArgumentException e) {
            return AccessStatus.CHECK_UNAVAILABLE;
        }
    }

    private static String currentTier(StoreContext store) {
        var sub = store.subscription();
        if (sub == null) return null;
        if (sub.currentPlan() != null) return sub.currentPlan().tier();
        Source free = sub.free();
        return free == null ? null : PlanTier.FREE.name();
    }

    // ------------------------------------------------------------------ 共用

    private static List<PlanCard> sortedPlans(PlanCatalog catalog) {
        if (catalog == null || catalog.plans() == null) return List.of();
        return catalog.plans().stream().sorted(Comparator.comparing(PlanCard::tier)).toList();
    }

    private List<StoreFeature> offered(List<PlanCard> plans) {
        Set<String> codes = plans.stream().flatMap(p -> p.entitlementCodes().stream()).collect(Collectors.toSet());
        return available.stream().filter(f -> codes.contains(f.entitlementCode())).toList();
    }

    private static Optional<PlanTier> minTier(List<PlanCard> plans, StoreFeature f) {
        return plans.stream().filter(p -> p.entitlementCodes().contains(f.entitlementCode()))
                .map(PlanCard::tier).findFirst();
    }
}
