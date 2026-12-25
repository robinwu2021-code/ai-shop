package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.PageData;
import java.math.BigDecimal;
import java.util.List;

/**
 * member → trade：会员的消费记录，以及一家店有哪些买家。会员域不查订单表，都从这里拿。
 *
 * <p>只算成交的单（待履约、履约中、已完成、已退款），与商家后台的成交额同一口径；取消和未支付的不算，
 * 后付点菜单也不算（钱由结账单收）。
 */
public interface MemberPurchasePort {

    /**
     * 一个人在这家主体的成交单，新的在前。{@code storeNo} 为空 = 全部门店。
     *
     * @param userNo   他的账号；没有账号为空
     * @param orderNos 另外已知是他的门店订单号：没有账号时在柜台成交的单，订单上没有账号，只能按单号认
     */
    PageData<Purchase> purchases(String userNo, List<String> orderNos, String entityNo, String storeNo,
                                 long page, long size);

    /** 在这家主体成交过的账号，去重；散客没有账号，不在内。{@code storeNo} 为空 = 全部门店 */
    List<String> buyers(String entityNo, String storeNo);

    /**
     * @param refundedAmount 已退的金额，0 = 没退过
     * @param paidAt         付款时间（毫秒）；早期的单没有记，为空
     */
    record Purchase(String orderNo, String storeNo, String orderChannel, String status, String currency,
                    long payAmount, long refundedAmount, long createdAt, Long paidAt, List<Line> lines) {
    }

    /** @param saleQuantity 按重量等非整件卖的数量，单位见 {@code quantityUnit}；按件卖的为空 */
    record Line(String title, String spec, Integer qty, BigDecimal saleQuantity, String quantityUnit,
                Long amount, boolean gift) {
    }
}
