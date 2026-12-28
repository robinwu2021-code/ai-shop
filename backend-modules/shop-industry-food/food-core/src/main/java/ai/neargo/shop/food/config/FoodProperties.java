package ai.neargo.shop.food.config;

import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 只绑定迁移策略，业务能力由打包的构件决定。 */
@ConfigurationProperties(prefix = "shop.food")
public record FoodProperties(@DefaultValue Migration migration) {
    public record Migration(@DefaultValue("validate") MigrationMode mode) {
        public Migration {
            Objects.requireNonNull(mode, "shop.food.migration.mode is required");
        }
    }

    public enum MigrationMode {
        VALIDATE,
        MIGRATE,
        OFF
    }
}
