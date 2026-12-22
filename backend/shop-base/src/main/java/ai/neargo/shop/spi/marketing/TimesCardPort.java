package ai.neargo.shop.spi.marketing;

import java.util.List;

/**
 * 次卡的查、扣、退，零售与各行业共用这一个入口。店员扫码核销走 {@code /biz/coupon-redeem}，底下是同一个方法。
 *
 * <p>时间一律毫秒。
 */
public interface TimesCardPort {

    /** 来源：零售订单。订单取消或整单退款时随券一起自动退回，不用另外调 {@link #giveBack} */
    String SOURCE_ORDER = "ORDER";
    /** 来源：行业的服务单。取消时由行业调 {@link #giveBack} */
    String SOURCE_SERVICE = "SERVICE";

    /**
     * 这个人在这家店用得了的次卡，快到期的在前。
     *
     * @param goodsNo 要用在哪个商品；空 = 不按商品筛
     */
    List<Card> cards(String entityNo, String storeNo, String userNo, String goodsNo);

    /** 扣次。同一张卡、同一个请求键只扣一次，重复调用返回第一次的结果 */
    Used consume(Use command);

    /** 业务单取消后退回它扣过的次数；重复调用只退一次。没扣过返回 false */
    boolean giveBack(String entityNo, String sourceType, String sourceNo);

    /** @param goodsNos 只能用在这几个商品上；空 = 不限 */
    record Card(String cardNo, String title, int totalUnits, int remainingUnits, long expireAt, List<String> goodsNos) {
        public Card {
            goodsNos = List.copyOf(goodsNos);
        }
    }

    /**
     * @param requestKey 必填。建议用「服务单号 + 行号」
     * @param sourceType {@link #SOURCE_ORDER} / {@link #SOURCE_SERVICE}
     */
    record Use(String entityNo, String storeNo, String operatorNo, String cardNo, int units, String goodsNo,
               String requestKey, String sourceType, String sourceNo) {
        public Use {
            if (units < 1 || requestKey == null || requestKey.isBlank() || sourceNo == null || sourceNo.isBlank()) {
                throw new IllegalArgumentException("invalid times card use");
            }
        }
    }

    record Used(String usageNo, int remainingUnits, boolean repeated) {
    }
}
