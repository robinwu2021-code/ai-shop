package ai.neargo.shop.promotion.config;

import java.util.List;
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
    private final CouponExpiryReminder couponExpiryReminder = new CouponExpiryReminder();
    /** 商家能不能报名平台活动；平台出的那份接进结算单之前不开放 */
    private final Toggle platformEnrollment = new Toggle();
    /** 要不要把平台补贴明细送给支付服务；关着时明细照记，钱不动 */
    private final Toggle platformSubsidySettlement = new Toggle();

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

    /** 券到期前提醒会员。顾客侧还没有消息页，默认关闭；{@code daysBefore} 是提前几天，可配多档 */
    @Getter
    @Setter
    public static class CouponExpiryReminder extends Toggle {
        private List<Integer> daysBefore = List.of(3);
    }

    /** A missing property is deliberately closed, including in embedded development deployments. */
    @Getter
    @Setter
    public static class Toggle {
        private boolean enabled;
    }
}
