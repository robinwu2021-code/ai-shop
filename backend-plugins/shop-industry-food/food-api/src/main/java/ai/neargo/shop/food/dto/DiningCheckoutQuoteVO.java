package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import java.util.List;

/**
 * 一桌结帐前的试算（TDD-餐饮结帐折扣抹零与会员券 §3），与结帐同一段算价。{@code goodsMinor + feeMinor - discountMinor = dueMinor}。
 *
 * @param goodsMinor    菜钱，优惠前
 * @param feeMinor      服务费等批次级费用
 * @param discountMinor 一共减了多少，含批次原有的差额与台币不到一元的零头
 * @param discounts     选了会员、活动或券时零售算出来的各项；没选是空列表
 */
public record DiningCheckoutQuoteVO(String checkNo, String currency, long goodsMinor, long feeMinor,
        long discountMinor, long dueMinor, List<Discount> discounts) {
}
