package ai.neargo.shop.spi.pay;

import java.util.Set;

/**
 * 商户域 → 支付：主体下哪些收款号现在能收钱（TDD-门店收款就绪改问near-pay）。
 *
 * <p>收款商户以支付服务为准（商户域设计方案评审 R8）。独立部署问 near-pay 的主体渠道账户；
 * 进程内部署（本地开发与测试，单库里还有旧表）读本地收款商户。两种实现按 {@code shop.pay.deployment} 二选一。
 */
public interface CollectingAccountPort {

    /** 主体下现在可收款的收款号；主体在支付侧没有支付商户时为空。取不到（服务不可达、被拒）时抛出，不当成「不能收款」 */
    Set<String> livePayMerchantNos(String entityNo);
}
