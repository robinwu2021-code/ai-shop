package ai.neargo.shop.common;

import java.util.ArrayList;
import java.util.List;
import org.springframework.util.ClassUtils;

/** 用自动配置类识别随包发布的业务构件。宿主和共享基础设施无需依赖可选实现。 */
public final class BusinessModules {
    public static final String FOOD_WEB = "ai.neargo.shop.food.config.FoodWebAutoConfiguration";
    public static final String FOOD_CORE = "ai.neargo.shop.food.config.FoodAutoConfiguration";
    public static final String BEAUTY_WEB = "ai.neargo.shop.beauty.config.BeautyWebAutoConfiguration";
    public static final String BEAUTY_CORE = "ai.neargo.shop.beauty.config.BeautyAutoConfiguration";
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

    /** 顾客端只需要行业入口。 */
    public static List<String> customer() {
        return PACKAGED.stream().filter(code -> code.equals("food") || code.equals("beauty")).toList();
    }

    /** 裁剪专属权限，共享的零售权限和采购商城权限保持原有语义。 */
    public static boolean supports(String permission) {
        if (permission.startsWith("system:commerce:")) return PACKAGED.contains("sales-channel");
        if (permission.equals("biz:booking") || permission.startsWith("biz:booking:")
                || permission.equals("biz:service") || permission.startsWith("biz:service:")) {
            return PACKAGED.contains("beauty");
        }
        return true;
    }

    /** 独立服务也使用此判断，不能用宿主是否有 Web 入口推断本地是否写库。 */
    public static boolean hasIndustryWriter() {
        return present(FOOD_CORE) || present(BEAUTY_CORE);
    }

    public static boolean present(String className) {
        return ClassUtils.isPresent(className, BusinessModules.class.getClassLoader());
    }
}
