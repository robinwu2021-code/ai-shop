package ai.neargo.shop.commerce.channel.uber;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

/** 只允许适配器构造相对路径，令牌和目标域名均由受信配置选择。 */
interface UberApi {
    Response request(String method, String path, String scope, Object body);

    default String managerClientId() {
        return null;
    }

    record Response(int status, JsonNode body) {}

    final class TransportFailure extends IllegalStateException {
        TransportFailure() {
            super("Unconfirmed Uber response");
        }
    }

    static String requireUuid(String value) {
        if (value == null || value.length() != 36 || !UUID.fromString(value).toString().equals(value)) {
            throw new IllegalArgumentException("Invalid Uber resource identifier");
        }
        return value;
    }
}
