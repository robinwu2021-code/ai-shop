package ai.neargo.shop.food.config;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.core.env.Environment;

/**
 * 还没有建表稿的餐饮功能，默认都不打开（TDD-餐饮点餐表换行业库 §6）：表留在主库（日结、预点菜在行业库），打开开关前要先建表。
 * 没打开时不查那些表，接口照常存在、调用回「本形态不可用」，不影响启动与下单。
 *
 * @param fees      堂食后付整桌结帐时算的附加费：服务费、茶位费、低消
 * @param orderFees 逐单算的附加费：先付、外带，以及打包费、锅底
 */
public record FoodFeatures(
        boolean businessClose,
        boolean serviceForms,
        boolean fees,
        boolean orderFees,
        boolean delivery,
        boolean reservationPreorders,
        boolean operationCases,
        boolean queueNotices,
        boolean offlineDrafts,
        boolean serviceEntitlements,
        boolean channel) {

    /** 单库与测试：功能全开。 */
    public static final FoodFeatures ALL =
            new FoodFeatures(true, true, true, true, true, true, true, true, true, true, true);

    public static FoodFeatures of(Environment environment) {
        return new FoodFeatures(
                on(environment, "business-close"),
                on(environment, "service-forms"),
                on(environment, "fees"),
                on(environment, "order-fees"),
                on(environment, "delivery"),
                on(environment, "reservation-preorders"),
                on(environment, "operation-cases"),
                on(environment, "queue-notices"),
                on(environment, "offline-drafts"),
                on(environment, "service-entitlements"),
                on(environment, "channel"));
    }

    /** 收附加费的两种只要开了一种 */
    public boolean anyFees() {
        return fees || orderFees;
    }

    /** 没打开的功能用到的表：启动校验不要求它们。 */
    public Set<String> unusedTables() {
        var tables = new HashSet<String>();
        if (!businessClose) tables.addAll(List.of("fnb_business_day", "fnb_close_run", "fnb_close_balance",
                "fnb_close_exception", "fnb_close_adjustment"));
        if (!serviceForms) tables.addAll(List.of("fnb_service_form", "fnb_service_form_batch",
                "fnb_service_attendee", "fnb_business_organization"));
        if (!anyFees()) tables.add("fnb_fee_source_binding");
        if (!delivery) tables.add("fnb_cart_delivery");
        if (!reservationPreorders) tables.add("fnb_reservation_preorder");
        if (!operationCases) tables.add("fnb_operation_case");
        if (!queueNotices) tables.add("fnb_queue_notice");
        if (!offlineDrafts) tables.addAll(List.of("fnb_offline_signer", "fnb_offline_challenge", "fnb_offline_writer",
                "fnb_offline_draft", "fnb_offline_line", "fnb_offline_audit"));
        if (!serviceEntitlements) tables.addAll(List.of("fnb_service_entitlement", "fnb_service_entitlement_event",
                "fnb_banquet_attendance_confirmation"));
        if (!channel) tables.addAll(List.of("fnb_channel_party", "fnb_channel_order_source",
                "fnb_channel_import_guard"));
        return tables;
    }

    private static boolean on(Environment environment, String name) {
        return environment.getProperty("shop.food." + name + ".enabled", Boolean.class, false);
    }

    /** 没打开的功能的替身：控制器与依赖它的服务照常装配，业务方法一律报本形态不可用。 */
    @SuppressWarnings("unchecked")
    public static <T> T disabled(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "toString" -> "disabled " + type.getSimpleName();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                });
    }
}
