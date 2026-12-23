package ai.neargo.shop.food.config;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.lang.reflect.Proxy;

import org.springframework.core.env.Environment;

/**
 * 还没有建表稿的餐饮功能，默认都不打开（TDD-餐饮点餐表换行业库 §6）：表留在主库，打开开关前要先建表。
 * 没打开时不查那些表，接口照常存在、调用回「本形态不可用」，不影响启动与下单。
 */
public record FoodFeatures(
        boolean businessClose,
        boolean serviceForms,
        boolean fees,
        boolean delivery,
        boolean reservationPreorders,
        boolean operationCases,
        boolean queueNotices,
        boolean offlineDrafts,
        boolean serviceEntitlements,
        boolean channel) {

    /** 单库与测试：功能全开。 */
    public static final FoodFeatures ALL =
            new FoodFeatures(true, true, true, true, true, true, true, true, true, true);

    public static FoodFeatures of(Environment environment) {
        return new FoodFeatures(
                on(environment, "business-close"),
                on(environment, "service-forms"),
                on(environment, "fees"),
                on(environment, "delivery"),
                on(environment, "reservation-preorders"),
                on(environment, "operation-cases"),
                on(environment, "queue-notices"),
                on(environment, "offline-drafts"),
                on(environment, "service-entitlements"),
                on(environment, "channel"));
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
