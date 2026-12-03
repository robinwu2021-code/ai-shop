package ai.neargo.shop.inventory.config;

import org.springframework.core.env.PropertyResolver;

/**
 * 商城对进销存的三种形态（TDD-进销存独立服务与多业态 §2.24）。只由两个配置决定，不读库。
 *
 * <ul>
 *   <li>{@link #EMBEDDED}：{@code shop.inventory.enabled=true}，按 {@code inv_owner.write_authority} 逐商家路由；</li>
 *   <li>{@link #REMOTE}：没开内嵌、配了 {@code shop.inventory.service.base-url}，所有商家都经独立服务；</li>
 *   <li>{@link #OFF}：两者都没有，没有任何进销存入口。</li>
 * </ul>
 */
public enum InventoryDeployment {
    EMBEDDED, REMOTE, OFF;

    public static final String ENABLED = "shop.inventory.enabled";
    public static final String BASE_URL = "shop.inventory.service.base-url";

    public static InventoryDeployment of(PropertyResolver env) {
        if (env.getProperty(ENABLED, Boolean.class, false)) {
            return EMBEDDED;
        }
        String url = env.getProperty(BASE_URL);
        return url != null && !url.isBlank() ? REMOTE : OFF;
    }
}
