package ai.neargo.shop.promotion.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Dispatched;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Filter;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.MerchantScope;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.SubsidyVO;
import java.util.List;

/** 平台出资的优惠随结算单补给商家：记明细、查明细、送给支付服务。 */
public interface PlatformSubsidyService {

    /**
     * 按订单现在的样子核对这一单的补贴，差多少补记多少。做几次结果都一样，付清、退款、取消和人工重算都走这里。
     *
     * @param refundNo 触发冲回的退款单号，记在冲回行上备查；可空
     */
    void reconcile(String storeOrderNo, String refundNo);

    /** 这一单的全部明细，按记账先后 */
    List<SubsidyVO> ofOrder(String storeOrderNo);

    /** 运营看：走数据域，只看某些商家的运营只看到那些商家的 */
    PageData<SubsidyVO> list(Filter filter, long page, long size);

    /** 商家看自己的 */
    PageData<SubsidyVO> listForMerchant(MerchantScope scope, String storeOrderNo, long page, long size);

    /** 把待送的明细交给支付服务，最多 {@code limit} 条。同一单前一条没送成，后面的这一轮不送。 */
    Dispatched dispatch(int limit);
}
