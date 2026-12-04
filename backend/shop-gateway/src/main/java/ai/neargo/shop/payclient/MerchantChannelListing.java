package ai.neargo.shop.payclient;

import ai.neargo.shop.merchant.dto.PaymentApplymentVO;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * App 主体页的渠道列表（TDD-门店代码与商户渠道展示 C1–C4）：主体在支付侧有已核验的支付商户时，以支付侧渠道账户为准
 * （渠道商户号全号、沙箱、渠道状态、待开通原因、已启用门店）；没有时用调用方给的「未开通」占位，
 * 不读本地进件表（TDD-B端接口新分库10500修复 D2，撤回原 C4）。
 */
@Component
public class MerchantChannelListing {
    static final String PENDING_ACTIVATION = "PENDING_ACTIVATION";

    private final BizPaymentAppService pay;

    public MerchantChannelListing(BizPaymentAppService pay) {
        this.pay = pay;
    }

    public List<PaymentApplymentVO> list(String entityNo, Supplier<List<PaymentApplymentVO>> notOpened) {
        var remote = pay.entityChannelAccounts(entityNo);
        if (remote == null || remote.merchantNo() == null) return notOpened.get();
        return remote.accounts().stream().map(MerchantChannelListing::row).toList();
    }

    static PaymentApplymentVO row(PayBizInternalApi.EntityChannelAccount a) {
        boolean live = a.live();
        String status = live ? "ACTIVE" : "SUSPENDED".equals(a.accountStatus()) ? "FROZEN" : PENDING_ACTIVATION;
        var stores = a.boundStoreNos() == null ? List.<PaymentApplymentVO.EnabledStore>of()
                : a.boundStoreNos().stream().map(PaymentApplymentVO.EnabledStore::new).toList();
        return new PaymentApplymentVO(a.channelCode(), a.channelName(), status, live, a.payMerchantNo(), null, null, null, null,
                List.of(), true, null, null, null, a.channelMerchantId(), a.sandbox(), a.channelStatus(), a.pendingReason(), stores);
    }
}
