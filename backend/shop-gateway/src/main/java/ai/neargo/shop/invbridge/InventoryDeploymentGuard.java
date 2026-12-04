package ai.neargo.shop.invbridge;

import ai.neargo.shop.inventory.config.InventoryDeployment;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 启动期校验（TDD-进销存独立服务与多业态 §2.24 AC-52、§2.30 AC-79）：库存权威指向进销存，进销存却哪儿都没有，明确报错。
 *
 * <p>以前这一格是「bean 缺依赖、起不来」或「补了开关就静默落到平台库存」两种坏法（见 known-conditional-wiring.txt 旧注释）。
 * {@code INVENTORY} 认两种形态：内嵌（{@code InventoryStockPort}）与远程（{@code RemoteInventoryStockPort}，经服务预留，§2.30）；
 * 关闭形态（没开内嵌、没配服务地址）不认。远程 + {@code PLATFORM} 照旧可用。
 */
@Component
public class InventoryDeploymentGuard {

    static final String AUTHORITY = "shop.inventory.stock-authority";

    public InventoryDeploymentGuard(Environment env) {
        check(env);
    }

    static void check(Environment env) {
        String authority = env.getProperty(AUTHORITY, "PLATFORM");
        InventoryDeployment mode = InventoryDeployment.of(env);
        if ("INVENTORY".equalsIgnoreCase(authority) && mode == InventoryDeployment.OFF) {
            throw new IllegalStateException(AUTHORITY + "=INVENTORY 需要进销存：内嵌（" + InventoryDeployment.ENABLED
                    + "=true）或远程（配 shop.inventory.service.base-url）；当前两样都没有。请改回 PLATFORM");
        }
    }
}
