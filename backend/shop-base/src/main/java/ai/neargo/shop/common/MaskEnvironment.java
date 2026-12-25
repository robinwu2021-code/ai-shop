package ai.neargo.shop.common;

import java.util.EnumSet;
import java.util.Set;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/** 启动最早期读 {@code shop.privacy.mask.*} 装进 {@link Masks}；不是 true / false 当场失败，留空用默认值。 */
public class MaskEnvironment implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        Set<MaskScope> masked = EnumSet.noneOf(MaskScope.class);
        for (MaskScope scope : MaskScope.values()) {
            if (parse(scope, env.getProperty(scope.property()))) {
                masked.add(scope);
            }
        }
        Masks.install(masked);
    }

    private static boolean parse(MaskScope scope, String value) {
        if (value == null || value.isBlank()) {
            return scope.maskedByDefault();
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(scope.property() + " 只能是 true 或 false：" + value);
        };
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
