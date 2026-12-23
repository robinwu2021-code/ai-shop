package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.dto.PaymentExceptionVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.List;

/** 多收付款通知的登记与显示（TDD-多收付款通知接收）。只读写通知表，不动订单、收款与退款。 */
public interface PaymentExceptionNotices {

    /**
     * @param result   空：刚发现，待处理；RETURNED / IGNORED：已处理完，此时 {@code closedAt} 必有
     * @param detectedAt 毫秒，{@code closedAt} 同
     */
    record Notice(String exceptionNo, String kind, String storeNo, String bizType, String bizNo, String payOrderNo,
                  String paymentNo, long amountMinor, String currency, long detectedAt, String result, String refundNo,
                  Long closedAt) {
    }

    /**
     * 登记一条通知。同一异常号只有一行；处理结果可以先到，写上之后不再改。
     *
     * @return true 登记了或补上了结果；false 之前已经记过，这次什么都没改
     */
    boolean record(Notice notice);

    /** 店家看自己的一张订单，调用方已核过订单归属。合并付款涉及别的门店时不给，免得看到别家的金额。 */
    List<PaymentExceptionVO> ofStore(OrdSubOrder order);

    /** 运营按当前数据域看一张订单，调用方已按数据域查到它。合并付款里有看不到的订单时不给。 */
    List<PaymentExceptionVO> ofScope(OrdSubOrder order);
}
