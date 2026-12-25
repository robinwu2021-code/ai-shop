package ai.neargo.shop.event.rabbit;

import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@code shop.inbound.rabbitmq.enabled=true} 时才建连接；默认不连，不影响启动。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "shop.inbound.rabbitmq.enabled", havingValue = "true")
@EnableConfigurationProperties(RabbitInboundProperties.class)
public class RabbitInboundConfiguration {

    @Bean(destroyMethod = "destroy")
    CachingConnectionFactory shopInboundConnectionFactory(RabbitInboundProperties props) {
        props.validate();
        CachingConnectionFactory factory = new CachingConnectionFactory(props.getHost(), props.getPort());
        factory.setVirtualHost(props.getVirtualHost());
        factory.setUsername(props.getUsername());
        factory.setPassword(props.getPassword());
        factory.setConnectionNameStrategy(f -> "ai-shop-inbound");
        // 重试消息确认落队后才确认原消息，见 RabbitInboundQueues
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        return factory;
    }

    @Bean
    RabbitInboundQueues rabbitInboundQueues(CachingConnectionFactory shopInboundConnectionFactory) {
        return new RabbitInboundQueues(shopInboundConnectionFactory);
    }
}
