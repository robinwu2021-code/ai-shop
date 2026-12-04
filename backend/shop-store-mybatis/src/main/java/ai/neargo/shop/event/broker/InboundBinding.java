package ai.neargo.shop.event.broker;

import java.util.List;

/**
 * 订阅一个外部系统发布的交换机：本服务自己的队列 {@code queue} 按 {@code routingKeys} 绑到 {@code exchange}，
 * 超过 {@code deliveryLimit} 次仍处理失败转 {@code <queue>.dlq}。
 */
public record InboundBinding(String exchange, String queue, List<String> routingKeys, int deliveryLimit) {
    public InboundBinding {
        routingKeys = List.copyOf(routingKeys);
        if (exchange == null || exchange.isBlank() || queue == null || queue.isBlank() || routingKeys.isEmpty()
                || deliveryLimit < 1) {
            throw new IllegalArgumentException("inbound binding needs exchange, queue, routing keys and a delivery limit");
        }
    }
}
