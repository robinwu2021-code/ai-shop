package ai.neargo.shop.invbridge;

import ai.neargo.shop.inventory.config.InventoryDeployment;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 启动期校验（TDD-进销存独立服务与多业态 §2.24 AC-52、§2.30 AC-79、§2.36 AC-36.2）：进销存配置自相矛盾或用了已退役的写法，明确报错。
 *
 * <ul>
 *   <li>{@code shop.inventory.enabled=true}：内嵌形态已退役，商城只经库存服务。不报错的话旧配置会悄悄变成「没有进销存」；</li>
 *   <li>{@code stock-authority=DUAL}：双写随内嵌退役；</li>
 *   <li>{@code stock-authority=INVENTORY} 却没配库存服务地址：线上下单无处扣库存。</li>
 * </ul>
 */
@Component
public class InventoryDeploymentGuard {

    static final String AUTHORITY = "shop.inventory.stock-authority";

    public InventoryDeploymentGuard(Environment env) {
        check(env);
    }

    static void check(Environment env) {
        if (env.getProperty(InventoryDeployment.RETIRED_ENABLED, Boolean.class, false)) {
            throw new IllegalStateException(InventoryDeployment.RETIRED_ENABLED + "=true 已退役：商城不再内嵌进销存，"
                    + "请去掉它并配 " + InventoryDeployment.BASE_URL + "（库存服务地址）");
        }
        String authority = env.getProperty(AUTHORITY, "PLATFORM");
        if ("DUAL".equalsIgnoreCase(authority)) {
            throw new IllegalStateException(AUTHORITY + "=DUAL 已退役（双写随内嵌形态下线）：请改为 PLATFORM 或 INVENTORY");
        }
        if ("INVENTORY".equalsIgnoreCase(authority) && InventoryDeployment.of(env) == InventoryDeployment.OFF) {
            throw new IllegalStateException(AUTHORITY + "=INVENTORY 需要库存服务：请配 " + InventoryDeployment.BASE_URL
                    + "，或改回 PLATFORM");
        }
    }
}
