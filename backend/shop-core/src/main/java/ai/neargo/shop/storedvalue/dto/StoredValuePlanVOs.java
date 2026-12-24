package ai.neargo.shop.storedvalue.dto;

import java.util.List;

/** 储值方案的出参。金额是最小货币单位，时间是毫秒时间戳。 */
public final class StoredValuePlanVOs {

    private StoredValuePlanVOs() {
    }

    /** @param status {@code ACTIVE} 可办理，{@code DISABLED} 已停用 */
    public record PlanVO(String planNo, String title, long principalMinor, long bonusMinor, String currency,
                         String status, Long createdAt) {
    }

    /**
     * @param rechargeEnabled 本部署开没开充值办理
     * @param paymentEnabled  本部署开没开储值付款
     */
    public record PlanListVO(boolean rechargeEnabled, boolean paymentEnabled, String currency, int currencyScale,
                             List<PlanVO> plans) {
    }
}
