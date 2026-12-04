package ai.neargo.shop.inventory.config;

import org.springframework.core.env.PropertyResolver;

/**
 * 商城对进销存的两种形态（TDD-进销存独立服务与多业态 §2.36）。只由配置决定，不读库。
 *
 * <ul>
 *   <li>{@link #SERVICE}：配了 {@code shop.inventory.service.base-url}，所有商家都经独立服务；</li>
 *   <li>{@link #OFF}：没配，没有任何进销存入口。</li>
 * </ul>
 * 内嵌形态（{@code shop.inventory.enabled=true}）已退役，配了启动即报错（{@code InventoryDeploymentGuard}）。
 */
public enum InventoryDeployment {
    SERVICE, OFF;

    /** 已退役的内嵌开关：只用来在启动时认出旧配置 */
    public static final String RETIRED_ENABLED = "shop.inventory.enabled";
    public static final String BASE_URL = "shop.inventory.service.base-url";

    public static InventoryDeployment of(PropertyResolver env) {
        String url = env.getProperty(BASE_URL);
        return url != null && !url.isBlank() ? SERVICE : OFF;
    }
}
