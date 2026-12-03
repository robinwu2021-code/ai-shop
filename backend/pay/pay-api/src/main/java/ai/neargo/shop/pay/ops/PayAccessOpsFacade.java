package ai.neargo.shop.pay.ops;

/**
 * 支付域 PayAccessOpsFacade 的线上视图类型（只剩类型，实现在独立支付服务 near-pay）。
 * 主应用不再内嵌支付域，这里保留同名同包，契约接口与调用方的 import 不用改。
 */
public final class PayAccessOpsFacade {

    private PayAccessOpsFacade() {
    }

    public record AppRow(String appNo, String name, String ownerType, String status, String scopes, boolean sandbox,
                         String signType, String webhookUrl, Integer rateLimitQps, Long dailyRefundLimitMinor,
                         int activeGrants) {
    }

    public record GrantRow(Long storeId, String actions, String status, String grantedBy, Long grantedAt, Long revokedAt) {
    }

    /** @param kind {@code APP_SECRET} / {@code ENCRYPT_KEY}；{@code serial} 是对外的 KeySerial（可空） */
    public record CredentialRow(String kind, int version, String status, String fingerprint, String serial,
                                String enteredBy) {
    }

    public record RequestLogFilter(String entry, String appNo, String sourceService, String traceId, String outcome,
                                   Long fromMs, Long toMs) {
    }

    public record RequestLogRow(Long id, String traceId, String entry, String api, String payAction, String appNo,
                                String operatorNo, String sourceService, String sourceModule, String sourceInstance,
                                String sourceIp, String originClient, String originApi, String clientIp,
                                Integer httpStatus, String resultCode, String outcome, Integer elapsedMs,
                                Integer signKeyVersion, Long receivedAt) {
    }

    /** 已脱敏的报文：写请求记录时就脱过，这里原样给 */
    public record RequestLogDetail(RequestLogRow row, String requestMasked, String responseMasked) {
    }

    public record QrRow(String qrCode, Long storeId, String kind, String tableRef, String currency, long singleLimitMinor,
                        long dailyLimitMinor, String status, String createdByType, Long createdAt) {
    }

    public record PlatformKeyRow(long keyId, String ownerType, long ownerId, String direction, String usage, String name,
                                 String counterparty, String status, int currentVersion, Long expiresAt) {
    }

    public record KeyVersionRow(int version, String status, String fingerprint, String serial, String enteredBy) {
    }
}
