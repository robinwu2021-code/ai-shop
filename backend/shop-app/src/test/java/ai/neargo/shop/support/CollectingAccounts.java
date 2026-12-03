package ai.neargo.shop.support;

import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import java.util.stream.Collectors;

/** 测试里按本库 mch_payment 回答「主体有哪些在用的收款商户」；线上由 near-pay 回答（RemoteCollectingAccountPort）。 */
public final class CollectingAccounts {
    private CollectingAccounts() { }

    public static CollectingAccountPort local(CollectingMerchants merchants) {
        return entityNo -> merchants.active(entityNo).stream()
                .map(MchPaymentMerchant::getPayMerchantNo)
                .filter(no -> no != null && !no.isBlank())
                .collect(Collectors.toSet());
    }
}
