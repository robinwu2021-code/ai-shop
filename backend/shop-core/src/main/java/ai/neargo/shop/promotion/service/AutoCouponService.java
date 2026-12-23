package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponSaveCmd;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponVO;
import ai.neargo.shop.promotion.dto.AutoCouponTrigger;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** 自动发券：生日、沉睡唤醒、复购。默认都不开，由商家逐条配。 */
public interface AutoCouponService {

    /** 配过的规则，没配过的不返回 */
    List<AutoCouponVO> list(String entityNo);

    /** 每种规则一条，没有就建，有就整条改 */
    AutoCouponVO save(String entityNo, AutoCouponSaveCmd cmd, String operatorNo);

    /** 给到点的会员发券。同一人同一周期只发一次，重复跑、补跑结果一样 */
    Progress issueDue(Set<AutoCouponTrigger> triggers, Instant now);

    /**
     * @param issued 这一轮发出的张数
     * @param failed 中途出错的规则数，下一轮接着来
     * @param more   到了这一轮的处理上限，还有人没轮到
     */
    record Progress(int issued, int failed, boolean more) {
    }
}
