package ai.neargo.shop.event.broker;

import java.util.function.Consumer;

/**
 * 接收外部系统（如 near-pay）发布的消息，与本服务自己的事件总线 {@link MessageBroker} 分开（ADR-067 隔离规则同样适用）。
 *
 * <p>处理器正常返回即确认；抛 {@link BrokerDeadLetterException} 直接转死信；抛其他异常隔一段时间重试，
 * 重试满 {@code deliveryLimit} 次仍失败转死信。
 */
public interface InboundQueues {
    void consume(InboundBinding binding, Consumer<InboundMessage> handler);
}
