package ai.neargo.shop.beauty.config;

import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Deployment is an explicit operator decision; enabling beauty must never silently choose a write owner. */
@ConfigurationProperties(prefix = "shop.beauty")
public record BeautyProperties(boolean enabled, Deployment deployment, @DefaultValue Migration migration) {
    public BeautyProperties {
        if (enabled) {
            Objects.requireNonNull(deployment, "shop.beauty.deployment is required when beauty is enabled");
        }
        Objects.requireNonNull(migration, "shop.beauty.migration is required");
    }

    public enum Deployment {
        EMBEDDED,
        STANDALONE
    }

    /** 美业 Flyway（{@code db/industry/beauty}，历史表 {@code bty_flyway_history}）：只有受控发布单元选 migrate。 */
    public record Migration(@DefaultValue("validate") MigrationMode mode) {
        public Migration {
            Objects.requireNonNull(mode, "shop.beauty.migration.mode is required");
        }
    }

    public enum MigrationMode {
        /** 默认：只核对，不改库。 */
        VALIDATE,
        /** 执行美业迁移；已有未登记的美业表时以 baseline 1 接管。行业库应用账号无 DDL 权限，须用有权限的账号执行。 */
        MIGRATE
    }
}
