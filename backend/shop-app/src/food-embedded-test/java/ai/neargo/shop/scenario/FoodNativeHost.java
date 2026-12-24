package ai.neargo.shop.scenario;

import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;

import java.util.List;

import javax.sql.DataSource;

/** 原生 IT 的测试宿主要补的几处：种子商家是大陆店、支付由进程内的假 near-pay 顶替、库存端口要能注入丢回执。 */
@TestConfiguration
class FoodNativeHost {
    private final JdbcTemplate sql;
    private final JdbcTemplate product;

    FoodNativeHost(JdbcTemplate sql, @Qualifier(ModuleDataSources.PRODUCT_DATA_SOURCE) DataSource product) {
        this.sql = sql;
        this.product = new JdbcTemplate(product);
    }

    /**
     * 支付拆出去后本部署的市场固定是台湾、币种 TWD（{@code TaiwanMarketPort}），而 {@code DevSeeder} 灌的是大陆店，
     * 计价会以「不是本部署的市场」拒绝。种子由启动任务灌，所以等应用就绪后再改。
     */
    @EventListener(ApplicationReadyEvent.class)
    void moveSeedToTaiwan() {
        sql.update("UPDATE mch_entity SET market='TW' WHERE market='CN'");
        product.update("UPDATE prd_sku SET market='TW' WHERE market='CN'");
    }

    /** 计价与行业收款只认唯一的来源：测试里有假 near-pay 回答，就不能再留着连不上的远程那一份 */
    @Bean
    static BeanDefinitionRegistryPostProcessor onlyFakeNearPayAnswers() {
        return registry -> List.of("remoteEntitlementCapabilityPort",
                        "remoteOrdinaryPaymentPort", "remoteOrdinaryPaymentInitiationPort",
                        // 现场走新收单（shop.pay.acquiring.mode=v2），换成这两个
                        "acquiringPaymentPort", "acquiringPaymentInitiationPort")
                .stream().filter(registry::containsBeanDefinition).forEach(registry::removeBeanDefinition);
    }

    /** 让「库存已入账、回执丢了」能在真端口外面注入；端口本身仍是走服务的那一个 */
    @Bean
    static BeanPostProcessor advisableProductionPort() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof InventoryProductionPort && !(bean instanceof Advised)
                        ? new ProxyFactory(bean).getProxy() : bean;
            }
        };
    }
}
