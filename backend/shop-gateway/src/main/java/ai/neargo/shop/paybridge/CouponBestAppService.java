package ai.neargo.shop.paybridge;

import ai.neargo.shop.marketing.coupon.dto.UserCouponVO;
import java.util.List;

/** 最优券试算。用不了的券也返回并说明原因：「为什么我的券用不了」是券功能最大的客诉来源。 */
public interface CouponBestAppService {

    BestResult best(String user, List<Item> items, List<UserCouponVO> wallet);

    record Item(String goodsNo, String skuNo, int qty) {
    }

    record BestResult(String bestUserCouponNo, long discountMinor,
                      List<UserCouponVO> usable, List<Unusable> unusable) {

        /**
         * @param reason 中文原句，老版本小程序还在读；新端只在没有 {@code code} 时用它
         * @param code   端上据它出文案
         * @param gapMinor 差多少（分），只有 {@link #BELOW_THRESHOLD} 有值
         */
        public record Unusable(String userCouponNo, String reason, String code, Long gapMinor) {

            public static final String BELOW_THRESHOLD = "BELOW_THRESHOLD";
            public static final String EXPIRED = "EXPIRED";
            public static final String NOT_STARTED = "NOT_STARTED";
        }
    }
}
