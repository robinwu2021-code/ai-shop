package ai.neargo.shop.event.broker;

import java.util.Map;

/** 外部系统发来的一条消息：消息号、投递时的路由键、字符串化的头、UTF-8 正文原文。 */
public record InboundMessage(String messageId, String routingKey, Map<String, String> headers, String body) {
    public InboundMessage {
        headers = Map.copyOf(headers);
    }

    public String header(String name) {
        return headers.get(name);
    }
}
