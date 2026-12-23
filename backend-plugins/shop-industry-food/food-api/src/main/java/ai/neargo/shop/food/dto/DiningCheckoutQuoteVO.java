package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 一桌或一批后付外带结帐前的试算（TDD-餐饮结帐折扣抹零与会员券 §3），与结帐同一段算价。{@code goodsMinor + feeMinor - discountMinor = dueMinor}。
 *
 * @param checkNo       整桌的帐单号；外带没有
 * @param batchNo       外带的批次号；整桌不带
 * @param goodsMinor    菜钱，优惠前
 * @param feeMinor      服务费等批次级费用
 * @param discountMinor 一共减了多少，含批次原有的差额与台币不到一元的零头
 * @param giftMinor     赠掉的菜值多少，不在 {@code goodsMinor} 里；没赠不带
 * @param discounts     选了会员、活动或券时零售算出来的各项；没选是空列表
 */
public record DiningCheckoutQuoteVO(String checkNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String batchNo, String currency, long goodsMinor, long feeMinor,
        long discountMinor, long dueMinor, List<Discount> discounts,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long giftMinor) {
    /** 整桌的 */
    public DiningCheckoutQuoteVO(String checkNo, String currency, long goodsMinor, long feeMinor, long discountMinor,
            long dueMinor, List<Discount> discounts) {
        this(checkNo, null, currency, goodsMinor, feeMinor, discountMinor, dueMinor, discounts, null);
    }
}
