package ai.neargo.shop.invbridge;

import ai.neargo.shop.inventory.config.InventoryDeployment;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 启动期校验（TDD-进销存独立服务与多业态 §2.24 AC-52）：库存权威指向进销存，进销存却不在本进程里，明确报错。
 *
 * <p>以前这一格是「bean 缺依赖、起不来」或「补了开关就静默落到平台库存」两种坏法（见 known-conditional-wiring.txt 旧注释）。
 * 远程形态扣库存要先做期初导入，并补一个经服务扣减的 {@code StockPort}，那是后面的事；在那之前只认内嵌。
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
        if ("INVENTORY".equalsIgnoreCase(authority) && mode != InventoryDeployment.EMBEDDED) {
            throw new IllegalStateException(AUTHORITY + "=INVENTORY 需要内嵌进销存（" + InventoryDeployment.ENABLED
                    + "=true）；当前形态 " + mode + "。远程形态扣库存尚未实现（要先做期初导入），请改回 PLATFORM");
        }
    }
}
