package ai.neargo.shop.realtime;

/** 接收时拒收的原因（TDD-实时通知模块SSE §2.3.5）。 */
public enum RejectReason {
    UNKNOWN_BIZ, SOURCE_MISMATCH, TARGET_NOT_ALLOWED, TARGET_VALUES, CLIENT_NOT_ALLOWED,
    PAYLOAD_SHAPE, PAYLOAD_TOO_LARGE, EXPIRED, VERSION, FIELDS
}
