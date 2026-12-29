package ai.neargo.shop.common;

import java.util.ArrayList;
import java.util.List;
import org.springframework.util.ClassUtils;

/** 用自动配置类识别随包发布的业务构件。宿主和共享基础设施无需依赖可选实现。 */
public final class BusinessModules {
    public static final String FOOD_WEB = "ai.neargo.shop.food.config.FoodWebAutoConfiguration";
    public static final String BEAUTY_WEB = "ai.neargo.shop.beauty.config.BeautyWebAutoConfiguration";
    public static final String CHANNEL_WEB = "ai.neargo.shop.commerce.config.CommerceWebAutoConfiguration";
    public static final String CHANNEL_CORE = "ai.neargo.shop.commerce.config.CommerceCoreAutoConfiguration";

    private static final List<String> PACKAGED = detect();

    private BusinessModules() {}

    private static List<String> detect() {
        List<String> modules = new ArrayList<>();
        if (present(FOOD_WEB)) modules.add("food");
        if (present(BEAUTY_WEB)) modules.add("beauty");
        if (present(CHANNEL_WEB) && present(CHANNEL_CORE)) {
            modules.add("sales-channel");
            if (present("ai.neargo.shop.retail.commerce.config.RetailCommerceAutoConfiguration")) {
                modules.add("retail-commerce");
            }
            if (modules.contains("food")
                    && present("ai.neargo.shop.food.commerce.config.FoodCatalogBindingAutoConfiguration")) {
                modules.add("food-commerce");
            }
        }
        return List.copyOf(modules);
    }

    /** 宿主实际提供的业务入口及桥接，独立服务仅需入口构件。 */
    public static List<String> packaged() {
        return PACKAGED;
    }

    private static boolean present(String className) {
        return ClassUtils.isPresent(className, BusinessModules.class.getClassLoader());
    }
}
