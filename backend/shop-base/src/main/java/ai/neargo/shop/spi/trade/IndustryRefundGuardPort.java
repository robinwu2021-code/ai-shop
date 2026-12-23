package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.ErrorCode;
import java.util.Optional;

/**
 * 店员在订单中心直接退行业单之前，先问行业能不能退：厨房还在做的菜，钱退了厨房不知道。
 * 由行业实现；没有实现的行业照旧直接退。行业自己经 {@link IndustryOrderRefundPort} 发起的退款不问。
 */
public interface IndustryRefundGuardPort {

    /** 管哪个行业的单，与下单时的 {@code caller} 相同，例如 {@code FOOD} */
    String caller();

    /**
     * 只读。空 = 可以退；不能退时给错误码，提示店员去哪里退。
     * 问不到行业侧时抛错，这次退款就不受理，不要当成可以退。
     */
    Optional<ErrorCode> refusal(String entityNo, String storeNo, String storeOrderNo);
}
