package ai.neargo.shop.promotion.config;

import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** These opt-ins apply to the new unified activity workflows and do not switch existing marketing owners. */
@Getter
@Component
@ConfigurationProperties(prefix = "shop.promotion")
public class PromotionFeatureProperties {
    private final Presets presets = new Presets();
    private final Toggle activity = new Toggle();
    private final DraftScope draftScope = new DraftScope();

    @Getter
    @Setter
    public static class DraftScope {
        private String tenantNo;
        private String entityNo;
        private String storeNo;
        private String templateCode;
        private String currency;
    }

    /** 预置的总开关和开放的编号；预置随包发布，默认一条都不开放 */
    @Getter
    @Setter
    public static class Presets extends Toggle {
        private Set<String> enabledCodes = Set.of();
    }

    /** A missing property is deliberately closed, including in embedded development deployments. */
    @Getter
    @Setter
    public static class Toggle {
        private boolean enabled;
    }
}
