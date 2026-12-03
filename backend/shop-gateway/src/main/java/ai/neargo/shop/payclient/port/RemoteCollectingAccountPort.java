package ai.neargo.shop.payclient.port;

import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccount;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 独立部署的收款就绪：问 near-pay 的主体渠道账户（{@code /internal/pay/v1/biz/entities/{entityNo}/channel-accounts}），
 * 收款商户以支付服务为准（商户域设计方案评审 R8，TDD-门店收款就绪改问near-pay）。
 *
 * <p>主体在支付侧没有支付商户就是不能收款，不回退本地旧表。这是门店列表的内部计算，不记「查看支付资料」的操作审计。
 */
@Component
public class RemoteCollectingAccountPort implements CollectingAccountPort {

    private final PayBizInternalApi pay;
    private String sourceScope = "MAIN";

    @Autowired
    public RemoteCollectingAccountPort(PayBizInternalApi pay) {
        this.pay = pay;
    }

    /** 来源范围与门店同步一致（主体是按这个范围登记到支付侧的） */
    @Autowired(required = false)
    void setStoreSync(StoreSyncProperties sync) {
        if (sync != null && sync.sourceScope() != null && !sync.sourceScope().isBlank()) this.sourceScope = sync.sourceScope();
    }

    @Override
    public Set<String> livePayMerchantNos(String entityNo) {
        return RemoteBizPaymentAppService.unwrap(() -> pay.entityChannelAccounts(entityNo, sourceScope)).accounts().stream()
                .filter(EntityChannelAccount::live)
                .map(EntityChannelAccount::payMerchantNo)
                .collect(Collectors.toSet());
    }
}
