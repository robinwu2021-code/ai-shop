package ai.neargo.shop.inventory.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * 把形态折成一个布尔属性 {@value #KEY}（配了库存服务为 {@code true}），给只认「属性名 = true」的地方用：
 * 菜单 {@code sys_function_point.gated_by}（TDD-进销存独立服务与多业态 §2.24、§2.36）。
 */
public class InventoryConsoleSwitch implements EnvironmentPostProcessor, Ordered {

    public static final String KEY = "shop.inventory.console";
    static final String SOURCE = "inventoryConsoleSwitch";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        if (env.containsProperty(KEY)) {
            return;
        }
        boolean on = InventoryDeployment.of(env) == InventoryDeployment.SERVICE;
        env.getPropertySources().addLast(new MapPropertySource(SOURCE, Map.of(KEY, Boolean.toString(on))));
    }

    /** 排在配置文件与环境变量都读进来之后 */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
