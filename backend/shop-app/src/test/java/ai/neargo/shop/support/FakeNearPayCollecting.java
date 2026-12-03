package ai.neargo.shop.support;

import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import java.util.Set;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：主体渠道账户（收款就绪）。
 *
 * <p>线上由 {@code RemoteCollectingAccountPort} 问 near-pay；测试没有 near-pay 进程，这里按本库 {@code mch_payment_merchant}
 * 在用的收款号回答（与 {@link CollectingAccounts#local} 同一口径），顶替远程实现。
 */
@Primary
@Component
public class FakeNearPayCollecting implements CollectingAccountPort {

    private final CollectingAccountPort local;

    public FakeNearPayCollecting(CollectingMerchants merchants) {
        this.local = CollectingAccounts.local(merchants);
    }

    @Override
    public Set<String> livePayMerchantNos(String entityNo) {
        return local.livePayMerchantNos(entityNo);
    }
}
