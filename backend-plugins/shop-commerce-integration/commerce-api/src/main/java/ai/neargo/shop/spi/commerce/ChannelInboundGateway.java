package ai.neargo.shop.spi.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Signature verification uses original bytes and a trusted configured endpoint; callback input
 * never selects a tenant.
 */
public interface ChannelInboundGateway extends CommerceGateway {
    /** 应用级回调必须先验签再归店，未实现此接口的平台继续使用单连接 URL。 */
    interface Application extends ChannelInboundGateway {
        ApplicationEndpoint applicationEndpoint();

        /** 只返回已验签的外部门店身份。最终 verify 仍须校验连接及授权。 */
        String verifyStore(RawMessage message);
    }

    record ApplicationEndpoint(String providerCode, String endpointNo) {}

    final class VerificationRejected extends RuntimeException {
        public VerificationRejected() {
            super("Callback signature rejected");
        }
    }

    Verified verify(Endpoint endpoint, RawMessage message);

    Ack acknowledge(Verified event);

    record Endpoint(
            String entityNo,
            String storeNo,
            String connectionNo,
            String connectionRevisionNo,
            String profileNo,
            String externalAccountRef,
            String externalStoreRef,
            List<Credential> credentials) {
        public Endpoint {
            credentials = List.copyOf(credentials);
        }
    }

    record Credential(String authorizationNo, String credentialRef) {}

    record RawMessage(byte[] bytes, Map<String, String> headers, Instant receivedAt) {
        public RawMessage {
            bytes = bytes.clone();
            headers = Map.copyOf(headers);
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    record Verified(
            String providerEventRef,
            String dedupeIdentity,
            String eventType,
            String externalStoreRef,
            String externalOrderRef,
            String externalRevision,
            Instant occurredAt,
            String authorizationNo,
            String verificationEvidenceRef) {}

    record Ack(int status, String contentType, String body) {}
}
