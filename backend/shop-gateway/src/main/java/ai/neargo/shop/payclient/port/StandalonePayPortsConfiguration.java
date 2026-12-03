package ai.neargo.shop.payclient.port;

import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.spi.points.PointsPaymentSnapshotPort;
import ai.neargo.shop.spi.settle.PaymentOperationPort;
import ai.neargo.shop.spi.settle.SelfOperatedExposurePort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;


/**
 * 独立支付形态下，核心域仍然硬依赖、而 near-pay 还没有接口的支付 SPI（TDD-主应用只用独立支付服务 §1）。
 *
 * <p>用户 2026-12-03 定：没有接口的能力本形态下线，返回明确的「本形态不可用」，不悄悄走本地库、不做临时方案。
 * 市场例外：按用户的简化方案固定台湾（{@link TaiwanMarketPort}）。
 */
@Configuration(proxyBeanMethods = false)
public class StandalonePayPortsConfiguration {

    @Bean
    MarketPort taiwanMarketPort() {
        return new TaiwanMarketPort();
    }

    /** 支付通道主数据（可付通道、通道币种与支付方式）走 near-pay v2 的渠道目录只读口 */
    @Bean
    PayChannelMasterPort remotePayChannelMasterPort(ai.neargo.shop.pay.client.PayCatalogInternalApi catalog,
                                                    MarketPort markets) {
        return new RemotePayChannelMasterPort(catalog, markets);
    }

    /** 自营主体的未结算敞口来自结算单；结算本形态下线 */
    @Bean
    SelfOperatedExposurePort standaloneSelfOperatedExposurePort() {
        return entityNos -> {
            throw NearPayCapability.SELF_OPERATED_EXPOSURE.unavailable();
        };
    }

    /** 积分退款恢复要核对的已验支付快照在本地支付账；积分本形态下线 */
    @Bean
    PointsPaymentSnapshotPort standalonePointsPaymentSnapshotPort() {
        return orderNo -> {
            throw NearPayCapability.POINTS_PAYMENT_SNAPSHOT.unavailable();
        };
    }

    /** 收银台支付操作（准备 / 发起 / 查询 / 线下确认）记在本地支付账；near-pay 待补支付操作接口 */
    @Bean
    PaymentOperationPort standalonePaymentOperationPort() {
        return new StandalonePaymentOperationPort();
    }
}
