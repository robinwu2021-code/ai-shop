package ai.neargo.shop.payclient;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.payclient.port.StandaloneSettlePort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.pay.client.port.RemotePaymentPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.svc.ServiceName;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 主应用经 near-pay 收付款的 SPI 装配。客户端本身都在 {@link NearPayClients}（唯一出处），这里只把它们接到 SPI 上。
 */
@Configuration(proxyBeanMethods = false)
public class PayClientConfig {

    /**
     * 支付单的远程实现（TDD-支付服务-I3支付单退款流水 S8）：按调用方鉴权，凭据逐个调用方配
     * （{@code shop.pay.internal-caller-credentials.MALL} / {@code .FOOD}，部署环境给，不进仓库）。
     */
    @Bean
    PaymentPort remotePaymentPort(PaymentInternalApi api, Environment env) {
        return new RemotePaymentPort(api, NearPayClients.credentials(env), ServiceName.PAY);
    }

    /**
     * 普通订单（C 端 {@code /mp/order/{no}/pay}）走 near-pay：发起支付与确认支付都用远程实现。
     * 下单人编号从订单表读（near-pay 按「订单号 + 下单人」核对）。结算单、分账、售后退款等其余方法下线，
     * 见 {@link StandaloneSettlePort}。
     */
    @Bean
    SettlePort standaloneSettlePort(OrdinaryPaymentInitiationPort initiation,
            OrdinaryPaymentPort payments, TradeMappers.OrderMapper orders) {
        return new StandaloneSettlePort(initiation, payments,
                orderNo -> DataScopeContext.executeWithoutScope(() -> {
                    var order = orders.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                            .eq(OrdOrder::getPayGroupNo, orderNo).last("LIMIT 1"));
                    return order == null ? null : order.getUserNo();
                }));
    }
}
