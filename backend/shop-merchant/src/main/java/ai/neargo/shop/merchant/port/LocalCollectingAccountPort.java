package ai.neargo.shop.merchant.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 进程内部署的收款就绪：读本地收款商户（旧表，经 {@link CollectingMerchants}）。独立部署由 near-pay 的实现替代
 * （TDD-门店收款就绪改问near-pay P5）。门店列表不受数据域限制，这里绕开。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.deployment", havingValue = "embedded", matchIfMissing = true)
public class LocalCollectingAccountPort implements CollectingAccountPort {

    private final CollectingMerchants merchants;

    public LocalCollectingAccountPort(CollectingMerchants merchants) {
        this.merchants = merchants;
    }

    @Override
    public Set<String> livePayMerchantNos(String entityNo) {
        return DataScopeContext.executeWithoutScope(() -> merchants.active(entityNo)).stream()
                .map(MchPaymentMerchant::getPayMerchantNo)
                .filter(no -> no != null && !no.isBlank())
                .collect(Collectors.toSet());
    }
}
