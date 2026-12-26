package ai.neargo.shop.merchantbridge.port;

import ai.neargo.shop.merchantbridge.impl.ManagerGrantService;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import org.springframework.stereotype.Component;

/** {@link ManagerGrantPort} 转给 {@link ManagerGrantService#consume}：交易域（终端退款）与餐饮经 spi 核销店长授权单。 */
@Component
public class ManagerGrantPortImpl implements ManagerGrantPort {

    private final ManagerGrantService grants;

    public ManagerGrantPortImpl(ManagerGrantService grants) {
        this.grants = grants;
    }

    @Override
    public Approval consume(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
            String usedBy) {
        return grants.consume(merchantNo, storeNo, grantNo, perm, requesterNo, usedBy);
    }

    @Override
    public Approval consumeFor(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
            String usedBy, String orderNo, long amountMinor) {
        return grants.consumeFor(merchantNo, storeNo, grantNo, perm, requesterNo, usedBy, orderNo, amountMinor);
    }
}
