package ai.neargo.shop.inventory.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * 把形态折成一个布尔属性 {@value #KEY}（内嵌或远程为 {@code true}），给只认「属性名 = true」的地方用：
 * 菜单 {@code sys_function_point.gated_by}。远程形态下 {@code shop.inventory.enabled} 为 false，
 * 能经服务转发的运营页（库存查询、流水）改挂这个属性就不会被隐藏；对账、链路健康、开放凭证等缺口仍挂
 * {@code shop.inventory.enabled}（TDD-进销存独立服务与多业态 §2.24）。
 */
public class InventoryConsoleSwitch implements EnvironmentPostProcessor, Ordered {

    public static final String KEY = "shop.inventory.console";
    static final String SOURCE = "inventoryConsoleSwitch";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        if (env.containsProperty(KEY)) {
            return;
        }
        boolean on = InventoryDeployment.of(env) != InventoryDeployment.OFF;
        env.getPropertySources().addLast(new MapPropertySource(SOURCE, Map.of(KEY, Boolean.toString(on))));
    }

    /** 排在配置文件与环境变量都读进来之后 */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
